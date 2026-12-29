package com.app.assistant.repository

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys
import com.app.assistant.llm.LlmProvider

class SettingsRepository(
    context: Context,
) {
    val context: Context = context.applicationContext

    private val sharedPreferences: SharedPreferences =
        this.context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)

    private val securedPreferences: SharedPreferences =
        EncryptedSharedPreferences.create(
            "secure_prefs",
            MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC),
            this.context,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )

    fun getIsTranslationEnabled(): Boolean = sharedPreferences.getBoolean("is_translation_enabled", false)

    fun setTranslationEnabled(enabled: Boolean) {
        sharedPreferences.edit().putBoolean("is_translation_enabled", enabled).apply()
    }

    fun getActiveLanguageCode(): String = sharedPreferences.getString("active_language_code", "en") ?: "en"

    fun setActiveLanguageCode(languageCode: String) {
        sharedPreferences.edit().putString("active_language_code", languageCode).apply()
    }

    fun saveKeys(
        youtubeApiKey: String,
        chatApiKey: String,
        edgeTtsSubscriptionKey: String = "",
        provider: LlmProvider? = null
    ) {
        val currentProvider = provider ?: try {
            LlmProvider.valueOf(getLlmProvider())
        } catch (e: Exception) {
            LlmProvider.GROQ
        }
        with(securedPreferences.edit()) {
            if (youtubeApiKey.isNotBlank()) {
                putString("youtube_api_key", youtubeApiKey)
            }
            putString("chat_api_key_${currentProvider.name}", chatApiKey)
            if (currentProvider == LlmProvider.GROQ) {
                putString("chat_api_key", chatApiKey)
            }
            if (edgeTtsSubscriptionKey.isNotBlank()) {
                putString("edge_tts_subscription_key", edgeTtsSubscriptionKey)
            }
            apply()
        }
    }

    fun saveChatApiKey(provider: LlmProvider, key: String) {
        with(securedPreferences.edit()) {
            putString("chat_api_key_${provider.name}", key)
            if (provider == LlmProvider.GROQ) {
                putString("chat_api_key", key)
            }
            apply()
        }
    }

    fun getChatApiKey(provider: LlmProvider): String? {
        val key = securedPreferences.getString("chat_api_key_${provider.name}", null)
        if (!key.isNullOrBlank()) return key
        val legacyKey = securedPreferences.getString("chat_api_key", null)
        if (!legacyKey.isNullOrBlank()) {
            val savedProvider = try {
                LlmProvider.valueOf(getLlmProvider())
            } catch (e: Exception) {
                LlmProvider.GROQ
            }
            if (provider == savedProvider || provider == LlmProvider.GROQ) {
                return legacyKey
            }
        }
        return null
    }

    fun getYoutubeApiKey(): String? = securedPreferences.getString("youtube_api_key", null)

    fun getChatApiKey(): String? {
        val provider = try {
            LlmProvider.valueOf(getLlmProvider())
        } catch (e: Exception) {
            LlmProvider.GROQ
        }
        return getChatApiKey(provider)
    }

    fun getEdgeTtsSubscriptionKey(): String? = securedPreferences.getString("edge_tts_subscription_key", null)

    fun getLlmProvider(): String = sharedPreferences.getString("llm_provider", "GROQ") ?: "GROQ"

    fun setLlmProvider(provider: String) {
        sharedPreferences.edit().putString("llm_provider", provider).apply()
    }

    fun getLlmModel(): String = sharedPreferences.getString("llm_model", "llama-3.3-70b-versatile") ?: "llama-3.3-70b-versatile"

    fun setLlmModel(model: String) {
        sharedPreferences.edit().putString("llm_model", model).apply()
    }

    fun getLlmCustomUrl(): String = sharedPreferences.getString("llm_custom_url", "https://api.example.com/v1/chat/completions") ?: "https://api.example.com/v1/chat/completions"

    fun setLlmCustomUrl(url: String) {
        sharedPreferences.edit().putString("llm_custom_url", url).apply()
    }

    /**
     * Explicitly configured Ollama endpoint URL. Defaults to empty string so a fresh install
     * never reports Ollama as configured until the owner enters a real server URL.
     */
    fun getOllamaUrl(): String = sharedPreferences.getString("ollama_server_url", "") ?: ""

    fun setOllamaUrl(url: String) {
        sharedPreferences.edit().putString("ollama_server_url", url.trim()).apply()
    }

    fun isAutoProviderFailoverEnabled(): Boolean =
        sharedPreferences.getBoolean("llm_auto_failover_enabled", true)

    fun setAutoProviderFailoverEnabled(enabled: Boolean) {
        sharedPreferences.edit().putBoolean("llm_auto_failover_enabled", enabled).apply()
    }

    /**
     * Defaults to false so prompts targeting a local Ollama/LAN model never silently spill over
     * to a remote cloud provider during a local server outage.
     */
    fun isAllowLocalToCloudFailoverEnabled(): Boolean =
        sharedPreferences.getBoolean("llm_allow_local_to_cloud_failover", false)

    fun setAllowLocalToCloudFailoverEnabled(enabled: Boolean) {
        sharedPreferences.edit().putBoolean("llm_allow_local_to_cloud_failover", enabled).apply()
    }

    fun getLlmCustomHeaders(): String = sharedPreferences.getString("llm_custom_headers", "{\"Authorization\": \"Bearer {{API_KEY}}\", \"Content-Type\": \"application/json\"}") ?: "{\"Authorization\": \"Bearer {{API_KEY}}\", \"Content-Type\": \"application/json\"}"

    fun setLlmCustomHeaders(headers: String) {
        sharedPreferences.edit().putString("llm_custom_headers", headers).apply()
    }

    fun getLlmCustomResponsePath(): String = sharedPreferences.getString("llm_custom_response_path", "choices[0].message.content") ?: "choices[0].message.content"

    fun setLlmCustomResponsePath(path: String) {
        sharedPreferences.edit().putString("llm_custom_response_path", path).apply()
    }

    fun getLlmCustomRequestTemplate(): String = sharedPreferences.getString("llm_custom_request_template", "{\n  \"model\": \"{{MODEL}}\",\n  \"messages\": {{MESSAGES}}\n}") ?: "{\n  \"model\": \"{{MODEL}}\",\n  \"messages\": {{MESSAGES}}\n}"

    fun setLlmCustomRequestTemplate(template: String) {
        sharedPreferences.edit().putString("llm_custom_request_template", template).apply()
    }

    fun getLlmCustomMessageFormat(): String = sharedPreferences.getString("llm_custom_message_format", "{\"role\": \"{{ROLE}}\", \"content\": \"{{CONTENT}}\"}") ?: "{\"role\": \"{{ROLE}}\", \"content\": \"{{CONTENT}}\"}"

    fun setLlmCustomMessageFormat(format: String) {
        sharedPreferences.edit().putString("llm_custom_message_format", format).apply()
    }

    fun getLlmCustomSystemRole(): String = sharedPreferences.getString("llm_custom_system_role", "system") ?: "system"

    fun setLlmCustomSystemRole(role: String) {
        sharedPreferences.edit().putString("llm_custom_system_role", role).apply()
    }

    fun getLlmCustomUserRole(): String = sharedPreferences.getString("llm_custom_user_role", "user") ?: "user"

    fun setLlmCustomUserRole(role: String) {
        sharedPreferences.edit().putString("llm_custom_user_role", role).apply()
    }

    fun getLlmCustomAssistantRole(): String = sharedPreferences.getString("llm_custom_assistant_role", "assistant") ?: "assistant"

    fun setLlmCustomAssistantRole(role: String) {
        sharedPreferences.edit().putString("llm_custom_assistant_role", role).apply()
    }

    fun getIsImageSupported(): Boolean = sharedPreferences.getBoolean("is_image_supported", false)
    fun setIsImageSupported(supported: Boolean) {
        sharedPreferences.edit().putBoolean("is_image_supported", supported).apply()
    }

    fun getIsAudioSupported(): Boolean = sharedPreferences.getBoolean("is_audio_supported", false)
    fun setIsAudioSupported(supported: Boolean) {
        sharedPreferences.edit().putBoolean("is_audio_supported", supported).apply()
    }

    fun getIsVideoSupported(): Boolean = sharedPreferences.getBoolean("is_video_supported", false)
    fun setIsVideoSupported(supported: Boolean) {
        sharedPreferences.edit().putBoolean("is_video_supported", supported).apply()
    }

    fun getIsDocumentSupported(): Boolean = sharedPreferences.getBoolean("is_document_supported", false)
    fun setIsDocumentSupported(supported: Boolean) {
        sharedPreferences.edit().putBoolean("is_document_supported", supported).apply()
    }

    fun getIsModelVerified(): Boolean = sharedPreferences.getBoolean("is_model_verified", false)
    fun setIsModelVerified(verified: Boolean) {
        sharedPreferences.edit().putBoolean("is_model_verified", verified).apply()
    }

    fun getSttMode(): com.app.assistant.speech.SttMode {
        val modeStr = sharedPreferences.getString("stt_mode", null)
        if (modeStr != null) {
            return try {
                com.app.assistant.speech.SttMode.valueOf(modeStr)
            } catch (e: Exception) {
                com.app.assistant.speech.SttMode.NATIVE
            }
        }
        return if (getUseLocalWhisper()) {
            com.app.assistant.speech.SttMode.PARAKEET
        } else {
            com.app.assistant.speech.SttMode.NATIVE
        }
    }

    fun setSttMode(mode: com.app.assistant.speech.SttMode) {
        sharedPreferences.edit().putString("stt_mode", mode.name).apply()
        setUseLocalWhisper(mode == com.app.assistant.speech.SttMode.PARAKEET)
    }

    fun getUseLocalWhisper(): Boolean = sharedPreferences.getBoolean("use_local_whisper", false)
    fun setUseLocalWhisper(enabled: Boolean) {
        sharedPreferences.edit().putBoolean("use_local_whisper", enabled).apply()
    }

    fun getTtsMode(): com.app.assistant.tts.TtsMode {
        val modeStr = sharedPreferences.getString("tts_mode", com.app.assistant.tts.TtsMode.NATIVE.name)
        return try {
            com.app.assistant.tts.TtsMode.valueOf(modeStr ?: com.app.assistant.tts.TtsMode.NATIVE.name)
        } catch (e: Exception) {
            com.app.assistant.tts.TtsMode.NATIVE
        }
    }

    fun setTtsMode(mode: com.app.assistant.tts.TtsMode) {
        sharedPreferences.edit().putString("tts_mode", mode.name).apply()
    }

    fun isOnboardingCompleted(): Boolean = sharedPreferences.getBoolean("onboarding_completed", false)

    fun setOnboardingCompleted(completed: Boolean) {
        sharedPreferences.edit().putBoolean("onboarding_completed", completed).apply()
    }

    fun getOwnerDisplayName(): String =
        securedPreferences.getString("owner_display_name", "Owner") ?: "Owner"

    fun setOwnerDisplayName(name: String) {
        securedPreferences.edit().putString("owner_display_name", name.ifBlank { "Owner" }).apply()
    }

    fun isWakeWordEnabled(): Boolean = sharedPreferences.getBoolean("wake_word_enabled", false)

    fun setWakeWordEnabled(enabled: Boolean) {
        sharedPreferences.edit().putBoolean("wake_word_enabled", enabled).apply()
    }

    /**
     * Opt-in single-word "BUBBLY" wake spotting. Disabled by default to reduce false activations
     * during casual conversation ("this drink is bubbly").
     */
    fun isBareWakeKeywordEnabled(): Boolean = sharedPreferences.getBoolean("wake_word_bare_keyword", false)

    fun setBareWakeKeywordEnabled(enabled: Boolean) {
        sharedPreferences.edit().putBoolean("wake_word_bare_keyword", enabled).apply()
    }

    fun getSecurityPolicy(): com.app.assistant.domain.SecurityPolicyConfig {
        return com.app.assistant.domain.SecurityPolicyConfig(
            voiceAuthEnabled = securedPreferences.getBoolean("sec_voice_auth_enabled", true),
            similarityThreshold = securedPreferences.getFloat("sec_similarity_threshold", 0.65f),
            antiSpoofEnabled = securedPreferences.getBoolean("sec_anti_spoof_enabled", true),
            antiSpoofSensitivity = securedPreferences.getFloat("sec_anti_spoof_sensitivity", 0.55f),
            requireNeuralPad = securedPreferences.getBoolean("sec_require_neural_pad", false),
            maxFailedAttempts = securedPreferences.getInt("sec_max_failed_attempts", 3),
            lockoutCooldownSeconds = securedPreferences.getInt("sec_lockout_cooldown_seconds", 60),
            biometricFallbackEnabled = securedPreferences.getBoolean("sec_biometric_fallback", true),
            allowDeviceCredentialFallback = securedPreferences.getBoolean("sec_allow_device_credential", true),
            requireStrongBiometricOnly = securedPreferences.getBoolean("sec_require_strong_biometric", false),
            requireConfirmationForCalls = securedPreferences.getBoolean("sec_confirm_calls", true),
            requireConfirmationForSms = securedPreferences.getBoolean("sec_confirm_sms", true),
            requireConfirmationForAppLaunch = securedPreferences.getBoolean("sec_confirm_app_launch", false),
            requireAuthForNavigationAndAlarms = securedPreferences.getBoolean("sec_auth_nav_alarm", true)
        )
    }

    fun saveSecurityPolicy(policy: com.app.assistant.domain.SecurityPolicyConfig) {
        securedPreferences.edit()
            .putBoolean("sec_voice_auth_enabled", policy.voiceAuthEnabled)
            .putFloat("sec_similarity_threshold", policy.similarityThreshold.coerceIn(0.45f, 0.90f))
            .putBoolean("sec_anti_spoof_enabled", policy.antiSpoofEnabled)
            .putFloat("sec_anti_spoof_sensitivity", policy.antiSpoofSensitivity.coerceIn(0.20f, 0.90f))
            .putBoolean("sec_require_neural_pad", policy.requireNeuralPad)
            .putInt("sec_max_failed_attempts", policy.maxFailedAttempts.coerceIn(2, 10))
            .putInt("sec_lockout_cooldown_seconds", policy.lockoutCooldownSeconds.coerceIn(15, 300))
            .putBoolean("sec_biometric_fallback", policy.biometricFallbackEnabled)
            .putBoolean("sec_allow_device_credential", policy.allowDeviceCredentialFallback)
            .putBoolean("sec_require_strong_biometric", policy.requireStrongBiometricOnly)
            .putBoolean("sec_confirm_calls", policy.requireConfirmationForCalls)
            .putBoolean("sec_confirm_sms", policy.requireConfirmationForSms)
            .putBoolean("sec_confirm_app_launch", policy.requireConfirmationForAppLaunch)
            .putBoolean("sec_auth_nav_alarm", policy.requireAuthForNavigationAndAlarms)
            .apply()
    }

    fun isSharePreferencesWithAiEnabled(): Boolean =
        sharedPreferences.getBoolean("share_preferences_with_ai", false)

    fun setSharePreferencesWithAiEnabled(enabled: Boolean) {
        sharedPreferences.edit().putBoolean("share_preferences_with_ai", enabled).apply()
    }

    fun getLockoutUntilTimestamp(): Long = securedPreferences.getLong("sec_lockout_until_ms", 0L)

    fun setLockoutUntilTimestamp(timestampMs: Long) {
        securedPreferences.edit().putLong("sec_lockout_until_ms", timestampMs).apply()
    }

    fun getFailedAuthAttempts(): Int = securedPreferences.getInt("sec_failed_attempts", 0)

    fun setFailedAuthAttempts(count: Int) {
        securedPreferences.edit().putInt("sec_failed_attempts", count.coerceAtLeast(0)).apply()
    }

    fun isVoiceProfileEnrolled(): Boolean = securedPreferences.getBoolean("owner_voice_enrolled", false)

    fun getVoiceProfileEnrolledAt(): Long? {
        val ts = securedPreferences.getLong("owner_voice_enrolled_at", 0L)
        return if (ts > 0L) ts else null
    }

    fun setVoiceProfileEnrolled(enrolled: Boolean, timestampMs: Long = System.currentTimeMillis()) {
        securedPreferences.edit()
            .putBoolean("owner_voice_enrolled", enrolled)
            .putLong("owner_voice_enrolled_at", if (enrolled) timestampMs else 0L)
            .apply()
    }

    /**
     * Clears both in-memory cache and persisted entries inside EncryptedSharedPreferences.
     */
    fun clearAllSecurePreferences(): Boolean =
        securedPreferences.edit().clear().commit()

    companion object {
        @Volatile
        private var INSTANCE: SettingsRepository? = null

        /**
         * Returns the process-wide [SettingsRepository] instance backed by `applicationContext`
         * so `EncryptedSharedPreferences` is initialized once and all components share a single
         * consistent settings view.
         */
        fun getInstance(context: Context): SettingsRepository {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: SettingsRepository(context.applicationContext).also { INSTANCE = it }
            }
        }
    }
}

