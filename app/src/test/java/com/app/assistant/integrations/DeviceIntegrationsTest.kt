package com.app.assistant.integrations

import com.app.assistant.repository.ContactsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DeviceIntegrationsTest {

    @Before
    fun resetStore() {
        NotificationSummaryStore.clear()
    }

    // ----- AppLauncherService -----

    @Test
    fun matchBestApp_prefersAliasExactPrefixAndContains() {
        val apps = listOf(
            InstalledAppEntry("com.google.android.youtube", "YouTube"),
            InstalledAppEntry("com.google.android.apps.youtube.music", "YouTube Music"),
            InstalledAppEntry("com.whatsapp", "WhatsApp"),
            InstalledAppEntry("com.spotify.music", "Spotify"),
            InstalledAppEntry("com.example.notespro", "Quick Notes Pro")
        )

        assertEquals("com.google.android.youtube", AppLauncherService.matchBestApp("youtube", apps)?.packageName)
        assertEquals("com.google.android.apps.youtube.music", AppLauncherService.matchBestApp("yt music", apps)?.packageName)
        assertEquals("com.whatsapp", AppLauncherService.matchBestApp("WhatsApp!", apps)?.packageName)
        assertEquals("com.example.notespro", AppLauncherService.matchBestApp("quick notes", apps)?.packageName)
        assertEquals("com.example.notespro", AppLauncherService.matchBestApp("notes", apps)?.packageName)
        assertNull(AppLauncherService.matchBestApp("NonExistentAppXYZ", apps))
        assertNull(AppLauncherService.matchBestApp("   ", apps))
    }

    // ----- SmsActionService -----

    @Test
    fun validatePhoneNumber_acceptsValidAndRejectsInvalid() {
        assertEquals("+919876543210", SmsActionService.validatePhoneNumber("+91 98765-43210"))
        assertEquals("5551234", SmsActionService.validatePhoneNumber("(555) 1234"))
        assertEquals("911", SmsActionService.validatePhoneNumber("911"))
        assertNull(SmsActionService.validatePhoneNumber(""))
        assertNull(SmsActionService.validatePhoneNumber("Leela"))
        assertNull(SmsActionService.validatePhoneNumber("12"))
        assertNull(SmsActionService.validatePhoneNumber("+12345678901234567"))
    }

    // ----- NotificationSummaryStore -----

    @Test
    fun notificationSummaryStore_filtersOwnAndOngoingAndCapsBuffer() {
        assertFalse(NotificationSummaryStore.shouldRecord("com.app.assistant", "com.app.assistant", false))
        assertFalse(NotificationSummaryStore.shouldRecord("com.whatsapp", "com.app.assistant", true))
        assertTrue(NotificationSummaryStore.shouldRecord("com.whatsapp", "com.app.assistant", false))

        repeat(25) { i ->
            NotificationSummaryStore.record(
                NotificationSnapshot(
                    packageName = if (i % 2 == 0) "com.whatsapp" else "com.google.android.gm",
                    appLabel = if (i % 2 == 0) "WhatsApp" else "Gmail",
                    title = "Msg $i",
                    text = "Body $i",
                    timestampMs = 1_000L + i
                )
            )
        }

        val latest = NotificationSummaryStore.getRecent(limit = 20)
        assertEquals(20, latest.size)
        assertEquals("Msg 24", latest[0].title)

        val waOnly = NotificationSummaryStore.getRecent(appFilter = "whatsapp", limit = 5)
        assertEquals(5, waOnly.size)
        assertTrue(waOnly.all { it.appLabel == "WhatsApp" })

        val formatted = NotificationSummaryStore.formatSummary(waOnly.take(2), "WhatsApp")
        assertTrue(formatted.contains("WhatsApp"))
        assertTrue(formatted.contains("Msg 24"))

        NotificationSummaryStore.remove("com.whatsapp", "Msg 24", "Body 24")
        assertEquals("Msg 22", NotificationSummaryStore.getRecent(appFilter = "whatsapp", limit = 1).first().title)

        NotificationSummaryStore.clear()
        val emptySummary = NotificationSummaryStore.formatSummary(emptyList())
        assertTrue(emptySummary.contains("no recent", ignoreCase = true) && emptySummary.contains("notifications", ignoreCase = true))
    }

    @Test
    fun notificationSummaryStore_blocksBankingPaymentsAuthenticatorsAndOtpContent() {
        // Blocked sensitive packages
        assertFalse(NotificationSummaryStore.shouldRecord("com.phonepe.app", "com.app.assistant", false, "Payment", "Paid Rs 500"))
        assertFalse(NotificationSummaryStore.shouldRecord("net.one97.paytm", "com.app.assistant", false, "Wallet", "Updated"))
        assertFalse(NotificationSummaryStore.shouldRecord("com.hdfc.banking", "com.app.assistant", false, "Alert", "Debited"))
        assertFalse(NotificationSummaryStore.shouldRecord("com.google.android.apps.authenticator2", "com.app.assistant", false, "Code", "123456"))
        assertFalse(NotificationSummaryStore.shouldRecord("com.x8bit.bitwarden", "com.app.assistant", false, "Vault", "Copied"))

        // Blocked sensitive content inside ordinary apps
        assertFalse(NotificationSummaryStore.shouldRecord("com.google.android.apps.messaging", "com.app.assistant", false, "Bank", "Your OTP is 482910"))
        assertFalse(NotificationSummaryStore.shouldRecord("com.whatsapp", "com.app.assistant", false, "Alert", "Do not share this code with anyone"))
        assertFalse(NotificationSummaryStore.shouldRecord("com.google.android.gm", "com.app.assistant", false, "Login", "2FA verification code: 9911"))

        // Record() also enforces blocklist defensively
        NotificationSummaryStore.record(
            NotificationSnapshot("com.chase.sig.android", "Chase", "Deposit", "Received", 1000L)
        )
        NotificationSummaryStore.record(
            NotificationSnapshot("com.whatsapp", "WhatsApp", "Security", "Your MPIN was updated", 1001L)
        )
        assertTrue(NotificationSummaryStore.getRecent().isEmpty())

        // Ordinary message still allowed
        assertTrue(NotificationSummaryStore.shouldRecord("com.whatsapp", "com.app.assistant", false, "Leela", "See you at 6 PM!"))
    }

    // ----- ContactsRepository -----

    @Test
    fun cleanContactQuery_stripsWakeWordsStopWordsAndPunctuation() {
        assertEquals("leela", ContactsRepository.cleanContactQuery("Hey Bubbly, call Leela."))
        assertEquals("mom", ContactsRepository.cleanContactQuery("Please send a message to Mom!"))
        assertEquals("rajesh kumar", ContactsRepository.cleanContactQuery("Can you ring Rajesh Kumar?"))
        assertEquals("9876543210", ContactsRepository.cleanContactQuery("Dial 9876543210"))
    }

    // ----- DeviceIntegrationHelper & Phase 11.5 Rules -----

    @Test
    fun encodeTelUri_preservesPlusAndEncodesUssdSymbols() {
        assertEquals("tel:+919876543210", DeviceIntegrationHelper.encodeTelUri("+91 98765-43210"))
        assertEquals("tel:%2A123%23", DeviceIntegrationHelper.encodeTelUri("*123#"))
        assertEquals("tel:5551234", DeviceIntegrationHelper.encodeTelUri("(555) 1234"))
    }

    @Test
    fun resolveSettingsAction_enforcesStrictAllowlist() {
        assertEquals(android.provider.Settings.ACTION_WIFI_SETTINGS, DeviceIntegrationHelper.resolveSettingsAction("wifi")?.first)
        assertEquals(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS, DeviceIntegrationHelper.resolveSettingsAction("Bluetooth settings")?.first)
        assertEquals(android.provider.Settings.ACTION_SOUND_SETTINGS, DeviceIntegrationHelper.resolveSettingsAction("sound")?.first)
        assertEquals(android.provider.Settings.ACTION_DISPLAY_SETTINGS, DeviceIntegrationHelper.resolveSettingsAction("display")?.first)
        assertEquals(android.provider.Settings.ACTION_BATTERY_SAVER_SETTINGS, DeviceIntegrationHelper.resolveSettingsAction("battery")?.first)
        assertEquals(android.provider.Settings.ACTION_SECURITY_SETTINGS, DeviceIntegrationHelper.resolveSettingsAction("security")?.first)

        assertNull(DeviceIntegrationHelper.resolveSettingsAction("shell"))
        assertNull(DeviceIntegrationHelper.resolveSettingsAction("bypass_security"))
        assertNull(DeviceIntegrationHelper.resolveSettingsAction(""))
    }

    @Test
    fun resolveMediaControlKey_mapsSupportedTransportCommandsOnly() {
        assertEquals(android.view.KeyEvent.KEYCODE_MEDIA_PAUSE, DeviceIntegrationHelper.resolveMediaControlKey("pause")?.first)
        assertEquals(android.view.KeyEvent.KEYCODE_MEDIA_PLAY, DeviceIntegrationHelper.resolveMediaControlKey("resume")?.first)
        assertEquals(android.view.KeyEvent.KEYCODE_MEDIA_NEXT, DeviceIntegrationHelper.resolveMediaControlKey("skip")?.first)
        assertEquals(android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS, DeviceIntegrationHelper.resolveMediaControlKey("previous")?.first)
        assertEquals(android.view.KeyEvent.KEYCODE_MEDIA_STOP, DeviceIntegrationHelper.resolveMediaControlKey("stop")?.first)
        assertNull(DeviceIntegrationHelper.resolveMediaControlKey("delete"))
        assertNull(DeviceIntegrationHelper.resolveMediaControlKey(""))
    }

    @Test
    fun phase11Integrations_parseLocallyValidateAllowlistAndPreserveGeneralQuestions() {
        val settingIntent = com.app.assistant.ai.LocalIntentRulesEngine.classify("Open Wi-Fi settings")
        assertEquals(com.app.assistant.domain.SupportedActionType.OPEN_SETTING, settingIntent.actionType)
        assertEquals("Wi-Fi", settingIntent.slots["setting"])

        val mediaIntent = com.app.assistant.ai.LocalIntentRulesEngine.classify("Pause the music")
        assertEquals(com.app.assistant.domain.SupportedActionType.MEDIA_CONTROL, mediaIntent.actionType)
        assertEquals("pause", mediaIntent.slots["control"])

        val calIntent = com.app.assistant.ai.LocalIntentRulesEngine.classify("Schedule meeting with Raj at 3 PM")
        assertEquals(com.app.assistant.domain.SupportedActionType.ADD_CALENDAR_EVENT, calIntent.actionType)
        assertTrue(calIntent.slots["title"]?.contains("Raj", ignoreCase = true) == true)

        // General questions must remain GENERAL_CHAT
        assertEquals(
            com.app.assistant.domain.SupportedActionType.GENERAL_CHAT,
            com.app.assistant.ai.LocalIntentRulesEngine.classify("What is Bluetooth?").actionType
        )

        // StructuredIntentValidator accepts new allowlisted actions & rejects forbidden keys
        val validCal = com.app.assistant.ai.StructuredIntentValidator.parseAndValidate(
            """{"action":"ADD_CALENDAR_EVENT","slots":{"title":"Team Sync","location":"Room 2"},"confidence":0.9}"""
        )
        assertTrue(validCal is com.app.assistant.common.AppResult.Success)

        val blockedSetting = com.app.assistant.ai.StructuredIntentValidator.parseAndValidate(
            """{"action":"OPEN_SETTING","slots":{"setting":"wifi","exec":"rm"}}"""
        )
        assertTrue(blockedSetting is com.app.assistant.common.AppResult.Failure)
    }

    @Test
    fun actionAuthorizationPolicy_gatesCalendarEventWithAuthAndConfirmation() {
        val policy = com.app.assistant.domain.SecurityPolicyConfig(
            voiceAuthEnabled = true,
            requireAuthForNavigationAndAlarms = true
        )
        val engine = com.app.assistant.security.ActionAuthorizationEngine(
            policyProvider = { policy },
            isVoiceAuthConfigured = { true },
            getLockoutRemainingSeconds = { 0L }
        )
        assertTrue(engine.requiresOwnerAuth(com.app.assistant.domain.SupportedActionType.ADD_CALENDAR_EVENT, policy))
        assertTrue(engine.requiresExplicitConfirmation(com.app.assistant.domain.SupportedActionType.ADD_CALENDAR_EVENT, policy))
        assertFalse(engine.requiresOwnerAuth(com.app.assistant.domain.SupportedActionType.OPEN_SETTING, policy))
        assertFalse(engine.requiresOwnerAuth(com.app.assistant.domain.SupportedActionType.MEDIA_CONTROL, policy))
    }
}
