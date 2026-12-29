package com.app.assistant.voice

import android.Manifest
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.app.assistant.MainActivity
import com.app.assistant.R
import com.app.assistant.camera.ScreenCaptureServiceHelper
import com.app.assistant.common.AppResult
import com.app.assistant.common.RedactingLogger
import com.app.assistant.repository.SettingsRepository
import com.app.assistant.speech.AudioHygieneProcessor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Android-compliant foreground microphone service for "Hey Bubbly" wake-word spotting.
 * - Always displays a clear, persistent notification with Mute and Stop actions.
 * - Never retains raw audio recordings; chunks are analyzed in memory and discarded.
 * - Never treats wake-word detection as owner speaker authentication (Phase 4).
 */
class WakeWordForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var modelManager: WakeWordModelManager
    private lateinit var settingsRepository: SettingsRepository

    private var wakeWordEngine: WakeWordEngine? = null
    private var audioProcessor: AudioHygieneProcessor? = null
    private var isForegroundStarted = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        settingsRepository = SettingsRepository.getInstance(applicationContext)
        modelManager = WakeWordModelManager(applicationContext) {
            settingsRepository.isBareWakeKeywordEnabled()
        }
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                WakeWordServiceState.onStopRequestedFromNotification?.invoke()
                stopServiceGracefully()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_MUTE -> {
                val nextMuted = !WakeWordServiceState.isMuted.value
                WakeWordServiceState.setMuted(nextMuted)
                WakeWordServiceState.onMuteToggleRequestedFromNotification?.invoke()
                applyMuteState(nextMuted)
                return START_NOT_STICKY
            }
            ACTION_SYNC_MUTE -> {
                val targetMuted = intent.getBooleanExtra(EXTRA_MUTED, WakeWordServiceState.isMuted.value)
                WakeWordServiceState.setMuted(targetMuted)
                applyMuteState(targetMuted)
                return START_NOT_STICKY
            }
            ACTION_PAUSE -> {
                WakeWordServiceState.setPausedForCommand(true)
                stopAudioCaptureOnly()
                cancelWakeAlertNotification(this)
                WakeWordServiceState.updateState(WakeWordState.PAUSED_FOR_COMMAND)
                refreshNotification()
                return START_NOT_STICKY
            }
            ACTION_RELOAD_KEYWORDS -> {
                serviceScope.launch {
                    if (modelManager.isModelDownloaded()) {
                        modelManager.ensureKeywordsFile(settingsRepository.isBareWakeKeywordEnabled())
                        wakeWordEngine?.release()
                        wakeWordEngine = null
                        if (!WakeWordServiceState.isMuted.value &&
                            !WakeWordServiceState.isPausedForCommand.value
                        ) {
                            startEngineAndCapture()
                        }
                    }
                }
                return START_NOT_STICKY
            }
            ACTION_RESUME -> {
                WakeWordServiceState.setPausedForCommand(false)
                if (WakeWordServiceState.isMuted.value) {
                    WakeWordServiceState.updateState(WakeWordState.MUTED)
                    refreshNotification()
                } else {
                    startEngineAndCapture()
                }
                return START_NOT_STICKY
            }
            ACTION_START, null -> {
                if (!hasRecordAudioPermission()) {
                    WakeWordServiceState.updateState(
                        WakeWordState.PERMISSION_DENIED,
                        "Microphone permission is required for wake-word detection."
                    )
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (!ensureForegroundStarted()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (WakeWordServiceState.isMuted.value) {
                    WakeWordServiceState.updateState(WakeWordState.MUTED)
                    refreshNotification()
                } else {
                    startEngineAndCapture()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun applyMuteState(muted: Boolean) {
        if (muted) {
            stopAudioCaptureOnly()
            WakeWordServiceState.updateState(WakeWordState.MUTED)
        } else if (!WakeWordServiceState.isPausedForCommand.value) {
            startEngineAndCapture()
        }
        refreshNotification()
    }

    private fun startEngineAndCapture() {
        WakeWordServiceState.updateState(WakeWordState.STARTING)
        refreshNotification()

        serviceScope.launch {
            if (VoiceHandoffPolicy.shouldPauseForScreenCapture(
                    isScreenCaptureActive = ScreenCaptureServiceHelper.isScreenCaptureActive,
                    isScreenHandsFreeActive = ScreenCaptureServiceHelper.isHandsFreeActive
                )
            ) {
                RedactingLogger.i(TAG, "Pausing wake word while Screen Share hands-free owns microphone.")
                WakeWordServiceState.setPausedForCommand(true)
                stopAudioCaptureOnly()
                WakeWordServiceState.updateState(WakeWordState.PAUSED_FOR_COMMAND)
                refreshNotification()
                return@launch
            }
            if (!modelManager.isModelDownloaded()) {
                WakeWordServiceState.updateState(
                    WakeWordState.MODEL_MISSING,
                    "Download the wake-word model in Assistant Settings to enable \"Hey Bubbly\"."
                )
                stopServiceGracefully()
                return@launch
            }

            val engine = wakeWordEngine ?: SherpaKeywordSpotterEngine(modelManager).also {
                wakeWordEngine = it
            }
            when (val initResult = engine.initialize()) {
                is AppResult.Failure -> {
                    WakeWordServiceState.updateState(
                        if (initResult.code == AppResult.ErrorCode.VOICE_AUTH_NOT_CONFIGURED) {
                            WakeWordState.MODEL_MISSING
                        } else {
                            WakeWordState.ERROR
                        },
                        initResult.message
                    )
                    stopServiceGracefully()
                    return@launch
                }
                is AppResult.Success -> Unit
            }

            if (WakeWordServiceState.isMuted.value || WakeWordServiceState.isPausedForCommand.value) {
                return@launch
            }

            stopAudioCaptureOnly()
            engine.reset()

            val processor = AudioHygieneProcessor(
                context = applicationContext,
                scope = serviceScope,
                isHandsFree = true,
                useVoiceCommunicationRouting = false,
                onError = { errorMsg ->
                    WakeWordServiceState.updateState(WakeWordState.ERROR, errorMsg)
                    refreshNotification()
                },
                onSamplesReady = { samples ->
                    if (WakeWordServiceState.isMuted.value || WakeWordServiceState.isPausedForCommand.value) {
                        return@AudioHygieneProcessor
                    }
                    val event = engine.acceptSamples(samples, 16000)
                    if (event != null) {
                        handleWakeWordDetected(event)
                    }
                }
            )
            audioProcessor = processor

            if (processor.start()) {
                WakeWordServiceState.updateState(WakeWordState.LISTENING)
                refreshNotification()
            } else {
                WakeWordServiceState.updateState(
                    WakeWordState.ERROR,
                    "Microphone unavailable or busy. Wake word paused."
                )
                refreshNotification()
            }
        }
    }

    private fun handleWakeWordDetected(event: WakeWordDetectionEvent) {
        RedactingLogger.i(TAG, "Wake-word trigger detected (handing off to command listener).")
        WakeWordServiceState.setPausedForCommand(true)
        stopAudioCaptureOnly()
        WakeWordServiceState.updateState(WakeWordState.TRIGGERED)
        WakeWordServiceState.emitDetection(event)
        refreshNotification()

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_WAKE_WORD_TRIGGERED, true)
            putExtra(EXTRA_WAKE_KEYWORD, event.keyword)
        }

        val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
        val keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val isScreenInteractive = powerManager?.isInteractive ?: true
        val isDeviceLocked = keyguardManager?.isKeyguardLocked ?: false
        val isAppInForeground = WakeWordServiceState.isAppInForeground

        // Only attempt direct activity launch when visible/unlocked or let Android try;
        // always post a tap-to-open alert fallback when BAL/lockscreen could silently drop it.
        var directLaunchThrew = false
        if (isAppInForeground || (isScreenInteractive && !isDeviceLocked)) {
            try {
                startActivity(launchIntent)
            } catch (e: Exception) {
                directLaunchThrew = true
                RedactingLogger.w(TAG, "Could not launch activity directly from wake-word event", e)
            }
        }

        if (VoiceHandoffPolicy.shouldPostWakeAlertNotification(
                isAppInForeground = isAppInForeground,
                isScreenInteractive = isScreenInteractive,
                isDeviceLocked = isDeviceLocked,
                directLaunchThrew = directLaunchThrew
            )
        ) {
            postWakeAlertNotification(launchIntent)
        }
    }

    private fun postWakeAlertNotification(launchIntent: Intent) {
        val pendingIntentFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val tapIntent = PendingIntent.getActivity(this, 13, launchIntent, pendingIntentFlags)
        val alertNotification = NotificationCompat.Builder(this, CHANNEL_ALERT_ID)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("\"Hey Bubbly\" detected")
            .setContentText("Tap to open BUBBLY and speak your command.")
            .setContentIntent(tapIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
        try {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(ALERT_NOTIFICATION_ID, alertNotification)
        } catch (e: SecurityException) {
            RedactingLogger.w(TAG, "Wake alert notification blocked (missing POST_NOTIFICATIONS).", e)
        }
    }

    private fun ensureForegroundStarted(): Boolean {
        if (isForegroundStarted) return true
        return try {
            val notification = buildNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            isForegroundStarted = true
            true
        } catch (e: SecurityException) {
            RedactingLogger.e(TAG, "Foreground microphone service blocked by SecurityException", e)
            WakeWordServiceState.updateState(
                WakeWordState.PERMISSION_DENIED,
                "Android denied foreground microphone access. Open BUBBLY to grant permission."
            )
            false
        } catch (e: Exception) {
            RedactingLogger.e(TAG, "Unable to start wake-word foreground service", e)
            WakeWordServiceState.updateState(
                WakeWordState.ERROR,
                "Foreground service could not start: ${e.message ?: "OS restriction"}"
            )
            false
        }
    }

    private fun stopAudioCaptureOnly() {
        audioProcessor?.stop()
        audioProcessor = null
    }

    private fun stopServiceGracefully() {
        stopAudioCaptureOnly()
        cancelWakeAlertNotification(this)
        wakeWordEngine?.release()
        wakeWordEngine = null
        WakeWordServiceState.reset()
        if (isForegroundStarted) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            isForegroundStarted = false
        }
        stopSelf()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                "BUBBLY Wake Word",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows when BUBBLY is actively listening for \"Hey Bubbly\""
                setShowBadge(false)
            }
            val alertChannel = NotificationChannel(
                CHANNEL_ALERT_ID,
                "BUBBLY Wake Triggers",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Tap-to-open alert when \"Hey Bubbly\" is detected while backgrounded or locked"
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
            manager.createNotificationChannel(alertChannel)
        }
    }

    private fun refreshNotification() {
        if (!isForegroundStarted) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val state = WakeWordServiceState.state.value
        val isMuted = WakeWordServiceState.isMuted.value

        val pendingIntentFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }

        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(this, 10, openAppIntent, pendingIntentFlags)

        val muteIntent = Intent(this, WakeWordForegroundService::class.java).apply {
            action = ACTION_TOGGLE_MUTE
        }
        val mutePendingIntent = PendingIntent.getService(this, 11, muteIntent, pendingIntentFlags)

        val stopIntent = Intent(this, WakeWordForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(this, 12, stopIntent, pendingIntentFlags)

        val contentText = when (state) {
            WakeWordState.LISTENING -> "Listening on-device for \"Hey Bubbly\" (no audio saved)"
            WakeWordState.PAUSED_FOR_COMMAND -> "Paused while BUBBLY listens to your command"
            WakeWordState.MUTED -> "Microphone is muted — wake word paused"
            WakeWordState.TRIGGERED -> "\"Hey Bubbly\" detected — ready for command"
            WakeWordState.ERROR -> WakeWordServiceState.lastError.value ?: "Wake-word service error"
            else -> state.label
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(if (isMuted) R.drawable.ic_mic_off else R.drawable.ic_mic)
            .setContentTitle("BUBBLY Voice Assistant")
            .setContentText(contentText)
            .setContentIntent(openPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(
                if (isMuted) R.drawable.ic_mic else R.drawable.ic_mic_off,
                if (isMuted) "Unmute" else "Mute",
                mutePendingIntent
            )
            .addAction(R.drawable.ic_stop, "Stop", stopPendingIntent)
            .build()
    }

    private fun hasRecordAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    override fun onDestroy() {
        stopAudioCaptureOnly()
        wakeWordEngine?.release()
        wakeWordEngine = null
        serviceScope.cancel()
        if (WakeWordServiceState.state.value != WakeWordState.MODEL_MISSING &&
            WakeWordServiceState.state.value != WakeWordState.PERMISSION_DENIED &&
            WakeWordServiceState.state.value != WakeWordState.ERROR
        ) {
            WakeWordServiceState.reset()
        }
        super.onDestroy()
    }

    companion object {
        private const val TAG = "WakeWordFgService"
        private const val CHANNEL_ID = "bubbly_wake_word_channel"
        private const val CHANNEL_ALERT_ID = "bubbly_wake_word_alert_channel"
        private const val NOTIFICATION_ID = 5002
        private const val ALERT_NOTIFICATION_ID = 5003

        const val ACTION_START = "com.app.assistant.action.START_WAKE_WORD"
        const val ACTION_STOP = "com.app.assistant.action.STOP_WAKE_WORD"
        const val ACTION_PAUSE = "com.app.assistant.action.PAUSE_WAKE_WORD"
        const val ACTION_RESUME = "com.app.assistant.action.RESUME_WAKE_WORD"
        const val ACTION_RELOAD_KEYWORDS = "com.app.assistant.action.RELOAD_WAKE_KEYWORDS"
        const val ACTION_TOGGLE_MUTE = "com.app.assistant.action.TOGGLE_WAKE_WORD_MUTE"
        const val ACTION_SYNC_MUTE = "com.app.assistant.action.SYNC_WAKE_WORD_MUTE"

        const val EXTRA_WAKE_WORD_TRIGGERED = "extra_wake_word_triggered"
        const val EXTRA_WAKE_KEYWORD = "extra_wake_keyword"
        const val EXTRA_MUTED = "extra_muted"

        fun cancelWakeAlertNotification(context: Context) {
            try {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                manager?.cancel(ALERT_NOTIFICATION_ID)
            } catch (_: Exception) {
            }
        }

        fun sendAction(context: Context, action: String) {
            val intent = Intent(context, WakeWordForegroundService::class.java).apply {
                this.action = action
            }
            try {
                if (action == ACTION_START) {
                    ContextCompat.startForegroundService(context, intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: IllegalStateException) {
                RedactingLogger.w(TAG, "OS blocked wake-word service action=$action", e)
                if (action == ACTION_START) {
                    WakeWordServiceState.updateState(
                        WakeWordState.ERROR,
                        "Android restricted starting the microphone service right now. Open BUBBLY to start wake word."
                    )
                }
            } catch (e: SecurityException) {
                RedactingLogger.e(TAG, "SecurityException on wake-word service action=$action", e)
                WakeWordServiceState.updateState(
                    WakeWordState.PERMISSION_DENIED,
                    "Microphone permission or foreground service access was denied."
                )
            }
        }

        fun sendMuteSync(context: Context, muted: Boolean) {
            val intent = Intent(context, WakeWordForegroundService::class.java).apply {
                action = ACTION_SYNC_MUTE
                putExtra(EXTRA_MUTED, muted)
            }
            try {
                context.startService(intent)
            } catch (e: Exception) {
                RedactingLogger.w(TAG, "Unable to sync mute state to wake-word service", e)
            }
        }
    }
}
