package com.app.assistant.integrations

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.app.assistant.common.AppResult
import com.app.assistant.common.RedactingLogger

data class InstalledAppEntry(
    val packageName: String,
    val label: String
)

/**
 * Resolves and launches installed Android apps via official [PackageManager] queries.
 * Only launches verified launchable apps present on the device.
 */
object AppLauncherService {

    private const val TAG = "AppLauncherService"

    private val KNOWN_PACKAGE_ALIASES: Map<String, String> = mapOf(
        "youtube" to "com.google.android.youtube",
        "yt" to "com.google.android.youtube",
        "youtube music" to "com.google.android.apps.youtube.music",
        "yt music" to "com.google.android.apps.youtube.music",
        "whatsapp" to "com.whatsapp",
        "spotify" to "com.spotify.music",
        "maps" to "com.google.android.apps.maps",
        "google maps" to "com.google.android.apps.maps"
    )

    fun launchApp(context: Context, requestedName: String): AppResult<InstalledAppEntry> {
        val normalized = requestedName.trim()
        if (normalized.isEmpty()) {
            return AppResult.Failure(
                code = AppResult.ErrorCode.INVALID_INPUT,
                message = "No app name was specified."
            )
        }

        val pm = context.packageManager

        // 1. Check curated package aliases first
        val aliasPackage = KNOWN_PACKAGE_ALIASES[normalized.lowercase()]
        if (aliasPackage != null) {
            val launchIntent = pm.getLaunchIntentForPackage(aliasPackage)
            if (launchIntent != null) {
                return tryLaunch(context, launchIntent, InstalledAppEntry(aliasPackage, normalized))
            }
        }

        // 2. Query installed MAIN/LAUNCHER activities
        val installed = queryLaunchableApps(pm)
        val matched = matchBestApp(normalized, installed)
            ?: return AppResult.Failure(
                code = AppResult.ErrorCode.UNSUPPORTED_ACTION,
                message = "I couldn't find \"$normalized\" installed on this device."
            )

        val launchIntent = pm.getLaunchIntentForPackage(matched.packageName)
            ?: return AppResult.Failure(
                code = AppResult.ErrorCode.UNSUPPORTED_ACTION,
                message = "\"${matched.label}\" does not expose a launchable screen."
            )

        return tryLaunch(context, launchIntent, matched)
    }

    /**
     * Pure-Kotlin fuzzy matcher kept separate for JVM unit testing.
     */
    fun matchBestApp(requestedName: String, installed: List<InstalledAppEntry>): InstalledAppEntry? {
        val query = requestedName.lowercase().trim().replace(Regex("[^a-z0-9 ]"), "")
        if (query.isEmpty()) return null

        val aliasPackage = KNOWN_PACKAGE_ALIASES[query]
        if (aliasPackage != null) {
            installed.firstOrNull { it.packageName == aliasPackage }?.let { return it }
        }

        // Exact label match
        installed.firstOrNull { normalize(it.label) == query }?.let { return it }

        // Label starts with query
        installed.firstOrNull { normalize(it.label).startsWith(query) }?.let { return it }

        // Contains query (choose shortest matching label to avoid matching unrelated long names)
        return installed
            .filter { normalize(it.label).contains(query) }
            .minByOrNull { it.label.length }
    }

    private fun queryLaunchableApps(pm: PackageManager): List<InstalledAppEntry> {
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(mainIntent, 0)
        }
        return resolved.mapNotNull { info ->
            val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
            val label = info.loadLabel(pm).toString().trim().ifBlank { pkg }
            InstalledAppEntry(pkg, label)
        }.distinctBy { it.packageName }
    }

    private fun tryLaunch(
        context: Context,
        launchIntent: Intent,
        entry: InstalledAppEntry
    ): AppResult<InstalledAppEntry> {
        return try {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launchIntent)
            RedactingLogger.i(TAG, "Launched app package=${entry.packageName}")
            AppResult.Success(entry)
        } catch (e: Exception) {
            RedactingLogger.e(TAG, "Failed to launch app package=${entry.packageName}", e)
            AppResult.Failure(
                code = AppResult.ErrorCode.UNKNOWN,
                message = "Unable to open ${entry.label} right now.",
                cause = e
            )
        }
    }

    private fun normalize(value: String): String =
        value.lowercase().trim().replace(Regex("[^a-z0-9 ]"), "")
}
