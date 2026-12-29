package com.app.assistant.integrations

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.SystemClock
import android.provider.CalendarContract
import android.provider.Settings
import android.view.KeyEvent
import com.app.assistant.common.AppResult
import com.app.assistant.common.RedactingLogger

/**
 * Policy-compliant Android device integration helpers for:
 * - Safe URI encoding for `tel:` and `geo:` fallback intents
 * - Strict allowlist of official Android Settings panels (never mutates protected settings silently)
 * - Standard media playback control keys via [AudioManager.dispatchMediaKeyEvent]
 * - Draft calendar event insertion via [Intent.ACTION_INSERT] (zero broad calendar-write permission)
 */
object DeviceIntegrationHelper {

    private const val TAG = "DeviceIntegration"

    private val SETTINGS_ALLOWLIST: List<Pair<List<String>, Pair<String, String>>> = listOf(
        listOf("wi-fi", "wifi", "wireless internet") to (Settings.ACTION_WIFI_SETTINGS to "Wi-Fi Settings"),
        listOf("bluetooth", "bt") to (Settings.ACTION_BLUETOOTH_SETTINGS to "Bluetooth Settings"),
        listOf("sound", "audio", "volume", "ringtone") to (Settings.ACTION_SOUND_SETTINGS to "Sound Settings"),
        listOf("display", "brightness", "screen") to (Settings.ACTION_DISPLAY_SETTINGS to "Display Settings"),
        listOf("battery", "power") to (Settings.ACTION_BATTERY_SAVER_SETTINGS to "Battery Settings"),
        listOf("location", "gps") to (Settings.ACTION_LOCATION_SOURCE_SETTINGS to "Location Settings"),
        listOf("notification", "notifications") to (Settings.ACTION_ALL_APPS_NOTIFICATION_SETTINGS to "Notification Settings"),
        listOf("apps", "applications", "app") to (Settings.ACTION_APPLICATION_SETTINGS to "Apps Settings"),
        listOf("storage", "memory") to (Settings.ACTION_INTERNAL_STORAGE_SETTINGS to "Storage Settings"),
        listOf("security", "lock", "biometric", "fingerprint") to (Settings.ACTION_SECURITY_SETTINGS to "Security Settings"),
        listOf("date", "time", "clock") to (Settings.ACTION_DATE_SETTINGS to "Date & Time Settings"),
        listOf("accessibility") to (Settings.ACTION_ACCESSIBILITY_SETTINGS to "Accessibility Settings"),
        listOf("airplane", "flight", "network", "mobile data", "hotspot") to (Settings.ACTION_WIRELESS_SETTINGS to "Network & Wireless Settings"),
        listOf("general", "system", "device", "phone") to (Settings.ACTION_SETTINGS to "System Settings")
    )

    private val MEDIA_KEY_MAP: List<Pair<List<String>, Pair<Int, String>>> = listOf(
        listOf("pause") to (KeyEvent.KEYCODE_MEDIA_PAUSE to "Paused media playback."),
        listOf("resume", "unpause", "continue") to (KeyEvent.KEYCODE_MEDIA_PLAY to "Resumed media playback."),
        listOf("play_pause", "toggle") to (KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE to "Toggled media playback."),
        listOf("next", "skip", "forward") to (KeyEvent.KEYCODE_MEDIA_NEXT to "Skipped to next track."),
        listOf("previous", "prev", "back", "last") to (KeyEvent.KEYCODE_MEDIA_PREVIOUS to "Returned to previous track."),
        listOf("stop") to (KeyEvent.KEYCODE_MEDIA_STOP to "Stopped media playback."),
        listOf("play") to (KeyEvent.KEYCODE_MEDIA_PLAY to "Resumed media playback.")
    )

    /**
     * Builds a safe RFC-3986 encoded `tel:` URI string preserving `+` while encoding `#` (`%23`)
     * so USSD/extension digits are never truncated by `Uri.parse()`.
     */
    fun encodeTelUri(rawPhone: String): String {
        val compact = rawPhone.trim().replace(Regex("[\\s\\-().]"), "")
        val encoded = compact
            .replace("#", "%23")
            .replace("*", "%2A")
        return "tel:$encoded"
    }

    /**
     * Resolves a spoken setting keyword against the strict allowlist of official Android Settings panels.
     */
    fun resolveSettingsAction(requested: String): Pair<String, String>? {
        val normalized = requested.lowercase()
            .replace("settings", "")
            .replace("setting", "")
            .replace("panel", "")
            .trim()
        if (normalized.isEmpty()) return null
        return SETTINGS_ALLOWLIST.firstOrNull { (aliases, _) ->
            aliases.any { alias ->
                normalized == alias ||
                    Regex("(^|\\s)${Regex.escape(alias)}(\\s|$)").containsMatchIn(normalized)
            }
        }?.second
    }

    /**
     * Resolves a spoken media transport command to its Android [KeyEvent] media key code.
     */
    fun resolveMediaControlKey(command: String): Pair<Int, String>? {
        val normalized = command.lowercase().trim()
        if (normalized.isEmpty()) return null
        return MEDIA_KEY_MAP.firstOrNull { (aliases, _) ->
            aliases.any { alias -> normalized == alias || normalized.split(Regex("\\s+")).contains(alias) }
        }?.second
    }

    fun openSystemSetting(context: Context, requested: String): AppResult<String> {
        val (action, label) = resolveSettingsAction(requested)
            ?: return AppResult.Failure(
                code = AppResult.ErrorCode.UNSUPPORTED_ACTION,
                message = "I can open supported Android Settings panels like Wi-Fi, Bluetooth, Sound, Display, Battery, or Security."
            )
        return try {
            val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            RedactingLogger.i(TAG, "Opened settings panel=$label")
            AppResult.Success(label)
        } catch (e: Exception) {
            RedactingLogger.e(TAG, "Failed to open settings panel=$label", e)
            // Fall back safely to main Android Settings screen
            return try {
                context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                AppResult.Success("System Settings")
            } catch (_: Exception) {
                AppResult.Failure(
                    code = AppResult.ErrorCode.UNKNOWN,
                    message = "Unable to open $label on this device."
                )
            }
        }
    }

    fun dispatchMediaControl(context: Context, command: String): AppResult<String> {
        val (keyCode, message) = resolveMediaControlKey(command)
            ?: return AppResult.Failure(
                code = AppResult.ErrorCode.UNSUPPORTED_ACTION,
                message = "Supported media controls are pause, resume, next, previous, and stop."
            )
        return try {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                ?: return AppResult.Failure(
                    code = AppResult.ErrorCode.UNSUPPORTED_ACTION,
                    message = "Audio service is unavailable."
                )
            val now = SystemClock.uptimeMillis()
            audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
            RedactingLogger.i(TAG, "Dispatched media control keyCode=$keyCode")
            AppResult.Success(message)
        } catch (e: Exception) {
            RedactingLogger.e(TAG, "Failed to dispatch media key", e)
            AppResult.Failure(
                code = AppResult.ErrorCode.UNKNOWN,
                message = "Could not control media playback right now."
            )
        }
    }

    /**
     * Opens the user's Calendar app with a pre-filled event draft (no silent write permission).
     */
    fun openCalendarEventDraft(
        context: Context,
        title: String,
        location: String = "",
        beginTimeMs: Long? = null,
        endTimeMs: Long? = null
    ): AppResult<String> {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) {
            return AppResult.Failure(
                code = AppResult.ErrorCode.INVALID_INPUT,
                message = "Calendar event title cannot be empty."
            )
        }
        return try {
            val intent = Intent(Intent.ACTION_INSERT).apply {
                data = CalendarContract.Events.CONTENT_URI
                putExtra(CalendarContract.Events.TITLE, cleanTitle)
                if (location.isNotBlank()) {
                    putExtra(CalendarContract.Events.EVENT_LOCATION, location.trim())
                }
                if (beginTimeMs != null) {
                    putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, beginTimeMs)
                    putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endTimeMs ?: (beginTimeMs + 3_600_000L))
                }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent.resolveActivity(context.packageManager) == null) {
                return AppResult.Failure(
                    code = AppResult.ErrorCode.UNSUPPORTED_ACTION,
                    message = "No Calendar app is available to create this event."
                )
            }
            context.startActivity(intent)
            RedactingLogger.i(TAG, "Opened calendar draft intent.")
            AppResult.Success("Opened Calendar with a draft for \"$cleanTitle\". Review details and tap Save.")
        } catch (e: Exception) {
            RedactingLogger.e(TAG, "Failed to open calendar draft", e)
            AppResult.Failure(
                code = AppResult.ErrorCode.UNKNOWN,
                message = "Unable to open Calendar right now."
            )
        }
    }

    /**
     * Builds a navigation intent targeting Google Maps when available, otherwise falling back
     * to a standard `geo:` URI handled by any installed maps app.
     */
    fun buildNavigationIntent(context: Context?, destination: String): Intent {
        val encoded = Uri.encode(destination.trim())
        val googleMapsIntent = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$encoded")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            setPackage("com.google.android.apps.maps")
        }
        if (context == null || googleMapsIntent.resolveActivity(context.packageManager) != null) {
            return googleMapsIntent
        }
        return Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$encoded")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
