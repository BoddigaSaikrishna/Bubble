package com.app.assistant.security

import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.app.assistant.common.RedactingLogger
import com.app.assistant.domain.BiometricPromptState

/**
 * Device biometric / device-credential availability reported by [BiometricManager] and [KeyguardManager].
 */
enum class BiometricAvailability {
    AVAILABLE,
    CREDENTIAL_ONLY_AVAILABLE,
    NONE_ENROLLED,
    NO_HARDWARE,
    TEMPORARILY_UNAVAILABLE
}

/**
 * Outcome emitted by [BiometricAuthenticator] after a device biometric or credential prompt completes.
 */
sealed class BiometricOutcome {
    object Success : BiometricOutcome()
    data class Failed(val message: String, val isLockout: Boolean = false) : BiometricOutcome()
    object Cancelled : BiometricOutcome()
    data class Unavailable(val reason: String) : BiometricOutcome()
}

/**
 * Abstraction over Android BiometricPrompt + optional device PIN/pattern/password fallback.
 *
 * Honesty note: BiometricPrompt authenticates an enrolled device biometric or device screen lock.
 * It never identifies a specific individual or particular finger.
 */
interface BiometricAuthenticator {
    fun canAuthenticate(
        requireStrongOnly: Boolean = false,
        allowDeviceCredential: Boolean = true
    ): BiometricAvailability

    fun authenticate(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        description: String,
        requireStrongOnly: Boolean = false,
        allowDeviceCredential: Boolean = true,
        onOutcome: (BiometricOutcome) -> Unit
    )
}

/**
 * Production Android BiometricPrompt wrapper supporting:
 * - Class 3 strong biometrics (`BIOMETRIC_STRONG`) or strong+weak (`BIOMETRIC_STRONG | BIOMETRIC_WEAK`).
 * - Optional device credential fallback (`DEVICE_CREDENTIAL`) on API 30+ (and honest unavailable notice on API 24–29).
 */
class AndroidBiometricAuthManager(
    private val context: Context
) : BiometricAuthenticator {

    override fun canAuthenticate(
        requireStrongOnly: Boolean,
        allowDeviceCredential: Boolean
    ): BiometricAvailability {
        val manager = BiometricManager.from(context)
        val biometricMask = if (requireStrongOnly) {
            BiometricManager.Authenticators.BIOMETRIC_STRONG
        } else {
            BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.BIOMETRIC_WEAK
        }

        return when (manager.canAuthenticate(biometricMask)) {
            BiometricManager.BIOMETRIC_SUCCESS -> BiometricAvailability.AVAILABLE
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> {
                if (allowDeviceCredential && isDeviceCredentialSupportedAndSecure()) {
                    BiometricAvailability.CREDENTIAL_ONLY_AVAILABLE
                } else {
                    BiometricAvailability.NONE_ENROLLED
                }
            }
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE,
            BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED,
            BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED -> {
                if (allowDeviceCredential && isDeviceCredentialSupportedAndSecure()) {
                    BiometricAvailability.CREDENTIAL_ONLY_AVAILABLE
                } else {
                    BiometricAvailability.NO_HARDWARE
                }
            }
            else -> {
                if (allowDeviceCredential && isDeviceCredentialSupportedAndSecure()) {
                    BiometricAvailability.CREDENTIAL_ONLY_AVAILABLE
                } else {
                    BiometricAvailability.TEMPORARILY_UNAVAILABLE
                }
            }
        }
    }

    override fun authenticate(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        description: String,
        requireStrongOnly: Boolean,
        allowDeviceCredential: Boolean,
        onOutcome: (BiometricOutcome) -> Unit
    ) {
        val availability = canAuthenticate(requireStrongOnly, allowDeviceCredential)
        when (availability) {
            BiometricAvailability.NONE_ENROLLED -> {
                onOutcome(
                    BiometricOutcome.Unavailable(
                        "No fingerprint, face biometric, or device PIN/pattern/password is enrolled in Android Settings."
                    )
                )
                return
            }
            BiometricAvailability.NO_HARDWARE -> {
                onOutcome(
                    BiometricOutcome.Unavailable(
                        "This device does not support Android biometric or device credential authentication."
                    )
                )
                return
            }
            BiometricAvailability.TEMPORARILY_UNAVAILABLE -> {
                onOutcome(
                    BiometricOutcome.Unavailable(
                        "Biometric sensor is currently unavailable. Try again shortly."
                    )
                )
                return
            }
            BiometricAvailability.AVAILABLE,
            BiometricAvailability.CREDENTIAL_ONLY_AVAILABLE -> Unit
        }

        val useDeviceCredentialInPrompt = allowDeviceCredential &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            isDeviceCredentialSupportedAndSecure()

        val allowedMask = buildAllowedAuthenticators(
            requireStrongOnly = requireStrongOnly,
            includeDeviceCredential = useDeviceCredentialInPrompt
        )

        val executor = ContextCompat.getMainExecutor(activity)
        var terminalDelivered = false

        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                super.onAuthenticationSucceeded(result)
                if (terminalDelivered) return
                terminalDelivered = true
                RedactingLogger.i(TAG, "Device biometric/credential authentication succeeded.")
                onOutcome(BiometricOutcome.Success)
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                super.onAuthenticationError(errorCode, errString)
                if (terminalDelivered) return
                terminalDelivered = true
                val message = errString.toString().ifBlank { "Authentication stopped." }
                when (errorCode) {
                    BiometricPrompt.ERROR_USER_CANCELED,
                    BiometricPrompt.ERROR_NEGATIVE_BUTTON,
                    BiometricPrompt.ERROR_CANCELED -> {
                        RedactingLogger.i(TAG, "Device auth cancelled (code=$errorCode).")
                        onOutcome(BiometricOutcome.Cancelled)
                    }
                    BiometricPrompt.ERROR_LOCKOUT,
                    BiometricPrompt.ERROR_LOCKOUT_PERMANENT -> {
                        RedactingLogger.w(TAG, "Device auth lockout (code=$errorCode).")
                        onOutcome(BiometricOutcome.Failed(message, isLockout = true))
                    }
                    BiometricPrompt.ERROR_NO_BIOMETRICS,
                    BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL,
                    BiometricPrompt.ERROR_HW_NOT_PRESENT,
                    BiometricPrompt.ERROR_HW_UNAVAILABLE -> {
                        RedactingLogger.w(TAG, "Device auth unavailable (code=$errorCode).")
                        onOutcome(BiometricOutcome.Unavailable(message))
                    }
                    else -> {
                        RedactingLogger.w(TAG, "Device auth error (code=$errorCode).")
                        onOutcome(BiometricOutcome.Failed(message, isLockout = false))
                    }
                }
            }

            override fun onAuthenticationFailed() {
                super.onAuthenticationFailed()
                RedactingLogger.i(TAG, "Device biometric attempt did not match.")
            }
        }

        try {
            val builder = BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setSubtitle(subtitle)
                .setDescription(description)
                .setAllowedAuthenticators(allowedMask)

            // Android forbids negative button text when DEVICE_CREDENTIAL is included.
            if (!useDeviceCredentialInPrompt) {
                builder.setNegativeButtonText("Cancel")
            }

            BiometricPrompt(activity, executor, callback).authenticate(builder.build())
        } catch (e: Exception) {
            RedactingLogger.e(TAG, "Failed to launch BiometricPrompt", e)
            if (!terminalDelivered) {
                terminalDelivered = true
                onOutcome(
                    BiometricOutcome.Unavailable(
                        "Unable to open Android biometric prompt: ${e.message ?: "unexpected error"}"
                    )
                )
            }
        }
    }

    private fun isDeviceCredentialSupportedAndSecure(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return false
        return km.isDeviceSecure
    }

    companion object {
        private const val TAG = "BiometricAuthManager"

        const val HONEST_DISCLOSURE =
            "Authenticates an enrolled device biometric or screen lock (PIN/pattern/password). It does not identify a specific finger or person."

        fun buildAllowedAuthenticators(
            requireStrongOnly: Boolean,
            includeDeviceCredential: Boolean
        ): Int {
            var mask = if (requireStrongOnly) {
                BiometricManager.Authenticators.BIOMETRIC_STRONG
            } else {
                BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.BIOMETRIC_WEAK
            }
            if (includeDeviceCredential) {
                mask = mask or BiometricManager.Authenticators.DEVICE_CREDENTIAL
            }
            return mask
        }

        fun mapOutcomeToState(outcome: BiometricOutcome): BiometricPromptState = when (outcome) {
            is BiometricOutcome.Success -> BiometricPromptState.Succeeded
            is BiometricOutcome.Failed -> BiometricPromptState.Failed(outcome.message, outcome.isLockout)
            is BiometricOutcome.Cancelled -> BiometricPromptState.Cancelled
            is BiometricOutcome.Unavailable -> BiometricPromptState.Unavailable(outcome.reason)
        }

        fun availabilityMessage(availability: BiometricAvailability): String = when (availability) {
            BiometricAvailability.AVAILABLE -> "Enrolled device biometric available"
            BiometricAvailability.CREDENTIAL_ONLY_AVAILABLE -> "Device PIN/pattern/password fallback available"
            BiometricAvailability.NONE_ENROLLED -> "No biometric or device screen lock enrolled"
            BiometricAvailability.NO_HARDWARE -> "No biometric hardware on this device"
            BiometricAvailability.TEMPORARILY_UNAVAILABLE -> "Biometric hardware currently unavailable"
        }
    }
}
