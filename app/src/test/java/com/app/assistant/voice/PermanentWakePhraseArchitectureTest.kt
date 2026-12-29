package com.app.assistant.voice

import com.app.assistant.ai.AiOrchestrator
import com.app.assistant.ai.AiTextProvider
import com.app.assistant.common.AppResult
import com.app.assistant.domain.SecurityPolicyConfig
import com.app.assistant.domain.PendingActionRequest
import com.app.assistant.domain.SupportedActionType
import com.app.assistant.llm.LlmMessage
import com.app.assistant.security.ActionAuthorizationEngine
import com.app.assistant.security.AuthorizationDecision
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Full 18-case regression suite covering Phase 1–3 permanent wake-phrase architecture:
 * phonetic detector, context safety, authoritative state machine, router, provider independence,
 * bounded retry/recovery, duplicate callback suppression, lifecycle interruption, and security gates.
 */
class PermanentWakePhraseArchitectureTest {

    // 1–6: Bare wake phrases (exact, punctuated, phonetic en-IN, greetings) never reach LLM
    @Test
    fun cases1to6_bareWakePhrases_areConsumedLocallyAndNeverReachLlm() = runTest {
        val fake = CountingAiProvider(configured = true)
        val orchestrator = AiOrchestrator(fake)
        val barePhrases = listOf(
            "Hey Bubbly",          // 1
            "Hey, Bubbly!",        // 2
            "Hey Babli",           // 3
            "Hey Bably",           // 4
            "Hey Bubly",           // 5
            "Hi Bubbly",           // 6
            "OK Bubbly.",
            "Hello Babbli",
            "Hey Bubbley",
            "Hey Bobbly",
            "Bubbly"
        )
        for (phrase in barePhrases) {
            val (route, planned) = AssistantCommandRouter.routeAndPlan(phrase, orchestrator)
            assertTrue("Expected ActivateWakeWord for '$phrase' but got $route", route is CommandRouteDecision.ActivateWakeWord)
            assertEquals("Planned intent must be null for bare wake phrase '$phrase'", null, planned)
            assertEquals("LLM must never be called for '$phrase'", 0, fake.completeCalls)
            assertEquals("LLM stream must never be called for '$phrase'", 0, fake.streamCalls)
        }
    }

    // 7–8: Combined wake phrase + command strips ONLY wake prefix and routes accurately
    @Test
    fun cases7to8_combinedWakePhraseAndCommand_stripPrefixAndRouteSecurely() = runTest {
        val fake = CountingAiProvider(configured = false)
        val orchestrator = AiOrchestrator(fake)

        val (r7, p7) = AssistantCommandRouter.routeAndPlan("Hey Bubbly, set an alarm for 6 AM", orchestrator)
        assertTrue(r7 is CommandRouteDecision.RunLocalIntent)
        val local7 = r7 as CommandRouteDecision.RunLocalIntent
        assertEquals("set an alarm for 6 AM", local7.cleanText)
        assertEquals(SupportedActionType.SET_ALARM, local7.intent.actionType)
        assertEquals("6 AM", local7.intent.slots["time_expression"])
        assertTrue(p7 is AppResult.Success)
        assertEquals(0, fake.completeCalls)

        val (r8, p8) = AssistantCommandRouter.routeAndPlan("Hey Babli, what is the weather?", orchestrator)
        assertTrue(r8 is CommandRouteDecision.RunLocalIntent)
        val local8 = r8 as CommandRouteDecision.RunLocalIntent
        assertEquals("what is the weather?", local8.cleanText)
        assertEquals(SupportedActionType.GET_WEATHER, local8.intent.actionType)
        assertTrue(p8 is AppResult.Success)
        assertEquals(0, fake.completeCalls)
    }

    // 9–11: Contact names & ordinary conversations are NEVER hijacked
    @Test
    fun cases9to11_contactNamesAndOrdinaryConversations_areNeverHijacked() = runTest {
        val fake = CountingAiProvider(configured = true, reply = """{"action":"GENERAL_CHAT"}""")
        val orchestrator = AiOrchestrator(fake)

        // 9: "Call Babli" stays a CALL command for Babli
        val (r9, _) = AssistantCommandRouter.routeAndPlan("Call Babli", orchestrator)
        assertTrue("Expected RunLocalIntent for 'Call Babli' but got $r9", r9 is CommandRouteDecision.RunLocalIntent)
        val call9 = r9 as CommandRouteDecision.RunLocalIntent
        assertEquals(SupportedActionType.CALL, call9.intent.actionType)
        assertEquals("Babli", call9.intent.slots["contact"])

        // 10: Standalone "Babli" without greeting is NOT a wake phrase
        val (r10, _) = AssistantCommandRouter.routeAndPlan("Babli", orchestrator)
        assertTrue("Expected NeedsAiOrClassifier for standalone 'Babli' but got $r10", r10 is CommandRouteDecision.NeedsAiOrClassifier)

        // 11: Ordinary sentences containing similar words stay normal conversations
        listOf(
            "What is a bubbly drink?",
            "I like bubble tea",
            "Tell me about Bobby",
            "My baby is sleeping",
            "Send Babli a message saying hello",
            "bubbly water tastes crisp",
            "Hey bubble tea looks fun"
        ).forEach { sentence ->
            val route = AssistantCommandRouter.route(sentence, hasActiveLockState = false)
            assertFalse("Sentence '$sentence' must never activate wake word!", route is CommandRouteDecision.ActivateWakeWord)
        }
    }

    // 12: No AI provider configured does not break wake activation or local commands
    @Test
    fun case12_noAiProviderConfigured_wakeAndLocalCommandsWork_chatGetsConfigMessage() = runTest {
        assertTrue(
            WakePhraseActivationPolicy.canRunLocalWakeWord(
                isWakeWordEnabled = true,
                isModelInstalled = true,
                hasMicPermission = true
            )
        )
        val unconfigured = CountingAiProvider(configured = false)
        val orchestrator = AiOrchestrator(unconfigured)

        val (wakeRoute, wakeRes) = AssistantCommandRouter.routeAndPlan("Hey Bubbly", orchestrator)
        assertTrue(wakeRoute is CommandRouteDecision.ActivateWakeWord)
        assertEquals(null, wakeRes)

        val (alarmRoute, alarmRes) = AssistantCommandRouter.routeAndPlan("Set an alarm for 7 AM", orchestrator)
        assertTrue(alarmRoute is CommandRouteDecision.RunLocalIntent)
        assertEquals(SupportedActionType.SET_ALARM, (alarmRes as AppResult.Success).data.actionType)

        // Genuine general-knowledge question gets the configuration notice cleanly
        val (chatRoute, chatRes) = AssistantCommandRouter.routeAndPlan("Explain quantum entanglement", orchestrator)
        assertTrue(chatRoute is CommandRouteDecision.NeedsAiOrClassifier)
        assertTrue((chatRes as AppResult.Success).data.naturalReply.contains("No AI provider", ignoreCase = true))
    }

    // 13–17: State machine empty result, error/timeout bounded retry, duplicate callbacks, restart, lifecycle
    @Test
    fun cases13to17_stateMachine_handlesEmptyErrorDuplicateRestartAndLifecycle() {
        val sm = AssistantConversationStateMachine(maxWakeRetries = 1)
        assertEquals(AssistantConversationState.IDLE, sm.state.value)

        // 16: Wake phrase activates listening transition
        val s1 = sm.beginListeningSession(fromWakePhrase = false)
        assertEquals(AssistantConversationState.LISTENING_FOR_COMMAND, sm.state.value)
        assertTrue(sm.onWakePhraseDetected(s1))
        assertEquals(AssistantConversationState.WAKE_PHRASE_DETECTED, sm.state.value)

        // 15: Duplicate wake/error/result callbacks for s1 are dropped
        assertFalse(sm.onWakePhraseDetected(s1))
        assertFalse(sm.onCommandAccepted(s1))
        assertEquals(RecoveryAction.None, sm.onEmptyResult(s1))
        assertEquals(RecoveryAction.None, sm.onRecognitionError(s1, isRetriable = true))

        // Start command listening session after wake activation
        val s2 = sm.beginListeningSession(fromWakePhrase = true)
        assertEquals(AssistantConversationState.LISTENING_FOR_COMMAND, sm.state.value)

        // 13: Empty result after wake phrase gets ONE bounded retry (never infinite loop)
        val retry1 = sm.onEmptyResult(s2)
        assertTrue(retry1 is RecoveryAction.RetryCommandListening)
        assertEquals(AssistantConversationState.ERROR_RECOVERY, sm.state.value)

        val s3 = sm.beginListeningSession(fromWakePhrase = true)
        // 14: Second consecutive timeout/error stops cleanly to IDLE (bounded!)
        val afterRetry = sm.onRecognitionError(s3, isRetriable = true)
        assertEquals(RecoveryAction.ReturnToIdle, afterRetry)
        assertEquals(AssistantConversationState.IDLE, sm.state.value)

        // Non-retriable error (permission denied / audio hardware) returns immediately to IDLE
        val s4 = sm.beginListeningSession(fromWakePhrase = true)
        assertEquals(RecoveryAction.ReturnToIdle, sm.onRecognitionError(s4, isRetriable = false))
        assertEquals(AssistantConversationState.IDLE, sm.state.value)

        // 17: App backgrounded / audio focus lost invalidates session cleanly
        val s5 = sm.beginListeningSession(fromWakePhrase = true)
        sm.onAppBackgrounded(keepListeningForScreenMode = false)
        assertEquals(AssistantConversationState.IDLE, sm.state.value)
        assertFalse(sm.onCommandAccepted(s5))

        // Screen mode active preserves state
        val s6 = sm.beginListeningSession(fromWakePhrase = false)
        sm.onAppBackgrounded(keepListeningForScreenMode = true)
        assertEquals(AssistantConversationState.LISTENING_FOR_COMMAND, sm.state.value)
        sm.onAudioFocusLost()
        assertEquals(AssistantConversationState.IDLE, sm.state.value)
        assertFalse(sm.onCommandAccepted(s6))
    }

    // 18: Wake activation never grants authorization for sensitive actions
    @Test
    fun case18_wakePhraseDetection_neverBypassesSecurityAuthorization() {
        val sm = AssistantConversationStateMachine()
        val s1 = sm.beginListeningSession(fromWakePhrase = false)
        assertTrue(sm.onWakePhraseDetected(s1))

        val routerDecision = AssistantCommandRouter.route("Hey Babli, call Leela", hasActiveLockState = false)
        assertTrue(routerDecision is CommandRouteDecision.RunLocalIntent)
        val intent = (routerDecision as CommandRouteDecision.RunLocalIntent).intent
        assertEquals(SupportedActionType.CALL, intent.actionType)

        val authEngine = ActionAuthorizationEngine(
            policyProvider = { SecurityPolicyConfig(voiceAuthEnabled = true, biometricFallbackEnabled = true, requireConfirmationForCalls = true) },
            isVoiceAuthConfigured = { true },
            getLockoutRemainingSeconds = { 0L }
        )
        val eval = authEngine.evaluate(
            PendingActionRequest(
                id = "req-wake-call",
                actionType = intent.actionType,
                title = "Outgoing Phone Call",
                description = "Call Leela",
                targetLabel = "Leela"
            )
        )
        assertTrue("Sensitive action after wake phrase must STILL require owner verification!", eval is AuthorizationDecision.NeedsOwnerVerification)
    }

    private class CountingAiProvider(
        private val configured: Boolean,
        private val reply: String? = null
    ) : AiTextProvider {
        var completeCalls = 0
        var streamCalls = 0
        override fun isConfigured(): Boolean = configured
        override suspend fun complete(messages: List<LlmMessage>): String? {
            completeCalls++
            return reply
        }
        override fun stream(messages: List<LlmMessage>): Flow<String> = flow {
            streamCalls++
            if (reply != null) emit(reply)
        }
    }
}
