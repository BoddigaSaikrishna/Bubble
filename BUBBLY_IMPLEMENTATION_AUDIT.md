# BUBBLY – Honest Implementation & Security Audit (Post-Phase 11.7)

**Audit Updated:** 2026-12-29 (Phase 11.7 Final Release Verification & Documentation)  
**Project Path:** `c:\Users\bsaik\Desktop\Projects\Bubble\ai-assistant-android-main` (`com.app.assistant`, `versionCode=2`, `versionName=2.1`)  
**GitHub Repository:** `https://github.com/BoddigaSaikrishna/Bubble.git` (`master`)  
**Phase 11 Status:** **COMPLETE (Phases 11.1–11.7 done; Phase 12 NOT started).**

> [!IMPORTANT]
> **Critical Reality Check:**  
> Passing Gradle builds (`assembleDebug`, `assembleRelease` with R8) and **112 / 112** JVM unit tests do **NOT** replace end-to-end physical hardware testing.  
> Prior realme Narzo 30 (Android 12, SDK 31, `arm64-v8a`) testing verified install, onboarding, CAM++ speaker verification (`0.838`), low-quality & unauthorized speaker rejection, and the Android 12 Keystore2 AES-GCM IV fix (`6/6` encrypted rows). **All Phase 11.2–11.6 changes, the permanent wake-phrase APK, KWS continuous spotting, and the R8-shrunk release APK have NOT yet been executed on a physical device.**  
> **Neural anti-spoofing (AASIST PAD) remains UNAVAILABLE and fails closed.**

---

## Build & Verification Snapshot (Phase 11.7 Verified)

| Check | Status | Verified Evidence |
| --- | --- | --- |
| JVM Unit Tests (`:app:testDebugUnitTest`) | **112 / 112 PASS** | Verified directly from 15 JUnit XML files on `D:\gradle-builds\Assistant\app\test-results\testDebugUnitTest\` (`0` failed, `0` errors, `0` skipped) |
| Debug APK (`:app:assembleDebug`, Phase 11.6) | **PASS** | `D:\gradle-builds\Assistant\app\outputs\apk\debug\app-debug.apk` (`310,758,430` B, **296.36 MB**, `2026-12-29 12:43:08`) |
| Release APK (`:app:assembleRelease`, Phase 11.7) | **PASS (unsigned)** | `D:\gradle-builds\Assistant\app\outputs\apk\release\app-release-unsigned.apk` (`286,366,566` B, **273.10 MB**, **23.26 MB smaller** than debug; **708** zip entries; single `classes.dex` = `7,251.5 KB` raw / `3,106.5 KB` compressed; all **36 `.so`** libs preserved across 4 ABIs) |
| R8 Minification & Resource Shrinking | **PASS** | `isMinifyEnabled = true`, `isShrinkResources = true`, `:app:minifyReleaseWithR8`, `:app:lintVitalAnalyzeRelease`, and `:app:assembleRelease` succeeded (`GRADLE_EXIT_CODE=0`); `mapping.txt` = `71,733,177` B (**68.41 MB**) |
| `:app:stripReleaseDebugSymbols` | **PASS (with warning)** | No Android NDK installed in `D:\Android\Sdk`; AGP packages all 36 `.so` libs intact without stripping symbols (non-fatal) |
| Release Signing | **UNSIGNED** | `META-INF` contains no `.RSA`/`.DSA`/`.EC`/`.SF`/`MANIFEST.MF`; `apksigner verify` returns `ERROR: Missing META-INF/MANIFEST.MF`. See [docs/RELEASE_SIGNING.md](docs/RELEASE_SIGNING.md) |
| Room Schema Export | **PASS** | `exportSchema = true`; authentic compiler-exported [6.json](app/schemas/com.app.assistant.db.AppDatabase/6.json) (`12,475` B) checked by `RoomMigrationAndSchemaTest` |
| Unsafe Logging Sweep | **PASS (`0` remaining)** | `0` raw `Log.*`, `println`, `System.err.println`, or `printStackTrace()` calls outside `common/AppResult.kt` (`RedactingLogger`) |
| Instrumented Tests (`androidTest`) | **NOT RUN** | No Android device or emulator currently connected; Room `MigrationTestHelper` & R8 runtime launch remain pending |

### JUnit XML Suite Verification (`D:\gradle-builds\Assistant\app\test-results\testDebugUnitTest\`)

| Test Suite XML | Tests | Passed | Failed | Errors | Skipped |
| --- | ---: | ---: | ---: | ---: | ---: |
| `AiOrchestratorAndIntentTest` | 9 | 9 | 0 | 0 | 0 |
| `Phase11AiOrchestrationTest` | 7 | 7 | 0 | 0 | 0 |
| `Phase11CrashAndUxTest` | 3 | 3 | 0 | 0 | 0 |
| `LocalMemoryRepositoryTest` | 4 | 4 | 0 | 0 | 0 |
| `EncryptionUtilRegressionTest` | 5 | 5 | 0 | 0 | 0 |
| `RoomMigrationAndSchemaTest` | 2 | 2 | 0 | 0 | 0 |
| `DeviceIntegrationsTest` | 10 | 10 | 0 | 0 | 0 |
| `CustomModelFetchingTest` | 5 | 5 | 0 | 0 | 0 |
| `ActionAuthorizationAndBiometricTest` | 14 | 14 | 0 | 0 | 0 |
| `Phase11SecurityHardeningTest` | 3 | 3 | 0 | 0 | 0 |
| `Phase9BSecurityRemediationTest` | 10 | 10 | 0 | 0 | 0 |
| `SecurityHardeningPhase9Test` | 4 | 4 | 0 | 0 | 0 |
| `SpeakerVerificationAndAuthTest` | 13 | 13 | 0 | 0 | 0 |
| `PermanentWakePhraseArchitectureTest` | 6 | 6 | 0 | 0 | 0 |
| `VoicePipelineAndWakeWordTest` | 17 | 17 | 0 | 0 | 0 |
| **TOTAL** | **112** | **112** | **0** | **0** | **0** |

---

## Status Classification Legend

1. **Verified on Hardware** — Executed on the physical realme Narzo 30 (Android 12, `arm64-v8a`).
2. **Implemented — JVM Tested (Needs Device Test)** — Production code wired end-to-end and JVM unit-tested; awaits real-device OS/UI/hardware validation.
3. **Partially Implemented** — Core architecture/code exists, with an external runtime dependency, upstream checksum, or secondary edge case unresolved.
4. **Deferred / Out of Scope** — Documented without fake implementation.

---

## Executive Summary Matrix (Master Requirement Areas)

| # | Requirement Area | Honest Status (Post-Phase 11.7) | Key Evidence / Remaining Caveat |
| --- | --- | --- | --- |
| 1 | Wake-word detection (`"Hey Bubbly"`) | **Partially Implemented (awaiting KWS download & phone test)** | Permanent `WakePhraseDetector` + `AssistantConversationStateMachine` + `AssistantCommandRouter`, Apache-2.0 GigaSpeech KWS mirror + official GitHub archive fallback (`SafeTarBz2Extractor` + SHA-256), default excludes bare `"BUBBLY"`, BAL tap-to-open alert notification fallback, Screen Share mutual exclusion. Model not yet downloaded on Narzo 30. |
| 2 | Owner voice enrollment (5–8 samples) | **Verified on Hardware** *(basic flow)* | Enrolled profile created on Narzo 30 (`owner_voice_profile.enc`, `2,151` B, preserved byte-for-byte across `-r` updates). Real mic noise calibration still pending. |
| 3 | Real speaker embedding & verification | **Verified on Hardware** *(basic flow)* | CAM++ `arm64-v8a` returned `VERIFIED_OWNER score=0.838`, `LOW_QUALITY` rejection, and 2× `REJECTED_SPEAKER` audits. FAR/FRR tuning across environments pending. |
| 4 | Anti-spoofing & replay protection | **Partially Implemented** *(neural PAD blocked/fail-closed)* | Persistent encrypted replay cache (`replay_cache.enc`, `2,174` B) & `ChallengePhraseGenerator` wired honestly as anti-static-replay read-aloud prompt (not ASR-matched, not proof of identity). `RuntimeAasistPadEngine` fails closed (`ai.onnxruntime.OrtEnvironment` absent alongside `sherpa-onnx-1.13.2.aar`). |
| 5 | Biometric & `DEVICE_CREDENTIAL` fallback | **Implemented — JVM Tested (Needs Device Test)** | Supports `BIOMETRIC_STRONG` & API 30+ `DEVICE_CREDENTIAL`; no `CryptoObject` binding; untested on Class 3 Fingerprint + Class 2 Face hardware. |
| 6 | Action-bound authorization & audit log | **Partially Verified on Hardware** *(audit write PASS)* | Single-use `ActionAuthGrant` bound to `(requestId, actionType, targetDigest)` with 30s TTL; encrypted `security_audit_logs` verified live (`3/3` unique 12-byte IVs, `0` Keystore errors). |
| 7 | AI orchestration & provider failover | **Implemented — JVM Tested (Needs Device Test)** | Strict Ollama/Custom URL validation, failover strictly across user-configured providers (local→cloud blocked by default), `15s/20s/30s/45s` timeouts, cancellable OkHttp calls, non-splicing stream failover, default-deny per-attachment consent dialog, prompt-injection guards. Live multi-key & Ollama testing pending. |
| 8 | Phone calls, SMS, alarms, reminders, calendar, navigation, media, settings | **Implemented — JVM Tested (Needs Device Test)** | Added `ADD_CALENDAR_EVENT` (auth + confirmation draft intent), `OPEN_SETTING` (strict word-boundary allowlist), `MEDIA_CONTROL`, `tel:` URI encoding, generic `geo:` Maps fallback, API 33+ `Geocoder.GeocodeListener`, `PlaySongUseCase` blank/HTTP `400` fallback. All device intents await Narzo 30 check. |
| 9 | Background microphone service | **Implemented — JVM Tested (Needs Device Test)** | `foregroundServiceType="microphone"`, Mute/Stop controls, BAL wake alert fallback, Screen Share mutual exclusion. Android 12 Doze/BAL/OEM battery killer behavior pending. |
| 10 | Text-to-speech & speech recognition | **Implemented — JVM Tested (Needs Device Test)** | `tts/` has `0` raw `Log.*` (4 utterance text leaks eliminated); `AudioRoutingHelper` uses API 31+ `setCommunicationDevice()`; safe pure-Java extraction; Supertonic-3 upstream lacks a published SHA-256 manifest (size pinned `128,774,318` B). |
| 11 | Encrypted local memory & settings singleton | **Partially Verified on Hardware** | Android 12 Keystore2 IV fix verified live on `groups`/`messages`/`security_audit_logs` (`6/6` unique 12-byte IVs); `SettingsRepository.getInstance()` collapses `7×` synchronous `EncryptedSharedPreferences.create()` calls to `1×`. `memory_facts`/`saved_reminders`/`attachments` live writes pending. |
| 12 | Conversation history & body search | **Partially Verified on Hardware** | `groups.title` encrypted & verified live; Phase 11.6 added debounced in-memory decrypted message-body search (zero plaintext index persisted). Reload/UI search check pending. |
| 13 | Privacy, crash safety, Room & release packaging | **Implemented — Release Build Verified (unsigned)** | Strict HTTPS base-config, full backup exclusions, OTP/bank notification blocklist, one-tap wipe, `0` unsafe logs outside `RedactingLogger`, `BubblyCrashHandler` (redacted, delegates to previous handler), Room `6.json` exported (`12,475` B, non-destructive migrations), R8 + resource shrinking passing. |

---

## Remaining Security Gaps & Unresolved Risks

| Severity | Risk / Gap | Location / Reason |
| --- | --- | --- |
| **High** | **No live neural PAD runtime** | `RuntimeAasistPadEngine` fails closed (`VOICE_AUTH_NOT_CONFIGURED`) because `app/libs/sherpa-onnx-1.13.2.aar` bundles `libonnxruntime.so` without Java `ai.onnxruntime.*` APIs. |
| **High** | **Phase 11.2–11.6 & R8 release APK not yet tested on hardware** | Latest debug APK (`296.36 MB`) and unsigned R8 release APK (`273.10 MB`) await realme Narzo 30 reconnect (verify R8 keep rules, Sherpa JNI, Commons Compress, BAL alert, attachment consent, calendar/media/settings intents, cold-start speedup). |
| **Medium** | **Release APK is unsigned & universal (273.10 MB)** | Requires external PKCS12 keystore env vars ([docs/RELEASE_SIGNING.md](docs/RELEASE_SIGNING.md)); 4 ABIs inflate universal APK vs ~90 MB `arm64-v8a` AAB/split delivery. |
| **Medium** | **Transitive ML Kit / `datatransport` telemetry** | `mlkit-translate:17.0.3` and `barcode-scanning:17.3.0` include `com.google.android.datatransport:{transport-api:3.0.0, transport-backend-cct:3.1.0, transport-runtime:3.1.0}` (`FIREBASE_ML_SDK` / `COREML_ON_DEVICE_SOLUTIONS`). No official Google opt-out API; disclose in Play Data Safety. |
| **Medium** | **No historical Room `4.json`/`5.json` & no `MigrationTestHelper` androidTests** | Authentic `6.json` exported starting Phase 11.4; true SQLite `MigrationTestHelper` requires device/emulator. |
| **Medium** | **No upstream SHA-256 manifest for Supertonic-3 TTS** | Archive byte length pinned (`128,774,318` B) and safely extracted, but `k2-fsa/sherpa-onnx` publishes no separate checksum file. |
| **Medium** | **No `CryptoObject` on `BiometricPrompt`** & **post-STT second-utterance auth UX** | `BiometricPrompt` confirms device auth presence without unlocking a Keystore-gated crypto key; voice verification captures a fresh follow-up clip rather than reusing wake audio. |
| **Low** | **Challenge phrase not ASR-verified** | `ChallengePhraseGenerator` varies read-aloud prompts against static replay; speaker identity still relies strictly on CAM++ or `BiometricPrompt`. |
| **Low** | **Legacy unused files retained** | 4 unused `ui/screen/` files (`SettingsScreen.kt`, `ChatScreen.kt`, `ChatLayout.kt`, `ChatScreenComponents.kt`) and `scratch/SettingsViewModel.kt` were kept untouched pending explicit removal approval. |
| **Low** | **Calendar draft time hint / local reminder scheduling / `BuildConfig` dev keys** | Calendar drafts show time hints in text (not parsed into `EXTRA_EVENT_BEGIN_TIME`); reminders rely on Clock + encrypted Room; `BuildConfig` reads dev keys only if placed in `local.properties` (none present in repo). |

---

## See Also

- [BUBBLY_PHASE10_DEVICE_TEST_REPORT.md](BUBBLY_PHASE10_DEVICE_TEST_REPORT.md) — Verified realme Narzo 30 hardware tests & pending device checklist.
- [BUBBLY_PHASE11_IMPLEMENTATION_REPORT.md](BUBBLY_PHASE11_IMPLEMENTATION_REPORT.md) — Complete Phase 11.1–11.7 report, commit history, and measured APK-size breakdown.
- [docs/RELEASE_SIGNING.md](docs/RELEASE_SIGNING.md) — Safe production keystore generation & env-var signing procedure.
