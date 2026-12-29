# BUBBLY – Honest Implementation & Security Audit (Post-Phase 9B)

**Audit Updated:** 2026-12-29 (Phase 10 Non-Device Closeout — Real-Device Remaining Tracks Deferred Until Phone Returns)  
**Project Path:** `c:\Users\bsaik\Desktop\Projects\Bubble\ai-assistant-android-main` (`com.app.assistant`)  
**Scope:** Complete source-code inspection & verification against original BUBBLY master requirements and Phase 9B checklist.  
**Phase 10 Status:** **NOT STARTED** (stopped awaiting explicit user approval).

> [!IMPORTANT]
> **Critical Reality Check:**  
> Passing Gradle builds (`assembleDebug`, `assembleRelease` with R8) and 75/75 JVM unit tests do **NOT** mean BUBBLY is production-complete.  
> **Zero features have been executed on a physical Android device or emulator in this environment.** Every Android OS, audio, Keystore, biometric, foreground-service, SMS, notification-listener, Room upgrade migration, and R8 runtime behavior remains **Implemented — Not Tested on a Real Android Device** until executed on actual hardware.

---

## Build & Verification Snapshot (Phase 9B Verified)

| Check | Status | Verified Evidence |
| --- | --- | --- |
| Debug APK (`:app:assembleDebug`) | **PASS** | `D:\gradle-builds\Assistant\app\outputs\apk\debug\app-debug.apk` (**295.61 MB**, `309,968,975` B, `2026-12-28 12:19:15`; newest `src/main` file modified `12:08:57`) |
| Release APK (`:app:assembleRelease`) | **PASS (unsigned)** | `D:\gradle-builds\Assistant\app\outputs\apk\release\app-release-unsigned.apk` (**273.07 MB**, `286,333,390` B, `2026-12-29 10:05:18`; **23.27 MB smaller** than debug; single `classes.dex` = `7,192.5 KB`; 708 zip entries; all **36 `.so` native libs** preserved across 4 ABIs) |
| R8 Minification & Resource Shrinking | **PASS** | `isMinifyEnabled = true`, `isShrinkResources = true`; `:app:minifyReleaseWithR8`, `:app:convertShrunkResourcesToBinaryRelease`, `:app:optimizeReleaseResources`, and `:app:lintVitalRelease` all passed; mapping at `D:\gradle-builds\Assistant\app\outputs\mapping\release\mapping.txt` (**67.77 MB**, `2026-12-29 10:04:49`) |
| `:app:stripReleaseDebugSymbols` | **PASS (with warning)** | Did **not** fail in Gradle 8.13 / AGP 8.12.3. Logged warning *"Unable to strip the following libraries, packaging them as they are: ..."* and copied all 36 `.so` files (9 libs × 4 ABIs) into `stripped_native_libs/release` because **no Android NDK is installed** in `D:\Android\Sdk` (no `llvm-strip` binary; `ANDROID_NDK_HOME` unset) |
| JVM Unit Tests (`:app:testDebugUnitTest`) | **89 / 89 PASS** | Verified directly from 11 JUnit XML files (`AiOrchestratorAndIntentTest` 9, `LocalMemoryRepositoryTest` 4, `EncryptionUtilRegressionTest` 5, `DeviceIntegrationsTest` 5, `CustomModelFetchingTest` 5, `ActionAuthorizationAndBiometricTest` 14, `Phase9BSecurityRemediationTest` 10, `SecurityHardeningPhase9Test` 4, `SpeakerVerificationAndAuthTest` 13, `PermanentWakePhraseArchitectureTest` 6 [18 scenarios], `VoicePipelineAndWakeWordTest` 14; 0 failures/errors/skipped) |
| Debug APK (Post-Phase 10 Permanent Wake Fix) | **PASS** | `D:\gradle-builds\Assistant\app\outputs\apk\debug\app-debug.apk` (**296.34 MB**, `310,735,438` B, `2026-12-28 23:23:33`) |
| Release Signing | **NOT CONFIGURED** | Output is `app-release-unsigned.apk`; requires external `KEYSTORE_FILE_PATH`, `KEYSTORE_PASSWORD`, `KEYSTORE_KEY_ALIAS`, `KEYSTORE_KEY_PASSWORD` env vars |
| Instrumented / Device Tests (`androidTest`) | **NOT RUN** | No real Android device or emulator attached; Room `MigrationTestHelper` & Compose/Keystore/Biometric/R8 runtime smoke tests require hardware/emulator |

### JUnit XML Suite Verification (`D:\gradle-builds\Assistant\app\test-results\testDebugUnitTest\`)

| Test Suite XML | Tests | Passed | Failed | Errors | Skipped |
| --- | ---: | ---: | ---: | ---: | ---: |
| `AiOrchestratorAndIntentTest` | 8 | 8 | 0 | 0 | 0 |
| `LocalMemoryRepositoryTest` | 4 | 4 | 0 | 0 | 0 |
| `DeviceIntegrationsTest` | 5 | 5 | 0 | 0 | 0 |
| `CustomModelFetchingTest` | 5 | 5 | 0 | 0 | 0 |
| `ActionAuthorizationAndBiometricTest` | 14 | 14 | 0 | 0 | 0 |
| `Phase9BSecurityRemediationTest` | 10 | 10 | 0 | 0 | 0 |
| `SecurityHardeningPhase9Test` | 4 | 4 | 0 | 0 | 0 |
| `SpeakerVerificationAndAuthTest` | 13 | 13 | 0 | 0 | 0 |
| `VoicePipelineAndWakeWordTest` | 12 | 12 | 0 | 0 | 0 |
| **TOTAL** | **75** | **75** | **0** | **0** | **0** |

---

## Status Classification Legend

1. **Fully Implemented & Verified** — Implemented end-to-end AND verified in its target runtime (no Android device feature qualifies until tested on hardware).
2. **Implemented — Not Tested on a Real Android Device** — Real production code wired end-to-end and pure logic JVM-tested where applicable, awaiting hardware/OS verification.
3. **Partially Implemented** — Core architecture/code exists, but an external dependency, runtime binding, upstream artifact, or secondary edge case remains unresolved.
4. **Not Implemented** — Missing from the codebase.

---

## Phase 9B Remediation Checklist Summary

| Priority | Item | Post-9B Status | Evidence |
| --- | --- | --- | --- |
| P1-1 | Neural anti-spoof / PAD integration | **Partially Implemented (honest fail-closed)** | `AasistPadModelManager.kt` (MIT `aasist.onnx`, `1,615,195` B, verified SHA-256 `130e5362...b5e1`), `AntiSpoofPadEngine.kt` (`RuntimeAasistPadEngine`, `ChallengePhraseGenerator`). Fails closed (`VOICE_AUTH_NOT_CONFIGURED`) when `requireNeuralPad = true` because `sherpa-onnx-1.13.2.aar` bundles `libonnxruntime.so` without Java `ai.onnxruntime.*` APIs. |
| P1-2 | Persistent encrypted replay protection | **Implemented — Not Tested on Real Device** | `PersistentReplayStore.kt` (`EncryptedReplayHistoryStore`, AES-256-GCM alias `com.app.assistant.replay_cache_key`, magic `0x42555231`, 24h TTL, max 32 entries). JVM-tested across simulated app restart. |
| P1-3 | Persistent encrypted security audit log | **Implemented — Not Tested on Real Device** | Room v6 `security_audit_logs` (`SecurityAuditEntity`, `MemoryDao`, `SecurityAuditLog` in `SecurityRuntime.kt`), AES-256-GCM encrypted detail, max 100 entries, redacted. |
| P1-4 | Biometric + `DEVICE_CREDENTIAL` + `BIOMETRIC_STRONG` | **Implemented — Not Tested on Real Device** | `BiometricAuthManager.kt` adds `CREDENTIAL_ONLY_AVAILABLE`, `requireStrongBiometricOnly`, `allowDeviceCredentialFallback` (API 30+ `DEVICE_CREDENTIAL` omitting negative button text). Exposed in `SecuritySettingsScreen.kt` and `VoiceEnrollmentScreen.kt`. |
| P1-5 | Fix policy-weakening guard without biometric | **Implemented — Not Tested on Real Device** | `SecuritySettingsScreen.kt` & `VoiceEnrollmentScreen.kt` fail closed when `isVoiceProfileEnrolled && !hasDeviceAuth`; explicit warning dialog when neither voice nor device lock exists. Fixed `SecurityPolicyGuard.kt` `allowDeviceCredentialFallback` direction (`false → true` is weakening). |
| P1-6 | Every sensitive action authorized before execution | **Implemented — Not Tested on Real Device** | Verified all callers in `MainViewModelActions.kt`: `CALL`, `SEND_SMS`, `NAVIGATE`, `SET_ALARM`, `SET_REMINDER`, `OPEN_APP`, `READ_NOTIFICATIONS`, `SAVE_MEMORY` all enter `executeWithAuthorization(...)`. |
| P1-7 | Action-bound single-use auth grants (no cross-command reuse) | **Implemented — Not Tested on Real Device** | `ActionAuthorizationPolicy.kt` replaced reusable 60s lease with single-use `ActionAuthGrant` bound to `(requestId, actionType, SHA-256(targetLabel|secondaryPayload))`, 30s TTL. Zero stale `invalidateSession`/`recordOwnerVerification` callers remain. |
| P2-1 | Wire `AiOrchestrator.planIntent()` into `MainViewModel.processQuestion()` | **Implemented — Not Tested on Real Device** | `MainViewModelFactory.kt` injects `aiOrchestrator`; `MainViewModel.kt` calls `planIntent()` (8s timeout, network check, sanitized `recentTurns`) on `GENERAL_CHAT` fallback before MediaPipe classifier. |
| P2-2 | Allowlist validation on structured intents | **Implemented — JVM Tested** | `StructuredIntentValidator` + `dispatchStructuredIntent` strictly allowlists `SupportedActionType` and routes through `executeWithAuthorization`. |
| P2-3 | Safe memory prompt injection (opt-in) | **Implemented — Not Tested on Real Device** | `ProcessChatCommandUseCase.kt` calls `PromptInjectionGuard.formatSafeMemoryBlock()` gated by `sharePreferencesWithAi` (default `false`), `PREFERENCE` category only. |
| P2-4 | Prompt injection defense | **Implemented — JVM Tested** | `PromptInjectionGuard.kt` neutralizes instruction overrides, role spoofing, delimiter tags, and poisoned memory rows; sanitizes user turns. |
| P2-5 | Untrusted AI output cannot execute directly | **Implemented — JVM Tested** | No code/shell/eval execution path; every validated intent still passes through independent Phase 5/9B auth & confirmation gates. |
| P3-1 | Encrypt conversation titles & metadata | **Implemented — Not Tested on Real Device** | `groups.title` (`title_iv`), `memory_facts.memory_key` (`key_iv`), and `saved_reminders.display_time` (`display_time_iv`) encrypted via AES-256-GCM with legacy empty-IV plaintext fallback. |
| P3-2 | Safe Room migration preserving rows | **Implemented — Not Tested on Real Device** | `AppDatabase.kt` upgraded to `version = 6` with non-destructive `MIGRATION_4_5` & `MIGRATION_5_6` (`DEFAULT ''` columns + `security_audit_logs`). |
| P3-3 | Migration & device-transfer verification | **Partially Implemented** | DDL non-destructiveness verified via JVM proxy test in `Phase9BSecurityRemediationTest`, and legacy empty-IV read fallback tested in `LocalMemoryRepositoryTest`. True Android SQLite `MigrationTestHelper` androidTest requires device/emulator or Robolectric. |
| P3-4 | Restrict global cleartext traffic | **Implemented — Not Tested on Real Device** | `app/src/main/res/xml/network_security_config.xml` sets `<base-config cleartextTrafficPermitted="false" />` (loopback only); debug-only LAN override moved to `app/src/debug/res/xml/network_security_config.xml`. |
| P3-5 | Release minification & resource shrinking | **PASS (Build Verified)** | `app/build.gradle.kts` enables `isMinifyEnabled = true`, `isShrinkResources = true`; `app/proguard-rules.pro` added; `assembleRelease` succeeded (`273.07 MB`, 1 dex). R8 runtime launch untested on real device. |
| P3-6 | Move UI testing dep out of main `implementation` | **Implemented (Build Verified)** | Moved `libs.androidx.ui.test.android` to `androidTestImplementation`. |
| P3-7 | Exclude `app_prefs.xml` from backups | **Implemented (Manifest/XML Verified)** | Both `backup_rules.xml` and `data_extraction_rules.xml` (`<cloud-backup>` & `<device-transfer>`) exclude `app_prefs.xml`, `secure_prefs.xml`, `bubbly_security_prefs.xml`, `speaker_profiles/`, `speaker_models/`, `pad_models/`, `attachments/`, and `conversation.db` (+ `-wal`/`-shm`). |
| P3-8 | Sensitive-app & OTP notification blocklist | **Implemented — JVM Tested** | `BubblyNotificationListenerService.kt` (`NotificationSummaryStore.isSensitiveAppOrContent()`) blocks banking/UPI/authenticator/password-manager packages and OTP/2FA/CVV/MPIN text. |
| P3-9 | One-tap secure wipe of all local data | **Implemented — Not Tested on Real Device** | `LocalDataWiper.kt` wipes security runtime, grants, voice profile, replay cache, audit logs, Room tables, attachments, optional downloaded models, `clearAllSecurePreferences()`, `app_prefs`, and preference XML files. Guarded by biometric/credential dialog in `SecuritySettingsScreen.kt`. |
| P4-1 | Modern audio routing (replace `MODE_IN_CALL` & forced SCO) | **Implemented — Not Tested on Real Device** | New `AudioRoutingHelper.kt` uses `MODE_IN_COMMUNICATION`, restores prior mode, uses API 31+ `setCommunicationDevice()` / `clearCommunicationDevice()`, and checks BT headset connection before legacy `startBluetoothSco()` on API 24–30. |
| P4-2 | SHA-256 verification for downloaded STT/VAD/TTS models | **Partially Implemented** | `SpeechModelManager.kt` pins exact sizes & verified HuggingFace LFS SHA-256 digests for all 5 Parakeet + Silero VAD files and verifies during download & before load. `TtsModelManager.kt` pins exact archive byte length (`128,774,318` B) and supports optional `pinnedSha256` — **upstream `k2-fsa/sherpa-onnx` release publishes no separate SHA-256 manifest** (no hash was invented). |
| P4-3 | Replace `ProcessBuilder("tar", "-xjf")` | **Implemented — JVM Tested** | New pure-Java `SafeTarBz2Extractor.kt` using `org.apache.commons:commons-compress:1.26.2` with Zip-Slip path-traversal, symlink/hardlink/device rejection, and file-count/size bomb limits. |
| P4-4 | Validate downloaded model files before loading | **Implemented — Not Tested on Real Device** | `SpeechRecognizerManager.kt` calls `validateInstalledModel()` before creating `Vad`/`OfflineRecognizer`; `TtsEngineSelector.kt` delegates to `TtsModelManager.validateInstalledModel()`. |

---

## Executive Summary Matrix (13 Master Requirement Areas)

| # | Requirement Area | Honest Status (Post-Phase 9B) | Key Remaining Caveat |
| --- | --- | --- | --- |
| 1 | Wake-word detection (`"Hey Bubbly"`) | **Partially Implemented (awaiting KWS model download & live re-test)** | New `WakePhraseDetector` (bounded phonetic `bVblI` + context guard), `AssistantConversationStateMachine`, `AssistantCommandRouter`, `SpeechRecognizerManager` session dedup + `AudioFocusRequest` all built & JVM-tested (`89/89`). Continuous `SherpaKeywordSpotterEngine` KWS model (~6.0 MB) is still not downloaded on the realme Narzo 30, and live device re-test of the newest APK is pending USB reconnect. |
| 2 | Owner voice enrollment (5–8 samples) | **Implemented — Not Tested on Real Device** | Real mic SNR/consistency thresholds uncalibrated; text-independent |
| 3 | Real speaker embedding extraction & verification | **Implemented — Not Tested on Real Device** | CAM++ latency/FAR/FRR unmeasured on ARM64 hardware |
| 4 | Anti-spoofing and replay protection | **Partially Implemented** *(persistent replay done; neural PAD runtime blocked)* | `RuntimeAasistPadEngine` fails closed while `ai.onnxruntime.OrtEnvironment` is absent alongside `sherpa-onnx-1.13.2.aar` |
| 5 | Biometric fallback (`BiometricPrompt`) | **Implemented — Not Tested on Real Device** | Supports strong-only & `DEVICE_CREDENTIAL` (API 30+); no `CryptoObject` binding; untested on hardware |
| 6 | Security authorization before sensitive actions | **Implemented — Not Tested on Real Device** | Single-use action-bound grants + encrypted persistent audit log; still uses post-STT challenge utterance rather than wake-word audio |
| 7 | AI provider integration & structured intent execution | **Implemented — Not Tested on Real Device** | `planIntent()` & fenced opt-in memory wired; untested against live LLM keys & custom JSON edge cases |
| 8 | Phone calls, SMS, alarms, reminders, navigation, app launching | **Implemented — Not Tested on Real Device** | Hardcoded Maps package (`geo:` fallback missing), Play Store `SEND_SMS` policy constraint, deprecated `Geocoder.getFromLocation()` |
| 9 | Background microphone service | **Implemented — Not Tested on Real Device** | Compliant `foregroundServiceType="microphone"`; Doze/OEM battery killers & BAL untested |
| 10 | Text-to-speech and speech recognition | **Implemented — Not Tested on Real Device** *(Supertonic-3 lacks upstream SHA-256)* | Modern routing & safe pure-Java extraction done; real BT/speakerphone routing & R8 runtime untested |
| 11 | Encrypted local memory | **Implemented — Android 12 Keystore2 IV Bug Fixed** | Phase 10 caught `Caller-provided IV not permitted` in `EncryptionUtil.kt`; fixed to use Keystore-generated `cipher.iv` (verified on realme Narzo 30: `groups`/`messages`/`security_audit_logs` = 6/6 unique 12-byte IVs, `invalid=0`). `memory_facts`/`saved_reminders`/`attachments` still need live write test. |
| 12 | Conversation history | **Implemented — Not Tested on Real Device** | `groups.title` now encrypted; title-only search (cannot search decrypted message bodies) |
| 13 | Privacy & Android permission compliance | **Implemented — Not Tested on Real Device** *(debug LAN override & dev `BuildConfig` hook remain)* | Strict HTTPS base-config, full backup exclusions, OTP/bank blocklist, one-tap wipe, R8 enabled |

---

## All Remaining Security Gaps & Unresolved Risks (Post-Phase 9B)

| Severity | Remaining Gap | Location / Reason |
| --- | --- | --- |
| **High** | **No live neural PAD / deepfake inference runtime.** `RuntimeAasistPadEngine` fails closed (`VOICE_AUTH_NOT_CONFIGURED`) because `app/libs/sherpa-onnx-1.13.2.aar` bundles `libonnxruntime.so` without Java `ai.onnxruntime.*` APIs. Adding `com.microsoft.onnxruntime:onnxruntime-android` directly risks duplicate `libonnxruntime.so` / `OrtGetApiBase` native crashes. | `security/AntiSpoofPadEngine.kt`, `app/libs/sherpa-onnx-1.13.2.aar` |
| **High** | **Zero real-device verification** (including **R8-shrunk release APK launch**, Keystore persistence, BiometricPrompt/device-credential prompts, Sherpa-ONNX JNI keep rules, Commons Compress runtime extraction, and Room v4→v5→v6 SQLite migration). | Environment has no Android device/emulator |
| **Medium** | **No upstream SHA-256 manifest for Supertonic-3 TTS.** Archive length is pinned (`128,774,318` B) and extraction is safe, plus optional `pinnedSha256` exists, but upstream `k2-fsa/sherpa-onnx` release does not publish a checksum file. | `tts/TtsModelManager.kt` |
| **Medium** | **No Room `MigrationTestHelper` instrumentation tests** or ViewModel integration tests executing `MainViewModelActions` end-to-end against real Android SQLite/Keystore/Contacts. | `app/src/androidTest/` |
| **Medium** | **Android 10–15 Background Activity Launch (BAL)** may block `WakeWordForegroundService` calling `startActivity()` when locked/backgrounded (no `FULL_SCREEN_INTENT` / lock-screen wake notification fallback yet). | `voice/WakeWordForegroundService.kt` |
| **Medium** | **No `CryptoObject` binding on `BiometricPrompt`** (confirms presence to app logic rather than unlocking a Keystore-gated cryptographic key). | `security/BiometricAuthManager.kt` |
| **Medium** | **Post-STT second-utterance auth flow:** Sensitive actions verify via a follow-up prompt/biometric rather than reusing the initial wake-word/command audio buffer (still fails closed, but requires an extra speaking step). | `viewmodel/MainViewModelSecurity.kt` |
| **Medium** | **Release build is unsigned** and **no Android NDK is installed** in `D:\Android\Sdk`, so AGP logs the non-fatal warning *"Unable to strip the following libraries, packaging them as they are"* and ships unstripped `.so` debug symbols (~22–28 MB larger APK if libraries contain symbols). | `D:\Android\Sdk`, `app/build.gradle.kts` |
| **Low** | **`BuildConfig` supports injecting API keys from `local.properties`** (acceptable only for private dev builds, unsafe for distributable APKs). | `app/build.gradle.kts` |
| **Low** | **Notification blocklist is heuristic** (package substring + OTP/2FA regex); obscure regional banking apps without matching keywords could still enter the volatile buffer (never persisted or sent to LLMs). | `integrations/BubblyNotificationListenerService.kt` |
| **Low** | **Legacy raw `Log.*` calls** remain outside hardened security packages (`speech/`, `tts/`, `MainActivity.kt`, `MainViewModel.kt`); none observed logging secrets/transcripts, but `RedactingLogger` is preferred. | Multiple legacy files |
| **Low** | **Minor UX/platform gaps:** hardcoded Google Maps package in navigation (no generic `geo:` fallback), deprecated `Geocoder.getFromLocation()`, title-only history search, no `AlarmManager`/`WorkManager` local reminder alerts, and `MainActivity` speakerphone forcing on outgoing calls. | `AndroidDeviceProviders.kt`, `WeatherRepository.kt`, `ConversationHistoryScreen.kt` |
| **Low** | **`ChallengePhraseGenerator` is implemented & tested** but not yet wired into an interactive read-aloud challenge UI flow during voice auth. | `security/AntiSpoofPadEngine.kt` |
| **Low** | **Per-attachment LLM upload consent** not prompted before decrypting/sending image or document attachments to a remote LLM provider. | `usecase/ProcessChatCommandUseCase.kt` |
| **Low** | **Debug build variant allows cleartext traffic** (`app/src/debug/res/xml/network_security_config.xml`) for LAN Ollama convenience (still filtered by `LocalOnlyCleartextInterceptor`). Release/main enforces strict HTTPS default. | `app/src/debug/res/xml/network_security_config.xml` |

---

## External Setup Requirements

1. **Release Signing Credentials (required for signed release APK/AAB):** Set `KEYSTORE_FILE_PATH`, `KEYSTORE_PASSWORD`, `KEYSTORE_KEY_ALIAS`, `KEYSTORE_KEY_PASSWORD` environment variables.
2. **Optional Android NDK (only if stripping `.so` debug symbols):** Install NDK side-by-side in `D:\Android\Sdk\ndk\<version>` (note `D:` has ample free space; `C:` has ~3 GB free).
3. **Optional API Keys (entered in-app into `EncryptedSharedPreferences`, never hardcoded):** Groq / OpenAI / Gemini / Anthropic / OpenRouter / DeepSeek (or local Ollama with no key), optional YouTube Data API v3 key, optional Groq Whisper / Edge TTS / Google TTS keys.
4. **In-App On-Device Model Downloads:** `"Hey Bubbly"` KWS (~6.04 MB, SHA-256 verified), CAM++ Speaker (~28.2 MB, SHA-256 verified), optional Parakeet + Silero VAD (~663 MB, SHA-256 verified), optional Supertonic-3 TTS (~122.8 MB archive, size-verified), optional AASIST PAD (`1.54 MB`, SHA-256 verified — inactive until compatible ORT runtime linked).
5. **Neural PAD Runtime Decision (before enabling `requireNeuralPad`):** Either upgrade `sherpa-onnx` to a build exposing ORT Java bindings / static-linked custom JNI runner, or bundle an ABI-matched native C++ runner invoking the existing `libonnxruntime.so` inside `sherpa-onnx-1.13.2.aar`.
6. **Physical Android Device Testing:** Required for all 11 real-device tracks (clean install, v4→v6 Room migration, R8 release smoke test, wake word + BAL, Bluetooth/speakerphone routing, multi-speaker FAR/FRR + replay tests, biometric/credential fallback, calls/SMS/alarms/navigation/apps, notifications, offline mode, and one-tap wipe).

---

## Next Step (Awaiting Explicit User Approval)

**Phase 10 Non-Device Scope:** Complete (debug APK, unsigned R8 release APK, 89/89 unit tests, Android 12 Keystore2 IV fix verified live, permanent wake-phrase architecture built & unit-tested).  
**Deferred Until Phone Returns (no device currently connected):** In-place `-r` install of the newest APK (`2026-12-28 23:23:33`), 5 live wake-phrase acceptance tests, KWS 6.0 MB download/foreground mic service, biometric/device-credential UI, calls/SMS/alarms/reminders/navigation/notifications, `memory_facts`/`saved_reminders`/`attachments` live writes, one-tap wipe, and R8 release runtime launch.  
**Phase 11 Status:** **NOT STARTED.**
