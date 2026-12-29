package com.app.assistant.voice

import android.speech.SpeechRecognizer
import com.app.assistant.speech.VoiceState
import com.app.assistant.speech.VoiceStateMachine
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class VoicePipelineAndWakeWordTest {

    private val sampleTokensTxt = listOf(
        "<blk> 0",
        "▁HE 49",
        "Y 17",
        "▁HI 397",
        "▁BU 355",
        "B 34",
        "LY 51",
        "   ",
        "▁A\t10"
    )

    @Before
    fun resetServiceState() {
        WakeWordServiceState.reset()
        WakeWordServiceState.setMuted(false)
    }

    @Test
    fun parseVocabulary_ignoresBlankLinesAndExtractsTokens() {
        val vocab = KeywordTokenizer.parseVocabulary(sampleTokensTxt)
        assertTrue(vocab.contains("▁HE"))
        assertTrue(vocab.contains("Y"))
        assertTrue(vocab.contains("▁HI"))
        assertTrue(vocab.contains("▁BU"))
        assertTrue(vocab.contains("B"))
        assertTrue(vocab.contains("LY"))
        assertTrue(vocab.contains("▁A"))
        assertEquals(8, vocab.size)
    }

    @Test
    fun tokenizePhrase_matchesExactBpeSequenceForBubblyWakePhrases() {
        val vocab = KeywordTokenizer.parseVocabulary(sampleTokensTxt)

        assertEquals(
            listOf("▁HE", "Y", "▁BU", "B", "B", "LY"),
            KeywordTokenizer.tokenizePhrase("hey bubbly", vocab)
        )
        assertEquals(
            listOf("▁HI", "▁BU", "B", "B", "LY"),
            KeywordTokenizer.tokenizePhrase("HI BUBBLY", vocab)
        )
        assertEquals(
            listOf("▁BU", "B", "B", "LY"),
            KeywordTokenizer.tokenizePhrase("  Bubbly  ", vocab)
        )
    }

    @Test
    fun tokenizePhrase_returnsNullWhenTokenMissingOrVocabEmpty() {
        val vocab = KeywordTokenizer.parseVocabulary(sampleTokensTxt)
        assertNull(KeywordTokenizer.tokenizePhrase("HEY BUBBLY", emptySet()))
        assertNull(KeywordTokenizer.tokenizePhrase("UNKNOWN PHRASE", vocab))
        assertNull(KeywordTokenizer.tokenizePhrase("   ", vocab))
    }

    @Test
    fun buildBubblyKeywordsContent_defaultsToHeyAndHiBubblyOnly() {
        val vocab = KeywordTokenizer.parseVocabulary(sampleTokensTxt)
        val content = KeywordTokenizer.buildBubblyKeywordsContent(
            vocabulary = vocab,
            boostingScore = 1.5f,
            triggerThreshold = 0.25f
        )
        val lines = content.trim().lines()
        assertEquals(2, lines.size)
        assertEquals("▁HE Y ▁BU B B LY :1.50 #0.25", lines[0])
        assertEquals("▁HI ▁BU B B LY :1.50 #0.25", lines[1])
    }

    @Test
    fun buildBubblyKeywordsContent_includesBareBubblyWhenOptedIn() {
        val vocab = KeywordTokenizer.parseVocabulary(sampleTokensTxt)
        val content = KeywordTokenizer.buildBubblyKeywordsContent(
            vocabulary = vocab,
            boostingScore = 1.5f,
            triggerThreshold = 0.25f,
            includeBareBubbly = true
        )
        val lines = content.trim().lines()
        assertEquals(3, lines.size)
        assertEquals("▁HE Y ▁BU B B LY :1.50 #0.25", lines[0])
        assertEquals("▁HI ▁BU B B LY :1.50 #0.25", lines[1])
        assertEquals("▁BU B B LY :1.20 #0.35", lines[2])
    }

    @Test
    fun voiceHandoffPolicy_postsAlertNotificationOnBalOrLockscreenAndPausesForScreenShare() {
        // Foreground, interactive, unlocked, launch succeeded -> no redundant notification
        assertFalse(
            VoiceHandoffPolicy.shouldPostWakeAlertNotification(
                isAppInForeground = true,
                isScreenInteractive = true,
                isDeviceLocked = false,
                directLaunchThrew = false
            )
        )
        // Backgrounded, locked, screen off, or startActivity threw -> MUST post tap-to-open alert
        assertTrue(VoiceHandoffPolicy.shouldPostWakeAlertNotification(false, true, false, false))
        assertTrue(VoiceHandoffPolicy.shouldPostWakeAlertNotification(true, true, true, false))
        assertTrue(VoiceHandoffPolicy.shouldPostWakeAlertNotification(true, false, false, false))
        assertTrue(VoiceHandoffPolicy.shouldPostWakeAlertNotification(true, true, false, true))

        // Screen share + hands-free owns microphone -> pause wake word; otherwise allow wake word
        assertTrue(VoiceHandoffPolicy.shouldPauseForScreenCapture(isScreenCaptureActive = true, isScreenHandsFreeActive = true))
        assertFalse(VoiceHandoffPolicy.shouldPauseForScreenCapture(isScreenCaptureActive = true, isScreenHandsFreeActive = false))
        assertFalse(VoiceHandoffPolicy.shouldPauseForScreenCapture(isScreenCaptureActive = false, isScreenHandsFreeActive = true))
        assertFalse(VoiceHandoffPolicy.shouldPauseForScreenCapture(isScreenCaptureActive = false, isScreenHandsFreeActive = false))
    }

    @Test
    fun installVerifiedFilesFromExtractedDir_acceptsExactSha256AndRejectsTamperedOrMissing() {
        val tempRoot = createTempDir(prefix = "bubbly_kws_test_")
        try {
            val extracted = java.io.File(tempRoot, "extracted/sherpa-onnx-kws-test").apply { mkdirs() }
            val target = java.io.File(tempRoot, "target").apply { mkdirs() }
            val payload = "dummy-kws-model-bytes".toByteArray(Charsets.UTF_8)
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(payload)
                .joinToString("") { "%02x".format(it) }
            val modelFile = java.io.File(extracted, "tokens.txt").apply { writeBytes(payload) }

            val validSpec = listOf(
                WakeWordModelManager.ModelFileSpec(
                    url = "https://example.invalid/tokens.txt",
                    localName = "tokens.txt",
                    expectedSizeBytes = payload.size.toLong(),
                    expectedSha256 = digest
                )
            )

            // Valid nested extracted file installs cleanly
            assertNull(WakeWordModelManager.installVerifiedFilesFromExtractedDir(extracted.parentFile!!, target, validSpec))
            assertTrue(java.io.File(target, "tokens.txt").exists())

            // Tampered file with same length MUST be rejected
            val badTarget = java.io.File(tempRoot, "bad_target").apply { mkdirs() }
            modelFile.writeBytes("Xummy-kws-model-bytes".toByteArray(Charsets.UTF_8))
            val mismatchError = WakeWordModelManager.installVerifiedFilesFromExtractedDir(extracted.parentFile!!, badTarget, validSpec)
            assertNotNull(mismatchError)
            assertTrue(mismatchError!!.contains("SHA-256", ignoreCase = true))
            assertFalse(java.io.File(badTarget, "tokens.txt").exists())

            // Missing file MUST be rejected
            val missingSpec = validSpec + WakeWordModelManager.ModelFileSpec(
                url = "https://example.invalid/missing.onnx",
                localName = "missing.onnx",
                expectedSizeBytes = 10L,
                expectedSha256 = digest
            )
            modelFile.writeBytes(payload)
            val missingError = WakeWordModelManager.installVerifiedFilesFromExtractedDir(extracted.parentFile!!, badTarget, missingSpec)
            assertNotNull(missingError)
            assertTrue(missingError!!.contains("missing", ignoreCase = true))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test(expected = IllegalStateException::class)
    fun buildBubblyKeywordsContent_throwsWhenRequiredTokensAbsent() {
        val unrelatedVocab = KeywordTokenizer.parseVocabulary(listOf("<blk> 0", "▁CAT 1"))
        KeywordTokenizer.buildBubblyKeywordsContent(unrelatedVocab)
    }

    @Test
    fun voiceStateMachine_standardLifecycle_nonHandsFree() {
        val events = mutableListOf<String>()
        val machine = VoiceStateMachine(
            isHandsFree = false,
            callback = recordingCallback(events)
        )

        assertEquals(VoiceState.IDLE, machine.getCurrentState())
        machine.onUserStartedListening()
        assertEquals(VoiceState.LISTENING, machine.getCurrentState())

        machine.onSpeechEndDetected(floatArrayOf(0.1f, -0.1f))
        assertEquals(VoiceState.PROCESSING, machine.getCurrentState())

        machine.onTtsStateChanged(true)
        assertEquals(VoiceState.BOT_SPEAKING, machine.getCurrentState())

        machine.onTtsStateChanged(false)
        assertEquals(VoiceState.IDLE, machine.getCurrentState())
        assertTrue(events.contains("listening"))
        assertTrue(events.contains("processing:2"))
        assertTrue(events.contains("speaking"))
        assertTrue(events.contains("idle"))
    }

    @Test
    fun voiceStateMachine_handsFreeAutoLoopsAfterTtsStops() {
        val events = mutableListOf<String>()
        val machine = VoiceStateMachine(
            isHandsFree = true,
            callback = recordingCallback(events)
        )

        machine.onUserStartedListening()
        machine.onSpeechEndDetected(floatArrayOf(0.2f))
        machine.onTtsStateChanged(true)
        assertEquals(VoiceState.BOT_SPEAKING, machine.getCurrentState())

        machine.onTtsStateChanged(false)
        assertEquals(VoiceState.LISTENING, machine.getCurrentState())
    }

    @Test
    fun voiceStateMachine_ignoresSpeechDuringEchoBleedWindow() {
        var now = 1000L
        var stopTtsCount = 0
        val machine = VoiceStateMachine(
            isHandsFree = false,
            callback = object : VoiceStateMachine.StateCallback {
                override fun onTransitionToListening() {}
                override fun onTransitionToProcessing(speechSamples: FloatArray) {}
                override fun onTransitionToBotSpeaking() {}
                override fun onTransitionToIdle() {}
                override fun stopTtsPlayback() {
                    stopTtsCount++
                }
                override fun onMicReady(ready: Boolean) {}
            },
            timeProvider = { now }
        )

        machine.onUserStartedListening()
        machine.onSpeechEndDetected(floatArrayOf(0.1f))
        machine.onTtsStateChanged(true)

        // 150ms after TTS started (< 300ms echo-bleed window)
        now = 1150L
        machine.onSpeechStartDetected()
        assertEquals(VoiceState.BOT_SPEAKING, machine.getCurrentState())
        assertEquals(0, stopTtsCount)
    }

    @Test
    fun voiceStateMachine_bargeInSetsListeningBeforeStoppingTtsAndPreventsReentrantRace() {
        var now = 1000L
        var stateDuringStopTts: VoiceState? = null
        var stopTtsCount = 0
        lateinit var machine: VoiceStateMachine

        machine = VoiceStateMachine(
            isHandsFree = false,
            callback = object : VoiceStateMachine.StateCallback {
                override fun onTransitionToListening() {}
                override fun onTransitionToProcessing(speechSamples: FloatArray) {}
                override fun onTransitionToBotSpeaking() {}
                override fun onTransitionToIdle() {}
                override fun stopTtsPlayback() {
                    stopTtsCount++
                    stateDuringStopTts = machine.getCurrentState()
                    // Simulate synchronous re-entrant callback from TTS engine stop()
                    machine.onTtsStateChanged(false)
                }
                override fun onMicReady(ready: Boolean) {}
            },
            timeProvider = { now }
        )

        machine.onUserStartedListening()
        machine.onSpeechEndDetected(floatArrayOf(0.1f))
        machine.onTtsStateChanged(true)

        // 450ms after TTS started (>= 300ms)
        now = 1450L
        machine.onSpeechStartDetected()

        assertEquals(1, stopTtsCount)
        assertEquals(VoiceState.LISTENING, stateDuringStopTts)
        assertEquals(VoiceState.LISTENING, machine.getCurrentState())
    }

    @Test
    fun voiceStateMachine_onErrorAndResetRecoverToIdle() {
        val events = mutableListOf<String>()
        val machine = VoiceStateMachine(
            isHandsFree = true,
            callback = recordingCallback(events)
        )

        machine.onUserStartedListening()
        machine.onSpeechEndDetected(floatArrayOf(0.1f))
        assertEquals(VoiceState.PROCESSING, machine.getCurrentState())
        machine.onError()
        assertEquals(VoiceState.IDLE, machine.getCurrentState())

        machine.onUserStartedListening()
        assertEquals(VoiceState.LISTENING, machine.getCurrentState())
        machine.resetToIdle()
        assertEquals(VoiceState.IDLE, machine.getCurrentState())
    }

    @Test
    fun voiceErrorMapper_returnsMessagesAndRetryPolicy() {
        val codes = listOf(
            SpeechRecognizer.ERROR_AUDIO,
            SpeechRecognizer.ERROR_CLIENT,
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS,
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
            SpeechRecognizer.ERROR_SERVER,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
            10, 11, 12, 13, 999
        )
        for (code in codes) {
            assertTrue("Expected non-blank message for code $code", VoiceErrorMapper.describeSpeechError(code).isNotBlank())
        }

        assertFalse(VoiceErrorMapper.isRetriableInHandsFree(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS))
        assertFalse(VoiceErrorMapper.isRetriableInHandsFree(SpeechRecognizer.ERROR_AUDIO))
        assertTrue(VoiceErrorMapper.isRetriableInHandsFree(SpeechRecognizer.ERROR_NO_MATCH))
        assertTrue(VoiceErrorMapper.isRetriableInHandsFree(SpeechRecognizer.ERROR_SPEECH_TIMEOUT))
        assertTrue(VoiceErrorMapper.isRetriableInHandsFree(SpeechRecognizer.ERROR_NETWORK))
    }

    @Test
    fun wakeWordServiceState_propagatesStateMutePauseAndDetectionEvents() = runTest {
        WakeWordServiceState.updateState(WakeWordState.LISTENING)
        assertEquals(WakeWordState.LISTENING, WakeWordServiceState.state.value)
        assertNull(WakeWordServiceState.lastError.value)

        WakeWordServiceState.setMuted(true)
        assertTrue(WakeWordServiceState.isMuted.value)

        WakeWordServiceState.setPausedForCommand(true)
        assertTrue(WakeWordServiceState.isPausedForCommand.value)

        val expectedEvent = WakeWordDetectionEvent(keyword = "HEY BUBBLY", timestampMs = 42_000L)
        val receivedDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            WakeWordServiceState.detectionEvents.first()
        }
        WakeWordServiceState.emitDetection(expectedEvent)
        val received = receivedDeferred.await()
        assertNotNull(received)
        assertEquals("HEY BUBBLY", received.keyword)
        assertEquals(42_000L, received.timestampMs)

        WakeWordServiceState.updateState(WakeWordState.ERROR, "Mic busy")
        assertEquals(WakeWordState.ERROR, WakeWordServiceState.state.value)
        assertEquals("Mic busy", WakeWordServiceState.lastError.value)

        WakeWordServiceState.reset()
        assertEquals(WakeWordState.STOPPED, WakeWordServiceState.state.value)
        assertNull(WakeWordServiceState.lastError.value)
        assertFalse(WakeWordServiceState.isPausedForCommand.value)
    }

    @Test
    fun wakePhraseActivationPolicy_interceptsOnlyBareWakePhrases() {
        assertTrue(WakePhraseActivationPolicy.shouldInterceptAsWakePhrase("Hey Bubbly", hasActiveLockState = false))
        assertTrue(WakePhraseActivationPolicy.shouldInterceptAsWakePhrase("Hey, Bubbly.", hasActiveLockState = false))
        assertTrue(WakePhraseActivationPolicy.shouldInterceptAsWakePhrase("HI BUBBLY!", hasActiveLockState = false))
        assertTrue(WakePhraseActivationPolicy.shouldInterceptAsWakePhrase("Bubbly?", hasActiveLockState = false))
        assertTrue(WakePhraseActivationPolicy.shouldInterceptAsWakePhrase("hey Babli", hasActiveLockState = false))
        assertTrue(WakePhraseActivationPolicy.shouldInterceptAsWakePhrase("Hi Bably!", hasActiveLockState = false))
        assertTrue(WakePhraseActivationPolicy.shouldInterceptAsWakePhrase("hey bubbley", hasActiveLockState = false))

        assertFalse(WakePhraseActivationPolicy.shouldInterceptAsWakePhrase("Hey Bubbly, call Leela", hasActiveLockState = false))
        assertFalse(WakePhraseActivationPolicy.shouldInterceptAsWakePhrase("call Babli", hasActiveLockState = false))
        assertFalse(WakePhraseActivationPolicy.shouldInterceptAsWakePhrase("Babli", hasActiveLockState = false))
        assertFalse(WakePhraseActivationPolicy.shouldInterceptAsWakePhrase("What is a bubbly drink?", hasActiveLockState = false))
        assertFalse(WakePhraseActivationPolicy.shouldInterceptAsWakePhrase("Hey Bubbly", hasActiveLockState = true))
        assertFalse(WakePhraseActivationPolicy.shouldInterceptAsWakePhrase("Hey Bubbly", hasActiveLockState = false, hasAttachments = true))
        assertFalse(WakePhraseActivationPolicy.shouldInterceptAsWakePhrase("   ", hasActiveLockState = false))
    }

    @Test
    fun wakePhraseActivationPolicy_localWakeWordIndependentOfAiProviderAndGuardsMicLifecycle() {
        // Requires ONLY toggle + installed verified model + mic permission (no AI provider/API key parameter exists)
        assertTrue(WakePhraseActivationPolicy.canRunLocalWakeWord(isWakeWordEnabled = true, isModelInstalled = true, hasMicPermission = true))
        assertFalse(WakePhraseActivationPolicy.canRunLocalWakeWord(isWakeWordEnabled = false, isModelInstalled = true, hasMicPermission = true))
        assertFalse(WakePhraseActivationPolicy.canRunLocalWakeWord(isWakeWordEnabled = true, isModelInstalled = false, hasMicPermission = true))
        assertFalse(WakePhraseActivationPolicy.canRunLocalWakeWord(isWakeWordEnabled = true, isModelInstalled = true, hasMicPermission = false))

        // Resumes only once all active capture/restart states finish
        assertTrue(
            WakePhraseActivationPolicy.shouldResumeWakeWordAfterCommand(
                canRunWakeWord = true,
                isHandsFreeActive = false,
                isListening = false,
                isVoiceProcessing = false,
                isSpeaking = false,
                isSecurityVoiceCapturing = false,
                isWakePhraseRestartPending = false,
                isRecognizerActive = false,
                currentWakeWordState = WakeWordState.PAUSED_FOR_COMMAND
            )
        )
        assertTrue(
            WakePhraseActivationPolicy.shouldResumeWakeWordAfterCommand(
                canRunWakeWord = true,
                isHandsFreeActive = false,
                isListening = false,
                isVoiceProcessing = false,
                isSpeaking = false,
                isSecurityVoiceCapturing = false,
                isWakePhraseRestartPending = false,
                isRecognizerActive = false,
                currentWakeWordState = WakeWordState.TRIGGERED
            )
        )
        // Must NOT contend while restarting for wake phrase, listening, speaking, or security-voice-capturing
        assertFalse(
            WakePhraseActivationPolicy.shouldResumeWakeWordAfterCommand(
                canRunWakeWord = true, isHandsFreeActive = false, isListening = false,
                isVoiceProcessing = false, isSpeaking = false, isSecurityVoiceCapturing = false,
                isWakePhraseRestartPending = true, isRecognizerActive = false,
                currentWakeWordState = WakeWordState.PAUSED_FOR_COMMAND
            )
        )
        assertFalse(
            WakePhraseActivationPolicy.shouldResumeWakeWordAfterCommand(
                canRunWakeWord = true, isHandsFreeActive = false, isListening = false,
                isVoiceProcessing = false, isSpeaking = false, isSecurityVoiceCapturing = true,
                isWakePhraseRestartPending = false, isRecognizerActive = false,
                currentWakeWordState = WakeWordState.PAUSED_FOR_COMMAND
            )
        )
        assertFalse(
            WakePhraseActivationPolicy.shouldResumeWakeWordAfterCommand(
                canRunWakeWord = true, isHandsFreeActive = false, isListening = false,
                isVoiceProcessing = false, isSpeaking = false, isSecurityVoiceCapturing = false,
                isWakePhraseRestartPending = false, isRecognizerActive = true,
                currentWakeWordState = WakeWordState.PAUSED_FOR_COMMAND
            )
        )
        assertFalse(
            WakePhraseActivationPolicy.shouldResumeWakeWordAfterCommand(
                canRunWakeWord = true, isHandsFreeActive = true, isListening = false,
                isVoiceProcessing = false, isSpeaking = false, isSecurityVoiceCapturing = false,
                isWakePhraseRestartPending = false, isRecognizerActive = false,
                currentWakeWordState = WakeWordState.PAUSED_FOR_COMMAND
            )
        )
        assertFalse(
            WakePhraseActivationPolicy.shouldResumeWakeWordAfterCommand(
                canRunWakeWord = true, isHandsFreeActive = false, isListening = false,
                isVoiceProcessing = false, isSpeaking = false, isSecurityVoiceCapturing = false,
                isWakePhraseRestartPending = false, isRecognizerActive = false,
                currentWakeWordState = WakeWordState.MUTED
            )
        )
    }

    private fun recordingCallback(events: MutableList<String>) = object : VoiceStateMachine.StateCallback {
        override fun onTransitionToListening() {
            events.add("listening")
        }

        override fun onTransitionToProcessing(speechSamples: FloatArray) {
            events.add("processing:${speechSamples.size}")
        }

        override fun onTransitionToBotSpeaking() {
            events.add("speaking")
        }

        override fun onTransitionToIdle() {
            events.add("idle")
        }

        override fun stopTtsPlayback() {
            events.add("stopTts")
        }

        override fun onMicReady(ready: Boolean) {
            events.add("micReady:$ready")
        }
    }
}
