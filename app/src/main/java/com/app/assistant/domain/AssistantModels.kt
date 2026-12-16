package com.app.assistant.domain

/**
 * High-level visual & operational status of the BUBBLY orb and assistant pipeline.
 */
enum class AssistantStatus(val label: String) {
    IDLE("Idle"),
    WAKE_WORD_ARMED("Listening for \"Hey Bubbly\""),
    LISTENING("Listening"),
    AUTHENTICATING("Verifying Voice"),
    THINKING("Thinking"),
    SPEAKING("Speaking"),
    BIOMETRIC_REQUIRED("Biometric Required"),
    LOCKED_OUT("Security Cooldown")
}

/**
 * Current voice profile & model readiness badge displayed in the assistant UI.
 */
enum class VoiceAuthBadgeState(val title: String) {
    NOT_CONFIGURED("Voice Model Missing"),
    NOT_ENROLLED("Owner Voice Not Enrolled"),
    ENROLLED_READY("Owner Voice Protected"),
    VERIFIED_OWNER("Owner Verified"),
    BIOMETRIC_VERIFIED("Device Biometric Verified"),
    LOCKED_OUT("Voice Lockout Active")
}

/**
 * Microphone privacy indicator state.
 */
enum class MicPrivacyState(val label: String) {
    OFF("Mic Off"),
    MUTED("Mic Muted"),
    ACTIVE_MANUAL("Mic Active"),
    ACTIVE_HANDS_FREE("Hands-Free Active"),
    WAKE_WORD_FOREGROUND("Wake Word Service")
}

/**
 * Quick action shortcut chips displayed on the Main Assistant screen.
 */
data class QuickActionShortcut(
    val id: String,
    val title: String,
    val subtitle: String,
    val sampleCommand: String,
    val iconName: String
)

/**
 * Runtime permission or special OS capability item shown in Permissions & Integrations screen.
 */
data class PermissionStatusItem(
    val id: String,
    val title: String,
    val description: String,
    val androidPermission: String?,
    val isGranted: Boolean,
    val isSpecialAccess: Boolean = false,
    val affectsFeatures: String
)

/**
 * Guided phrase and captured sample state during owner voice enrollment.
 */
data class VoiceEnrollmentSampleUi(
    val index: Int,
    val promptPhrase: String,
    val isCaptured: Boolean = false,
    val durationMs: Long = 0L,
    val qualityScore: Float = 0f,
    val qualityFeedback: String = "Tap record and speak naturally"
)

/**
 * UI state for the Voice Enrollment screen.
 */
data class VoiceEnrollmentUiState(
    val isSpeakerModelInstalled: Boolean = false,
    val isModelDownloading: Boolean = false,
    val modelDownloadProgress: Float = 0f,
    val modelDownloadError: String? = null,
    val targetSampleCount: Int = 6,
    val samples: List<VoiceEnrollmentSampleUi> = defaultEnrollmentSamples(6),
    val isRecordingSample: Boolean = false,
    val activeSampleIndex: Int = 0,
    val liveAmplitude: Float = 0f,
    val isEnrolled: Boolean = false,
    val enrolledAtTimestamp: Long? = null,
    val lastStatusMessage: String? = null,
    val lastErrorMessage: String? = null
) {
    val capturedCount: Int get() = samples.count { it.isCaptured }
    val canCompleteEnrollment: Boolean get() = capturedCount >= 5 && isSpeakerModelInstalled

    companion object {
        private val defaultPhrases = listOf(
            "Hey Bubbly, what is on my schedule today?",
            "Bubbly, set an alarm for six AM tomorrow.",
            "Hey Bubbly, check the weather forecast.",
            "Bubbly, navigate to my college.",
            "Hey Bubbly, play relaxing music.",
            "Bubbly, remind me to study at eight PM.",
            "Hey Bubbly, call my favorite contact.",
            "Bubbly, read my recent notifications."
        )

        fun defaultEnrollmentSamples(count: Int = 6): List<VoiceEnrollmentSampleUi> {
            val safeCount = count.coerceIn(5, 8)
            return (0 until safeCount).map { idx ->
                VoiceEnrollmentSampleUi(
                    index = idx,
                    promptPhrase = defaultPhrases[idx % defaultPhrases.size]
                )
            }
        }
    }
}

/**
 * Local memory / personalization fact stored encrypted on-device.
 */
data class MemoryFact(
    val id: Long,
    val key: String,
    val value: String,
    val category: String,
    val updatedAt: Long
)

/**
 * Local reminder / task saved in Room DB.
 */
data class ReminderTaskItem(
    val id: Long,
    val title: String,
    val triggerTimeMillis: Long?,
    val displayTime: String,
    val isCompleted: Boolean,
    val createdAt: Long
)
