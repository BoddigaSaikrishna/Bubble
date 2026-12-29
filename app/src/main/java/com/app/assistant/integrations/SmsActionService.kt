package com.app.assistant.integrations

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import com.app.assistant.common.AppResult
import com.app.assistant.common.RedactingLogger

/**
 * Policy-compliant SMS composition and sending helper.
 *
 * Security rule: callers MUST run Phase 5 owner authentication AND explicit user confirmation
 * before calling [sendDirectSms]. If `SEND_SMS` permission is denied, fall back gracefully to
 * [buildComposeSmsIntent] so the user stays in full control in their Messages app.
 */
object SmsActionService {

    private const val TAG = "SmsActionService"

    fun hasSendSmsPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * Normalizes and validates a dialable SMS destination number. Returns null if invalid.
     */
    fun validatePhoneNumber(raw: String): String? {
        val cleaned = raw.trim().replace(Regex("[\\s\\-().]"), "")
        val regex = Regex("^\\+?\\d{3,15}$")
        return cleaned.takeIf { regex.matches(it) }
    }

    fun buildComposeSmsIntent(phoneNumber: String, body: String): Intent {
        val sanitizedNumber = validatePhoneNumber(phoneNumber) ?: phoneNumber.trim()
        return Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("smsto:${Uri.encode(sanitizedNumber)}")
            if (body.isNotBlank()) {
                putExtra("sms_body", body)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun sendDirectSms(
        context: Context,
        phoneNumber: String,
        body: String
    ): AppResult<Unit> {
        val validNumber = validatePhoneNumber(phoneNumber)
            ?: return AppResult.Failure(
                code = AppResult.ErrorCode.INVALID_INPUT,
                message = "The selected phone number is invalid for SMS."
            )

        if (body.isBlank()) {
            return AppResult.Failure(
                code = AppResult.ErrorCode.INVALID_INPUT,
                message = "Message text cannot be empty."
            )
        }

        if (!hasSendSmsPermission(context)) {
            return AppResult.Failure(
                code = AppResult.ErrorCode.PERMISSION_DENIED,
                message = "SEND_SMS permission is not granted."
            )
        }

        return try {
            val smsManager: SmsManager? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            }
            if (smsManager == null) {
                return AppResult.Failure(
                    code = AppResult.ErrorCode.UNSUPPORTED_ACTION,
                    message = "SMS service is unavailable on this device."
                )
            }
            val parts = smsManager.divideMessage(body)
            if (parts.size > 1) {
                smsManager.sendMultipartTextMessage(validNumber, null, parts, null, null)
            } else {
                smsManager.sendTextMessage(validNumber, null, body, null, null)
            }
            RedactingLogger.i(TAG, "SMS dispatched successfully after owner confirmation.")
            AppResult.Success(Unit)
        } catch (e: Exception) {
            RedactingLogger.e(TAG, "Direct SMS dispatch failed", e)
            AppResult.Failure(
                code = AppResult.ErrorCode.UNKNOWN,
                message = "Could not send SMS automatically. Opening Messages composer instead.",
                cause = e
            )
        }
    }
}
