package com.app.assistant.integrations

import android.app.Notification
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.app.assistant.common.RedactingLogger
import java.util.ArrayDeque

data class NotificationSnapshot(
    val packageName: String,
    val appLabel: String,
    val title: String,
    val text: String,
    val timestampMs: Long
)

/**
 * Bounded, volatile, strictly local in-memory buffer for recent non-sensitive notifications.
 *
 * Privacy guarantees:
 * - Never persisted to disk or Room.
 * - Never logged raw or transmitted to external AI providers.
 * - Blocks banking, payment/UPI, password managers, authenticator apps, and OTP/2FA codes.
 * - Only read aloud locally after Phase 5/9B action-bound owner authorization.
 */
object NotificationSummaryStore {

    private const val MAX_ITEMS = 20
    private val lock = Any()
    private val buffer = ArrayDeque<NotificationSnapshot>()

    private val BLOCKED_PACKAGE_SUBSTRINGS = listOf(
        "authenticator", "authy", "onepassword", "1password", "bitwarden", "keepass", "lastpass", "dashlane",
        "phonepe", "paytm", "paisa.user", "gpay", "paypal", "venmo", "cashapp", "stripe", "razorpay",
        "bank", "banking", "hdfc", "icici", "sbi.", "axisbank", "kotak", "chase", "wellsfargo",
        "bofa", "citibank", "capitalone", "hsbc", "barclays", "revolut", "robinhood", "coinbase", "binance"
    )

    private val SENSITIVE_CONTENT_PATTERNS = listOf(
        Regex("\\b(?:otp|one[\\s-]?time\\s+(?:password|passcode|pin|code)|2fa|mfa|verification\\s+code|security\\s+code|login\\s+code|auth\\s+code|cvv|mpin)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(?:do\\s+not\\s+share|never\\s+share)\\s+(?:this|your)\\s+(?:code|otp|pin)\\b", RegexOption.IGNORE_CASE)
    )

    fun isListenerEnabled(context: Context): Boolean {
        val flat = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        ) ?: return false
        return flat.split(":").any { it.contains(context.packageName) }
    }

    fun isSensitiveAppOrContent(
        packageName: String,
        title: String,
        text: String
    ): Boolean {
        val pkgLower = packageName.lowercase()
        if (BLOCKED_PACKAGE_SUBSTRINGS.any { pkgLower.contains(it) }) return true
        val combined = "$title $text"
        return SENSITIVE_CONTENT_PATTERNS.any { it.containsMatchIn(combined) }
    }

    fun shouldRecord(
        sbnPackageName: String,
        ownPackageName: String,
        isOngoing: Boolean,
        title: String = "",
        text: String = ""
    ): Boolean {
        if (isOngoing || sbnPackageName.isBlank() || sbnPackageName == ownPackageName) return false
        if (isSensitiveAppOrContent(sbnPackageName, title, text)) return false
        return true
    }

    fun record(snapshot: NotificationSnapshot) {
        if (isSensitiveAppOrContent(snapshot.packageName, snapshot.title, snapshot.text)) return
        synchronized(lock) {
            buffer.removeAll {
                it.packageName == snapshot.packageName &&
                    it.title == snapshot.title &&
                    it.text == snapshot.text
            }
            if (buffer.size >= MAX_ITEMS) {
                buffer.removeLast()
            }
            buffer.addFirst(snapshot)
        }
    }

    fun remove(packageName: String, title: String, text: String) {
        synchronized(lock) {
            buffer.removeAll {
                it.packageName == packageName && it.title == title && it.text == text
            }
        }
    }

    fun getRecent(appFilter: String? = null, limit: Int = 5): List<NotificationSnapshot> {
        val filter = appFilter?.trim()?.lowercase().orEmpty()
        synchronized(lock) {
            return buffer
                .filter { item ->
                    filter.isEmpty() ||
                        item.appLabel.lowercase().contains(filter) ||
                        item.packageName.lowercase().contains(filter)
                }
                .take(limit.coerceIn(1, MAX_ITEMS))
        }
    }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
        }
    }

    fun formatSummary(items: List<NotificationSnapshot>, appFilter: String? = null): String {
        if (items.isEmpty()) {
            return if (!appFilter.isNullOrBlank()) {
                "You have no recent non-sensitive notifications from $appFilter."
            } else {
                "You have no recent non-sensitive notifications right now."
            }
        }
        val header = if (items.size == 1) {
            "Here is your latest notification:"
        } else {
            "Here are your ${items.size} most recent notifications:"
        }
        val lines = items.mapIndexed { idx, item ->
            val titlePart = item.title.takeIf { it.isNotBlank() }?.let { "$it — " }.orEmpty()
            val bodyPart = item.text.ifBlank { "(no text preview)" }
            "${idx + 1}. ${item.appLabel}: $titlePart$bodyPart"
        }
        return "$header\n" + lines.joinToString("\n")
    }
}

/**
 * Opt-in Android [NotificationListenerService] enabled strictly by the owner in Android Settings.
 */
class BubblyNotificationListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        RedactingLogger.i(TAG, "Notification listener connected.")
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        RedactingLogger.i(TAG, "Notification listener disconnected.")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val active = sbn ?: return
        val pkg = active.packageName.orEmpty()
        val extras = active.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty().take(120)
        val text = (extras.getCharSequence(Notification.EXTRA_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT))
            ?.toString()?.trim().orEmpty().take(200)
        if (title.isEmpty() && text.isEmpty()) return
        if (!NotificationSummaryStore.shouldRecord(pkg, packageName, active.isOngoing, title, text)) return

        val appLabel = try {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString().ifBlank { pkg }
        } catch (_: Exception) {
            pkg
        }

        NotificationSummaryStore.record(
            NotificationSnapshot(
                packageName = pkg,
                appLabel = appLabel,
                title = title,
                text = text,
                timestampMs = active.postTime
            )
        )
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        val active = sbn ?: return
        val extras = active.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty().take(120)
        val text = (extras.getCharSequence(Notification.EXTRA_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT))
            ?.toString()?.trim().orEmpty().take(200)
        NotificationSummaryStore.remove(active.packageName.orEmpty(), title, text)
    }

    companion object {
        private const val TAG = "BubblyNotifListener"
    }
}
