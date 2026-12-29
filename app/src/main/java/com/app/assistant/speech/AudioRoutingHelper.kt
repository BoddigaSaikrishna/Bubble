package com.app.assistant.speech

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build

/**
 * Modern Android audio-routing helper replacing deprecated `MODE_IN_CALL` and unconditional
 * `startBluetoothSco()` calls.
 *
 * - Uses `MODE_IN_COMMUNICATION` and restores the prior audio mode on [release].
 * - On API 31+ (`S`), uses `availableCommunicationDevices` + `setCommunicationDevice()` /
 *   `clearCommunicationDevice()`.
 * - On API 24–30, checks whether a Bluetooth SCO headset is actually connected before calling
 *   legacy `startBluetoothSco()`.
 */
class AudioRoutingHelper(context: Context) {

    private val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var previousMode: Int? = null
    private var usedLegacySco = false
    private var usedCommunicationDevice = false

    @Synchronized
    fun activate(preferSpeakerphone: Boolean) {
        try {
            if (previousMode == null) {
                previousMode = audioManager.mode
            }
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val devices = audioManager.availableCommunicationDevices
                val btDevice = devices.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                }
                val speakerDevice = devices.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                }
                val chosen = when {
                    btDevice != null -> btDevice
                    preferSpeakerphone && speakerDevice != null -> speakerDevice
                    else -> null
                }
                if (chosen != null) {
                    val ok = audioManager.setCommunicationDevice(chosen)
                    usedCommunicationDevice = ok
                    com.app.assistant.common.RedactingLogger.d(TAG, "API 31+ setCommunicationDevice(type=${chosen.type}) -> $ok")
                }
            } else {
                val hasBtSco = hasConnectedBluetoothHeadsetLegacy()
                if (hasBtSco) {
                    @Suppress("DEPRECATION")
                    audioManager.isBluetoothScoOn = true
                    @Suppress("DEPRECATION")
                    audioManager.startBluetoothSco()
                    usedLegacySco = true
                    com.app.assistant.common.RedactingLogger.d(TAG, "Legacy BT headset detected; enabled Bluetooth SCO.")
                } else if (preferSpeakerphone) {
                    @Suppress("DEPRECATION")
                    audioManager.isSpeakerphoneOn = true
                    com.app.assistant.common.RedactingLogger.d(TAG, "Legacy speakerphone routing enabled.")
                }
            }
        } catch (e: Exception) {
            com.app.assistant.common.RedactingLogger.e(TAG, "Error configuring audio routing", e)
        }
    }

    @Synchronized
    fun release() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (usedCommunicationDevice) {
                    audioManager.clearCommunicationDevice()
                    usedCommunicationDevice = false
                }
            } else {
                if (usedLegacySco) {
                    @Suppress("DEPRECATION")
                    audioManager.stopBluetoothSco()
                    @Suppress("DEPRECATION")
                    audioManager.isBluetoothScoOn = false
                    usedLegacySco = false
                }
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = false
            }

            val saved = previousMode
            previousMode = null
            if (saved != null) {
                audioManager.mode = saved
            } else if (audioManager.mode == AudioManager.MODE_IN_COMMUNICATION) {
                audioManager.mode = AudioManager.MODE_NORMAL
            }
        } catch (e: Exception) {
            com.app.assistant.common.RedactingLogger.e(TAG, "Error restoring audio routing", e)
        }
    }

    private fun hasConnectedBluetoothHeadsetLegacy(): Boolean {
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        return outputs.any {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
        }
    }

    companion object {
        private const val TAG = "AudioRoutingHelper"
    }
}
