# BUBBLY – Phase 11 Implementation & Release Readiness Report

**Completed:** 2026-12-29  
**Project:** `c:\Users\bsaik\Desktop\Projects\Bubble\ai-assistant-android-main` (`com.app.assistant`, `versionCode=2`, `versionName=2.1`)  
**GitHub Repository:** `https://github.com/BoddigaSaikrishna/Bubble.git` (branch `master`)  
**Phase 12 Status:** **NOT STARTED** (stopped after Phase 11.7 awaiting approval).

> [!IMPORTANT]
> **Honesty & Verification Boundary:**
> - All Phase 11.2–11.7 changes are **built, R8-verified, and JVM-tested (112 / 112 PASS)** — **NOT** yet executed on the disconnected realme Narzo 30.
> - **Neural AASIST PAD remains UNAVAILABLE and fails closed** (`ai.onnxruntime.OrtEnvironment` absent alongside `sherpa-onnx-1.13.2.aar`).
> - **Release APK is UNSIGNED** — no temporary or production keystore was generated or committed. See [docs/RELEASE_SIGNING.md](docs/RELEASE_SIGNING.md).

---

## 1. Phase 11.1–11.7 Summary & Git Commits

| Phase | Scope | Commit | Key Deliverables |
| --- | --- | --- | --- |
| **11.1** | Production readiness audit (read-only) | *(pre-commit audit)* | Mapped all `144` `src/main` Kotlin files & `11` test files; uncovered `7×` `SettingsRepository` instantiations, `150` raw `Log.*` + `16` stdout/stacktrace sites, `4` dead `ui/screen/` files (`3,937` L), `exportSchema=false`, hardcoded `OLLAMA -> true`, missing multi-provider failover, and missing attachment upload consent. |
| **11.2** | Voice experience hardening | `7af35cb` *(bundled through 11.4)* | Apache-2.0 KWS mirror + official `k2-fsa/sherpa-onnx` `.tar.bz2` archive fallback (`SafeTarBz2Extractor` + SHA-256 verification); default excludes bare `"BUBBLY"` keyword (`isBareWakeKeywordEnabled` opt-in); Android 10–15 BAL high-priority tap-to-open wake alert notification (`ID 5003`); `ScreenCaptureService` hands-free mutual exclusion & `ServiceCompat.stopForeground`; eliminated all raw `Log.*` in `tts/` (**4 utterance text leaks fixed**). |
| **11.3** | Intelligent AI orchestration | `7af35cb` *(bundled through 11.4)* | `AiProviderPolicy.kt` (`ProviderConfigEvaluator`, `AiProviderFailoverPlanner`, `ExternalAttachmentConsentPolicy`); fixed `OLLAMA` config check (dedicated `ollama_server_url`, default `""`, routed via `customClient`); safe failover across configured providers only (blocks unconfigured primary redirect & default-OFF local→cloud spill; never splices partial streams; never fails over on `401`/`403`/`400`/cancel); `15s/20s/30s/45s` OkHttp timeouts + cancellable calls; default-deny per-attachment `AttachmentUploadConsentDialog` + `ProcessChatCommandUseCase` defense-in-depth gate. |
| **11.4** | Security & privacy hardening | `7af35cb` | Thread-safe `SettingsRepository.getInstance(context)` (`9` external sites migrated, `0` stray direct calls); swept **126** raw `Log.*`/`println`/`System.err`/`printStackTrace` sites across **25** files (`0` remaining outside `RedactingLogger`, plus `x-api-key` & email redaction); Room `exportSchema = true` + authentic [6.json](app/schemas/com.app.assistant.db.AppDatabase/6.json) (`12,475` B) + `RoomMigrationAndSchemaTest`; ML Kit `datatransport` telemetry audit; honest `ChallengePhraseGenerator` UI wiring (`nextDistinctPhrase` + disclaimer that phrase is not ASR-matched). |
| **11.5** | Android device integrations | `0e7edba` | `DeviceIntegrationHelper.kt`: `ADD_CALENDAR_EVENT` (auth + confirmation draft intent), `OPEN_SETTING` (word-boundary allowlist), `MEDIA_CONTROL` (`dispatchMediaKeyEvent`), `encodeTelUri` (`#`/`*` encoded), generic `geo:` Maps fallback, `WeatherRepository` `response.use {}` + API 33+ `Geocoder.GeocodeListener`, `PlaySongUseCase` blank/HTTP `400` search fallback + `response.use {}`. |
| **11.6** | Performance, crash safety & UX | `45b6d81` | Global redacted `BubblyCrashHandler` (delegates to prior handler, never swallows crashes); scoped `@Suppress("DEPRECATION")` on pre-API-27/31 fallbacks; `isGenerating` + **Stop Generating** pill wired to `cancelActiveGeneration()`; debounced (`250 ms`) in-memory encrypted message-body search in `ConversationHistoryScreen`; interactive accessibility labels added in `AiProviderConfigScreen`. *(Legacy `ui/screen/` files and `scratch/SettingsViewModel.kt` intentionally preserved untouched.)* |
| **11.7** | Final release verification & docs | *(this commit)* | Full `:app:testDebugUnitTest :app:assembleRelease` R8 verification, APK/manifest/signing audit, [docs/RELEASE_SIGNING.md](docs/RELEASE_SIGNING.md), synced audit & Phase 10 reports, this report, measured APK-size analysis, Git hygiene audit & final push. |

*(Baseline prior to Phase 11: `2a2c81a` — Phase 2 checkpoint.)*

---

## 2. Verified Build & JUnit XML Evidence

- **Command:** `.\gradlew.bat -I "D:\.gradle\build-dir.init.gradle.kts" :app:testDebugUnitTest :app:assembleRelease --no-daemon --console=plain`
- **Gradle Exit Code:** **`0`** (`BUILD SUCCESSFUL in 33m 56s` — `:app:minifyReleaseWithR8`, `:app:lintVitalAnalyzeRelease`, `:app:assembleRelease` PASS; `:app:testDebugUnitTest` UP-TO-DATE from Phase 11.6 exact source tree).
- **Debug APK (Phase 11.6):** `D:\gradle-builds\Assistant\app\outputs\apk\debug\app-debug.apk` — **`310,758,430` B** (**296.36 MB**, `2026-12-29 12:43:08`)
- **Release APK (Phase 11.7, R8 + shrunk resources, unsigned):** `D:\gradle-builds\Assistant\app\outputs\apk\release\app-release-unsigned.apk` — **`286,366,566` B** (**273.10 MB**, **23.26 MB smaller** than debug, **708** zip entries)
- **DEX:** Single `classes.dex` — `3,106.5 KB` compressed / `7,251.5 KB` uncompressed
- **R8 Mapping:** `D:\gradle-builds\Assistant\app\outputs\mapping\release\mapping.txt` — **`71,733,177` B** (**68.41 MB**)
- **Signing Status:** **UNSIGNED** — `META-INF` contains no `.RSA`/`.DSA`/`.EC`/`.SF`/`MANIFEST.MF`; `apksigner verify` returns `DOES NOT VERIFY — ERROR: Missing META-INF/MANIFEST.MF`.

### Exact JUnit XML Counts (`D:\gradle-builds\Assistant\app\test-results\testDebugUnitTest\`, 15 suites)

| Test Suite | Tests | Passed | Failed | Errors | Skipped |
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

## 3. Release Merged Manifest & Permissions Audit

From `D:\gradle-builds\Assistant\app\intermediates\merged_manifest\release\processReleaseMainManifest\AndroidManifest.xml`:
- **Security flags:** `android:networkSecurityConfig="@xml/network_security_config"` (strict HTTPS default; loopback only in release — debug LAN override excluded); `android:allowBackup="true"` paired with full `backup_rules.xml` & `data_extraction_rules.xml` excluding `app_prefs.xml`, `secure_prefs.xml`, `bubbly_security_prefs.xml`, `speaker_profiles/`, `speaker_models/`, `pad_models/`, `attachments/`, and `conversation.db` (+ `-wal`/`-shm`).
- **Foreground services:** `ScreenCaptureService` (`mediaProjection|microphone`), `WakeWordForegroundService` (`microphone`).
- **Exported components:** `AssistActivity` (`MAIN`/`LAUNCHER`/`ASSIST`/`VOICE_COMMAND`) and `androidx.profileinstaller.ProfileInstallReceiver` (protected by `android.permission.DUMP`).
- **Permissions (19 total):** `INTERNET`, `ACCESS_NETWORK_STATE`, `RECORD_AUDIO`, `VIBRATE`, `MODIFY_AUDIO_SETTINGS`, `READ_CONTACTS`, `CALL_PHONE`, `SEND_SMS`, `ACCESS_COARSE_LOCATION`, `ACCESS_FINE_LOCATION`, `USE_BIOMETRIC`, `USE_FINGERPRINT` *(transitive)*, `com.android.alarm.permission.SET_ALARM`, `CAMERA`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`, `FOREGROUND_SERVICE_MICROPHONE`, `POST_NOTIFICATIONS`, `com.app.assistant.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` *(auto-generated)*.
- **Play Store note:** `SEND_SMS` and `CALL_PHONE` require Play Console declarations if distributed via Google Play; BUBBLY already falls back gracefully to `ACTION_SENDTO` SMS composer when `SEND_SMS` is denied.

---

## 4. Separate APK-Size Analysis & Recommendations (No Removals Performed)

Measured directly from `app-release-unsigned.apk` (`286,366,566` B = **273.10 MB**, `708` entries):

### Category Breakdown

| Category | Compressed | Uncompressed | Share of APK |
| --- | ---: | ---: | ---: |
| `native_libs (.so)` (36 files across 4 ABIs) | **243.03 MB** | 243.03 MB | **89.0%** |
| `assets` | **25.72 MB** | 25.72 MB | **9.4%** |
| `dex` (`classes.dex`) | 3.03 MB | 7.08 MB | 1.1% |
| `resources.arsc` | 0.56 MB | 0.56 MB | 0.2% |
| `res` | 0.20 MB | 0.34 MB | 0.1% |
| `other` + `META-INF` | 0.20 MB | 0.43 MB | 0.1% |

### Native Libraries by ABI

| ABI | `.so` Count | Size (uncompressed/stored) | Notes |
| --- | ---: | ---: | --- |
| `arm64-v8a` | 9 | **60.22 MB** | Modern phones (incl. realme Narzo 30) |
| `armeabi-v7a` | 9 | 42.12 MB | Older 32-bit ARM phones |
| `x86` | 9 | **70.81 MB** | Emulator-only |
| `x86_64` | 9 | **69.88 MB** | Emulator-only / Chromebooks |

### Native Libraries Summed Across All 4 ABIs

| Library | ABIs | Total Size | Source |
| --- | ---: | ---: | --- |
| `libonnxruntime.so` | 4 | **101.62 MB** | `sherpa-onnx-1.13.2.aar` |
| `libtranslate_jni.so` | 4 | **59.70 MB** | `com.google.mlkit:translate:17.0.3` |
| `libmediapipe_tasks_text_jni.so` | 4 | 27.27 MB | `com.google.mediapipe:tasks-text:0.10.29` |
| `libbarhopper_v3.so` | 4 | 19.29 MB | `com.google.mlkit:barcode-scanning:17.3.0` |
| `libsherpa-onnx-jni.so` | 4 | 17.31 MB | `sherpa-onnx-1.13.2.aar` |
| `libsherpa-onnx-c-api.so` | 4 | 16.28 MB | `sherpa-onnx-1.13.2.aar` |
| `libsherpa-onnx-cxx-api.so` | 4 | 1.41 MB | `sherpa-onnx-1.13.2.aar` |
| `libimage_processing_util_jni.so` | 4 | 0.13 MB | CameraX |
| `libandroidx.graphics.path.so` | 4 | 0.04 MB | AndroidX Graphics |

### Largest Assets

- `assets/model.tflite` — **24.87 MB** (MediaPipe local intent classifier; stored uncompressed for `mmap`)
- `assets/mlkit_barcode_models/*` — **0.83 MB** combined (QR API-key scanner)

### Prioritized Size-Reduction Recommendations (Zero Risky Removals Executed)

1. **Highest Impact / Zero Feature Loss — Ship AAB (`bundleRelease`) or ABI-Split APKs (~67% smaller install!):**  
   Dropping `x86` (`70.81 MB`) + `x86_64` (`69.88 MB`) + `armeabi-v7a` (`42.12 MB`) from the downloaded payload brings an **`arm64-v8a` device download from `273.10 MB` down to ~`90 MB`** (`60.22 MB` libs + `25.72 MB` assets + `3.03 MB` dex + `~0.9 MB` res/meta) with zero code or dependency removal.
2. **Low Risk — Install Android NDK Side-by-Side on `D:\Android\Sdk\ndk\`:**  
   Allows AGP `:app:stripReleaseDebugSymbols` to strip any embedded debug symbols inside the 36 `.so` files (note: exact savings require measuring after NDK installation).
3. **Optional / Feature Trade-off — Evaluate Play Feature Delivery or replacing `mlkit-translate` (`59.70 MB` / ~15 MB per ABI) and `mlkit-barcode-scanning` (`19.29 MB` / ~5 MB per ABI):**  
   Also removes transitive `datatransport` telemetry if replaced with pure-offline/manual alternatives — **only with explicit approval**, since translation and QR key import would change.
4. **Optional / Feature Trade-off — Evaluate `model.tflite` (`24.87 MB`) quantization or dynamic download:**  
   Since `LocalIntentRulesEngine` now handles deterministic commands offline, evaluate whether the bundled BERT/TFLite model is still needed for fallback classification after real-device benchmarking.

---

## 5. Remaining Limitations & Handoff

1. **Physical device testing pending:** Reconnect realme Narzo 30 to validate Phase 11.2–11.7 debug APK and signed/test-signed R8 release APK (see [BUBBLY_PHASE10_DEVICE_TEST_REPORT.md](BUBBLY_PHASE10_DEVICE_TEST_REPORT.md)).
2. **Neural PAD blocked:** `RuntimeAasistPadEngine` fails closed (`VOICE_AUTH_NOT_CONFIGURED`) until an ORT-compatible runtime/JNI wrapper is integrated without colliding with `sherpa-onnx-1.13.2.aar`.
3. **Unsigned release:** Follow [docs/RELEASE_SIGNING.md](docs/RELEASE_SIGNING.md) with an offline PKCS12 keystore when ready to sign for distribution.
4. **ML Kit `datatransport` telemetry:** Disclose diagnostic/usage metrics in Google Play Data Safety if publishing (`mlkit-translate` / `barcode-scanning`).
5. **Supertonic-3 TTS checksum:** Archive byte length pinned (`128,774,318` B); upstream publishes no SHA-256 manifest.
6. **Legacy files preserved untouched:** `ui/screen/{SettingsScreen,ChatScreen,ChatLayout,ChatScreenComponents}.kt` and `scratch/SettingsViewModel.kt` were kept per Phase 11.7 instructions.
7. **Other deferred UX items:** Secondary failover uses each provider's `defaultModel`; `CryptoObject` not attached to `BiometricPrompt`; Room `4.json`/`5.json` historical schemas absent; `MigrationTestHelper` androidTests require device/emulator; calendar time hints are not parsed into epoch timestamps.
