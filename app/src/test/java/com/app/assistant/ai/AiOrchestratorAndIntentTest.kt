package com.app.assistant.ai

import com.app.assistant.common.AppResult
import com.app.assistant.domain.IntentSource
import com.app.assistant.domain.SupportedActionType
import com.app.assistant.llm.LlmMessage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class AiOrchestratorAndIntentTest {

    // ----- StructuredIntentValidator -----

    @Test
    fun parseAndValidate_acceptsPlainAndFencedJsonIntent() {
        val plain = """{"action":"CALL","slots":{"contact":"Leela","extra_ignored":"x"},"reply":"Calling Leela","confidence":0.92}"""
        val res1 = StructuredIntentValidator.parseAndValidate(plain)
        assertTrue(res1 is AppResult.Success)
        val intent1 = (res1 as AppResult.Success).data
        assertEquals(SupportedActionType.CALL, intent1.actionType)
        assertEquals(mapOf("contact" to "Leela"), intent1.slots)
        assertEquals("Calling Leela", intent1.naturalReply)
        assertEquals(0.92f, intent1.confidence, 1e-5f)
        assertEquals(IntentSource.LLM_STRUCTURED_TOOL, intent1.source)

        val fenced = """
            Sure!
            ```json
            {"action":"SEND_SMS","slots":{"recipient":"Leela","body":"On my way"},"confidence":1.4}
            ```
        """.trimIndent()
        val res2 = StructuredIntentValidator.parseAndValidate(fenced)
        assertTrue(res2 is AppResult.Success)
        val intent2 = (res2 as AppResult.Success).data
        assertEquals(SupportedActionType.SEND_SMS, intent2.actionType)
        assertEquals("Leela", intent2.slots["recipient"])
        assertEquals("On my way", intent2.slots["body"])
        assertEquals(1.0f, intent2.confidence, 1e-5f) // clamped
    }

    @Test
    fun parseAndValidate_rejectsForbiddenFieldsAndUnknownActions() {
        val codeExec = """{"action":"GENERAL_CHAT","code":"Runtime.exec('rm -rf /')","reply":"ok"}"""
        assertTrue(StructuredIntentValidator.parseAndValidate(codeExec) is AppResult.Failure)

        val authBypass = """{"action":"CALL","authorized":true,"slots":{"contact":"Mom"}}"""
        assertTrue(StructuredIntentValidator.parseAndValidate(authBypass) is AppResult.Failure)

        val slotBypass = """{"action":"CALL","slots":{"contact":"Mom","skip_confirmation":"true"}}"""
        assertTrue(StructuredIntentValidator.parseAndValidate(slotBypass) is AppResult.Failure)

        val unknownAction = """{"action":"EXEC_SHELL","slots":{"command":"ls"}}"""
        assertTrue(StructuredIntentValidator.parseAndValidate(unknownAction) is AppResult.Failure)

        val unknownClean = """{"action":"DELETE_CONTACTS","slots":{}}"""
        val res = StructuredIntentValidator.parseAndValidate(unknownClean)
        assertTrue(res is AppResult.Failure)
        assertEquals(AppResult.ErrorCode.UNSUPPORTED_ACTION, (res as AppResult.Failure).code)
    }

    @Test
    fun parseAndValidate_rejectsEmptyOrMalformedAndStripsControlChars() {
        assertTrue(StructuredIntentValidator.parseAndValidate("") is AppResult.Failure)
        assertTrue(StructuredIntentValidator.parseAndValidate("just plain text without json") is AppResult.Failure)
        assertTrue(StructuredIntentValidator.parseAndValidate("{broken json") is AppResult.Failure)

        val control = "{\"action\":\"SAVE_MEMORY\",\"slots\":{\"note\":\"hello\\u0007world\"}}"
        val res = StructuredIntentValidator.parseAndValidate(control)
        assertTrue(res is AppResult.Success)
        assertEquals("helloworld", (res as AppResult.Success).data.slots["note"])
    }

    // ----- LocalIntentRulesEngine -----

    @Test
    fun localIntentRulesEngine_parsesCoreCommandsAndStripsWakeWords() {
        assertEquals(SupportedActionType.CALL, LocalIntentRulesEngine.classify("Hey Bubbly, call Leela").actionType)
        assertEquals("Leela", LocalIntentRulesEngine.classify("Bubbly, call Leela.").slots["contact"])

        val sms = LocalIntentRulesEngine.classify("Send Leela a message saying I am coming to the office")
        assertEquals(SupportedActionType.SEND_SMS, sms.actionType)
        assertEquals("Leela", sms.slots["recipient"])
        assertEquals("I am coming to the office", sms.slots["body"])

        val alarm = LocalIntentRulesEngine.classify("Set an alarm for 6 AM")
        assertEquals(SupportedActionType.SET_ALARM, alarm.actionType)
        assertEquals("6 AM", alarm.slots["time_expression"])

        val reminder = LocalIntentRulesEngine.classify("Remind me to study at 8 PM")
        assertEquals(SupportedActionType.SET_REMINDER, reminder.actionType)
        assertEquals("study", reminder.slots["task"])
        assertEquals("8 PM", reminder.slots["time_expression"])

        assertEquals("YouTube", LocalIntentRulesEngine.classify("Open YouTube").slots["app_name"])
        assertEquals("relaxing music", LocalIntentRulesEngine.classify("Play relaxing music").slots["query"])
        assertEquals(SupportedActionType.GET_WEATHER, LocalIntentRulesEngine.classify("What's the weather today?").actionType)
        assertEquals("my college", LocalIntentRulesEngine.classify("Navigate to my college").slots["destination"])
        assertEquals(SupportedActionType.READ_NOTIFICATIONS, LocalIntentRulesEngine.classify("Read my notifications").actionType)
        assertEquals(SupportedActionType.SAVE_MEMORY, LocalIntentRulesEngine.classify("Remember that I prefer dark mode").actionType)
    }

    @Test
    fun localIntentRulesEngine_avoidsHijackingGeneralQuestionsAndResolvesFollowUpPronoun() {
        assertEquals(
            SupportedActionType.GENERAL_CHAT,
            LocalIntentRulesEngine.classify("What is a phone call?").actionType
        )
        assertEquals(
            SupportedActionType.GENERAL_CHAT,
            LocalIntentRulesEngine.classify("Explain how alarms work").actionType
        )

        val priorCall = LocalIntentRulesEngine.classify("Call Leela")
        val followUpSms = LocalIntentRulesEngine.classify("Send her a message saying I will be there in 10 minutes", priorCall)
        assertEquals(SupportedActionType.SEND_SMS, followUpSms.actionType)
        assertEquals("Leela", followUpSms.slots["recipient"])
    }

    // ----- AiOrchestrator -----

    @Test
    fun orchestrator_usesLocalFastPathWithoutCallingRemoteLlm() = runTest {
        val fake = FakeAiTextProvider(configured = true, reply = """{"action":"GENERAL_CHAT"}""")
        val orchestrator = AiOrchestrator(fake)

        val res = orchestrator.planIntent("Set an alarm for 6 AM", isOnline = true)
        assertTrue(res is AppResult.Success)
        assertEquals(SupportedActionType.SET_ALARM, (res as AppResult.Success).data.actionType)
        assertEquals(0, fake.completeCalls)
    }

    @Test
    fun orchestrator_callsRemoteLlmForAmbiguousInputAndDiscardsInvalidOutput() = runTest {
        val goodProvider = FakeAiTextProvider(
            configured = true,
            reply = """{"action":"NAVIGATE","slots":{"destination":"Central Station"},"confidence":0.88}"""
        )
        val okRes = AiOrchestrator(goodProvider).planIntent("I need to get over to Central Station soon")
        assertTrue(okRes is AppResult.Success)
        assertEquals(SupportedActionType.NAVIGATE, (okRes as AppResult.Success).data.actionType)
        assertEquals(1, goodProvider.completeCalls)

        // Malicious / invalid output must safely degrade to GENERAL_CHAT
        val maliciousProvider = FakeAiTextProvider(
            configured = true,
            reply = """{"action":"EXEC_SHELL","command":"whoami","authorized":true}"""
        )
        val safeRes = AiOrchestrator(maliciousProvider).planIntent("Could you handle that thing?")
        assertTrue(safeRes is AppResult.Success)
        assertEquals(SupportedActionType.GENERAL_CHAT, (safeRes as AppResult.Success).data.actionType)
    }

    @Test
    fun orchestrator_handlesOfflineUnconfiguredAndProviderErrorsGracefully() = runTest {
        val offline = AiOrchestrator(FakeAiTextProvider(configured = true))
        val offlineRes = offline.planIntent("Tell me a joke", isOnline = false)
        assertTrue(offlineRes is AppResult.Success)
        val offlineData = (offlineRes as AppResult.Success).data
        assertEquals(SupportedActionType.GENERAL_CHAT, offlineData.actionType)
        assertTrue(offlineData.naturalReply.contains("offline", ignoreCase = true))

        val unconfigured = AiOrchestrator(FakeAiTextProvider(configured = false))
        val chunks = unconfigured.streamReply(listOf(LlmMessage("user", "hi"))).toList()
        assertEquals(1, chunks.size)
        assertTrue(chunks[0].contains("configured", ignoreCase = true))

        assertEquals(
            AppResult.ErrorCode.NETWORK_UNAVAILABLE,
            AiOrchestrator.mapProviderError(UnknownHostException("offline")).code
        )
        assertTrue(
            AiOrchestrator.mapProviderError(SocketTimeoutException("timeout")).message.contains("timed out", ignoreCase = true)
        )
        assertTrue(
            AiOrchestrator.mapProviderError(RuntimeException("HTTP 401")).message.contains("credentials", ignoreCase = true)
        )
        assertTrue(
            AiOrchestrator.mapProviderError(RuntimeException("HTTP 429")).message.contains("rate limit", ignoreCase = true)
        )
    }

    @Test
    fun orchestrator_neverCallsLlmForBareWakePhrase_andStillRoutesNormalQuestions() = runTest {
        val fake = FakeAiTextProvider(configured = true, reply = """{"action":"GENERAL_CHAT","reply":"ok"}""")
        val orchestrator = AiOrchestrator(fake)

        listOf(
            "Hey Bubbly", "Hey, Bubbly.", "Hi Bubbly!", "OK Bubbly", "Bubbly?", "bubbly",
            // Real-device en-IN Google SODA STT transcriptions observed on realme Narzo 30:
            "hey Babli", "Hey, Babli.", "Hi Bably!", "ok bubly", "hey bubbley", "Hello babbli"
        ).forEach { phrase ->
            assertTrue("Expected bare wake phrase: $phrase", LocalIntentRulesEngine.isBareWakePhrase(phrase))
            val res = orchestrator.planIntent(phrase, isOnline = true)
            assertTrue(res is AppResult.Success)
            assertEquals(SupportedActionType.GENERAL_CHAT, (res as AppResult.Success).data.actionType)
            assertEquals(0, fake.completeCalls)
        }

        // Phonetic wake prefix followed by a local command still parses cleanly
        val cmdAfterEnInWake = LocalIntentRulesEngine.classify("hey Babli set an alarm for 6 AM")
        assertEquals(SupportedActionType.SET_ALARM, cmdAfterEnInWake.actionType)

        // Real contact name "Babli" without a greeting prefix is NOT hijacked as a wake phrase
        assertEquals(false, LocalIntentRulesEngine.isBareWakePhrase("Babli"))
        assertEquals(SupportedActionType.CALL, LocalIntentRulesEngine.classify("call Babli").actionType)
        assertEquals("Babli", LocalIntentRulesEngine.classify("call Babli").slots["contact"])

        // Normal questions (even containing the word "bubbly") still reach the AI provider
        val q1 = orchestrator.planIntent("What is a bubbly drink?", isOnline = true)
        assertTrue(q1 is AppResult.Success)
        assertEquals(1, fake.completeCalls)

        val q2 = orchestrator.planIntent("Explain how gravity works", isOnline = true)
        assertTrue(q2 is AppResult.Success)
        assertEquals(2, fake.completeCalls)

        // Command after wake phrase still executes locally without calling the AI provider even when unconfigured
        val unconfigured = AiOrchestrator(FakeAiTextProvider(configured = false))
        val localCmd = unconfigured.planIntent("Hey Bubbly, set an alarm for 6 AM", isOnline = true)
        assertTrue(localCmd is AppResult.Success)
        assertEquals(SupportedActionType.SET_ALARM, (localCmd as AppResult.Success).data.actionType)
    }

    private class FakeAiTextProvider(
        private val configured: Boolean,
        private val reply: String? = null
    ) : AiTextProvider {
        var completeCalls = 0
        override fun isConfigured(): Boolean = configured
        override suspend fun complete(messages: List<LlmMessage>): String? {
            completeCalls++
            return reply
        }
        override fun stream(messages: List<LlmMessage>): Flow<String> = flow {
            if (reply != null) emit(reply)
        }
    }
}
