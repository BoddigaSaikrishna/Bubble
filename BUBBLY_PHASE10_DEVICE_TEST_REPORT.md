# BUBBLY – Phase 10 Real Android Device Test Report

**Report Updated:** 2026-12-29 10:06 IST (Phase 10 Closeout — Phone Temporarily Unavailable)  
**Latest Debug APK:** `D:\gradle-builds\Assistant\app\outputs\apk\debug\app-debug.apk` (`com.app.assistant`, `versionCode=2`, `versionName=2.1`, **296.34 MB**, `310,735,438` B, `2026-12-28 23:23:33`)  
**Latest Release APK (R8, unsigned):** `D:\gradle-builds\Assistant\app\outputs\apk\release\app-release-unsigned.apk` (**273.07 MB**, `286,333,390` B, `2026-12-29 10:05:18`, 1 `classes.dex` = `7,192.5 KB`, 36 `.so` libs, `mapping.txt` = `67.77 MB`)  
**Unit Tests:** **89 / 89 PASS** (11 JUnit XML suites, 0 failed/errors/skipped)  
**Phase 10 Status:** **CODE, BUILD & VERIFIED-DEVICE CHECKS COMPLETE; REMAINING INTERACTIVE TESTS DEFERRED (no mobile currently connected).**  
**Phase 11 Status:** **NOT STARTED**  

> [!IMPORTANT]
> **Security & Honesty Notice:**
> - **Neural anti-spoofing (AASIST PAD):** Runtime (`ai.onnxruntime.OrtEnvironment`) is **UNAVAILABLE** alongside `sherpa-onnx-1.13.2.aar`. Enabling `requireNeuralPad` **fails closed** — it is NOT claimed working.
> - **No authentication bypasses** are permitted.
> - **No real calls, SMS, or full data wipes** are executed without explicit user confirmation.
> - Every test below reflects **verified evidence only** — untouched interactive tests remain honestly marked `PENDING`.

---

## 1. Device Under Test (Verified via ADB)

| Property | Verified Value |
| --- | --- |
| **Manufacturer / Market Name** | `realme` — **realme narzo 30** (`RMX2156` / `RMX2156L1`) |
| **Android Version / API** | **Android 12 (SDK 31)**, security patch `2024-04-05` |
| **Build Fingerprint** | `realme/RMX2156/RMX2156L1:12/SP1A.210812.016/Q.174ebd4_fa4d:user/release-keys` |
| **Primary / Supported ABIs** | `arm64-v8a` (`arm64-v8a,armeabi-v7a,armeabi`) |
| **Display** | `1080×2400`, `480 dpi` |
| **RAM** | `5,770,816 kB` (~5.5 GB total; ~1.64 GB available pre-install) |
| **Battery** | `92%` (USB charging) |
| **Biometric Hardware** | Fingerprint (`ID 0`, Class 3 `BIOMETRIC_STRONG`, `oemStrength=15`) + Face (`ID 4`, Class 2 `BIOMETRIC_WEAK`, `oemStrength=255`) |
| **Storage (`/data`) Pre-Install** | `108G` total, `98G` used, **`7.6G` available** (after user freed space from `565M`) |
| **Storage (`/data`) Post-Install** | `108G` total, `98G` used, **`7.3G` available** |
| **Android Profiles** | `Owner` (`id=0`), `system_clone` (`id=10`), `New user` (`id=11`) |

---

## 2. Automated Verification Completed So Far

| # | Test Case | Status | Evidence |
| --- | --- | --- | --- |
| A1 | ADB connection & authorization | **PASS** | `RMX2156` authorized (`adb -d` USB transport) |
| A2 | APK package / ABI / signature verification | **PASS** | `com.app.assistant` v2 (`2.1`), `minSdk=24`, `targetSdk=35`, 4 ABIs, valid Android Debug cert |
| A3 | Safe non-destructive install (`--user 0 -r`) | **PASS** | `Performing Streamed Install` → `Success`; clean install into `/data/user/0/com.app.assistant` (no unrelated apps or profiles modified) |
| A4 | First cold launch (`AssistActivity → MainActivity`) | **PASS** | `LaunchState: COLD`, `Status: ok`, `TotalTime: 4782 ms`, PID `6570`, `mResumedActivity: com.app.assistant/.MainActivity` |
| A5 | Onboarding screen rendering (`1080×2400`) | **PASS** | Visual inspection of `phase10_first_launch.png`: dark navy backdrop, glowing blue/violet orb, `"Meet BUBBLY"` card, `"Skip"` & `"Next"` controls render cleanly with zero clipping |
| A6 | Crash / fatal log audit (launch window) | **PASS** | **0** fatal exceptions, `AndroidRuntime` crashes, `SIGSEGV`, `UnsatisfiedLinkError`, or `VerifyError` inside PID `6570` (`com.app.assistant`). *(Warnings from PIDs `6188`/`6460`/`6817` were unrelated processes.)* |
| A7 | NetworkSecurityConfig active check | **PASS (debug variant)** | Logcat confirms `NetworkSecurityConfig: Using Network Security Config from resource network_security_config debugBuild: true` |

### Notable Real-Device Observations (Non-Fatal)
1. **Cold-start frame drop (debug build):** `Quality : Skipped: true 28 cost 471.8748` during initial Compose/ML Kit/Keystore startup (`4.78 s` total cold launch). Re-measure on release R8 APK later.
2. **ML Kit / Firebase telemetry SDK logging:** Logcat inside PID `6570` shows `TransportRuntime.SQLiteEventStore: Storing event ... name=FIREBASE_ML_SDK` / `COREML_ON_DEVICE_SOLUTIONS` (bundled transitively by `mlkit-translate` / `mlkit-barcode-scanning`). Not a crash, and contains no BUBBLY transcripts/keys, but worth noting in privacy review (Phase 10 finding).
3. **OEM graphics driver noise:** `ofbOpen`, `sysOpen`, `ion ioctl`, `fbcNotifyFrameComplete`, and `BLASTBufferQueue` messages from realme/MediaTek driver (harmless).

---

## 3. Real-Device Test Matrix (Interactive — Awaiting Execution)

### Track 1: Voice Enrollment & Speaker Verification (CAM++)
| ID | Test Case | Status | Evidence / Notes |
| --- | --- | --- | --- |
| V1 | Open Voice Enrollment & grant `RECORD_AUDIO` | **PASS** | `dumpsys package`: `android.permission.RECORD_AUDIO: granted=true` (`USER_SET`) |
| V2 | Download CAM++ speaker model (`29,596,979` B) & SHA-256 verify | **PASS** | `files/speaker_models/3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx` (`29,596,979` B) + `.installed` (`70` B) verified on device |
| V3 | Enroll 5–8 voice samples & save encrypted centroid profile | **PASS** | `files/speaker_profiles/owner_voice_profile.enc` (`2,151` B) & `replay_cache.enc` (`2,174` B) created via `AndroidKeystoreCipher` (Keystore-generated IV) |
| V4 | Verify genuine owner voice (quiet & moderate noise) | **PASS** | Logcat: `VOICE_AUTH [VERIFIED_OWNER] score=0.838 threshold=0.65` (**83.8%** match on real `arm64-v8a` CAM++). Also confirmed low-quality gate: `VOICE_AUTH [LOW_QUALITY] Audio is too quiet. Speak closer to the microphone.` |
| V5 | Reject unauthorized second speaker | **PASS (via persisted audit)** | Read-only `security_audit_logs` shows 2 encrypted `VOICE_AUTH` → `REJECTED_SPEAKER` entries (`id=2, 3`) persisted on real `realme narzo 30` hardware! |
| V6 | Replay protection (same recording / app restart) | `PENDING` | `replay_cache.enc` persisted (`2,174` B); still needs live replay test after force-stop & restart |
| V7 | Lockout cooldown after repeated failed attempts | `PENDING` | Confirm cooldown countdown blocks retries & clears grants |
| V8 | `requireNeuralPad` fail-closed check | `PENDING` | Confirm UI discloses unavailable runtime and denies voice auth when enabled |

### Track 2: Biometric & Device Credential Authentication
| ID | Test Case | Status | Evidence / Notes |
| --- | --- | --- | --- |
| B1 | Fingerprint (`BIOMETRIC_STRONG` Class 3) prompt success/fail/cancel | `PENDING` | Test `ID 0` sensor on realme narzo 30 |
| B2 | `requireStrongBiometricOnly = true` excludes Face (`ID 4`, Class 2) | `PENDING` | Hardware has both Class 3 Fingerprint and Class 2 Face |
| B3 | `allowDeviceCredentialFallback = true` (API 31 PIN/pattern/password) | `PENDING` | Verify Android 12 credential prompt works without crash |
| B4 | Policy-weakening guard in Security Settings | `PENDING` | Lowering threshold/toggling off auth must prompt device auth |
| B5 | Voice-profile overwrite / wipe guard | `PENDING` | Must require device auth before overwriting/deleting profile |

### Track 3: Wake-Word Detection (`"Hey Bubbly"`) & Background Mic Service
| ID | Test Case | Status | Evidence / Notes |
| --- | --- | --- | --- |
| W1 | Download KWS Zipformer model (~6.04 MB) & SHA-256 verify | `PENDING` | Not yet downloaded on device (`files/sherpa-onnx-kws/` absent) |
| W2 | Enable `"Hey Bubbly"` foreground microphone service | `PENDING` | Requires W1 |
| W3 | Wake-word detection (app foreground) | `PENDING RECONNECT` | Permanent `WakePhraseDetector` + `AssistantConversationStateMachine` + `AssistantCommandRouter` built & JVM-tested (**89/89 PASS**); prior build already showed `Restarting command listening after wake phrase` for bare `"hey Babli"` (`23:14:33.185`). Latest APK (`23:23:33`) awaits USB reconnect for in-place `-r` install and all 5 live tests! |
| W4 | Wake-word detection (app backgrounded / screen locked) | `PENDING` | Specifically check **Android 12 BAL** blocking `startActivity()` |
| W5 | Pause/resume around active voice capture & voice enrollment | `PENDING` | Confirm no `AudioRecord` contention |
| W6 | Audio routing (`AudioRoutingHelper`, API 31 `setCommunicationDevice`) | `PENDING` | Test speakerphone, wired headset, and Bluetooth headset (if available) |

### Track 4: Calls, SMS, Alarms, Reminders, Navigation & App Launching
*(High-risk actions require explicit user confirmation — never execute real calls/SMS unconfirmed!)*
| ID | Test Case | Status | Evidence / Notes |
| --- | --- | --- | --- |
| D1 | `CALL` gated BEFORE contact lookup when unverified; confirm dialog shows name/number | `PENDING` | Tap **Cancel** unless user explicitly approves a real test call |
| D2 | `SEND_SMS` gated BEFORE contact lookup; draft composer fallback or confirm dialog | `PENDING` | Tap **Cancel** unless user explicitly approves a real test SMS |
| D3 | `SET_ALARM` (6 AM) creates alarm in realme Clock app | `PENDING` | Verify `EXTRA_SKIP_UI` OEM compatibility |
| D4 | `SET_REMINDER` (8 PM) creates alarm/reminder & encrypted Room copy | `PENDING` | Verify silent ringtone behavior & Memory Vault appearance |
| D5 | `OPEN_APP` (e.g., YouTube) with auth gate | `PENDING` | Verify app launch and missing-app error message |
| D6 | `NAVIGATE` (Maps) & `GET_WEATHER` | `PENDING` | Verify location prompt / city lookup / Open-Meteo response |
| D7 | `READ_NOTIFICATIONS` (optional Notification Access) | `PENDING` | Confirm banking/OTP test text is blocked and non-sensitive notification reads locally |

### Track 5: AI Conversations, Encrypted Local Memory & History
| ID | Test Case | Status | Evidence / Notes |
| --- | --- | --- | --- |
| M1 | Offline / unconfigured AI provider graceful fallback | `PENDING` | Confirm local commands still work and chat shows honest message |
| M2 | Configured AI provider streaming + `planIntent()` *(user enters key in-app)* | `PENDING` | Test ambiguous phrasing routing through `StructuredIntentValidator` |
| M3 | Opt-in `sharePreferencesWithAi` toggle (default OFF) | `PENDING` | Confirm fenced `PREFERENCE` only (never `CONTACT`/`NOTE`) |
| M4 | Save/edit/search/delete encrypted memory & reminder CRUD | `PENDING` | Confirm encrypted persistence across app restart |
| M5 | Conversation history title encryption & thread reload | **PASS (write verified; reload pending)** | Read-only `conversation.db` shows `groups` (1 row, `decoded_iv_bytes=[12]`, `decoded_ct_bytes=[48]`) and `messages` (2 rows, 2 unique 12-byte IVs, `decoded_ct_bytes=[25, 190]`), `invalid=0`. Confirm clean UI decrypt on next reopen. |
| M6 | Encrypted security audit log persistence | **PASS** | `security_audit_logs` has **3** rows persisted via Keystore2-generated unique 12-byte IVs (`decoded_ct_bytes=[67, 53, 53]`, `invalid=0`): `LOW_QUALITY`, `REJECTED_SPEAKER`, `REJECTED_SPEAKER`. **0** `Caller-provided IV not permitted` / `Failed to persist encrypted` errors in `phase10_live_write_logcat.txt` (`12,362` lines). |

### Track 6: Encryption, Backup Exclusion & Complete Data Wiping
| ID | Test Case | Status | Evidence / Notes |
| --- | --- | --- | --- |
| S1 | Inspect backup flags / non-plaintext preferences (read-only) | `PENDING` | Verify `allowBackup` exclusions (`app_prefs.xml`, `secure_prefs.xml`, `conversation.db`, `speaker_profiles/`) |
| S2 | **Wipe ALL Local BUBBLY Data** *(requires explicit approval!)* | `PENDING` | Confirm chats, memories, reminders, voice profile, replay cache, audit logs, and keys are wiped cleanly (optionally test keeping vs deleting ML models) |

---

## 5. Permanent Wake-Phrase Architecture Update (Build Verified; Device Re-Test Pending USB Reconnect)
- **Prior runtime audit (`phase10_audit_repro.txt` / `phase10_audit_screen.png`, PID `22582`):**
  - Bare `"hey Babli"` WAS intercepted and triggered `23:14:33.185 I MainActivity: Restarting command listening after wake phrase.` (`AudioManager: setMode mode=3`).
  - Subsequent `code=7` (`ERROR_NO_MATCH`) stopped the mic with zero bounded retry (`23:14:40.447`).
  - Ambient/echo concatenation (`"no provided hey Babli"`) reached `GENERAL_CHAT` because one-shot STT concatenates leading room audio (continuous on-device `SherpaKeywordSpotterEngine` KWS model is still absent on phone).
- **Permanent solution implemented (Phase 2 & 3):**
  - `WakePhraseDetector.kt` (bounded phonetic `bVblI` skeleton + greeting context boundary; zero contact/sentence hijacking).
  - `AssistantConversationStateMachine.kt` (single authoritative state owner, session ID dedup, bounded 1-retry recovery, lifecycle/audio-focus/permission cancellation).
  - `AssistantCommandRouter.kt` (shared pure-Kotlin router guaranteeing bare wake phrases never enter `chatList` or hit the LLM, combined wake+command strips only wake prefix, local intents need zero AI provider).
  - `SpeechRecognizerManager.kt` (per-session callback deduplication + `AudioFocusRequest` + single instance cleanup).
  - `PermanentWakePhraseArchitectureTest.kt` (18 scenarios across 6 JUnit methods; **89 / 89 total unit tests PASS** across 11 XML suites).
- **Build & Install Status (FINAL):**
  - `.\gradlew.bat -I "D:\.gradle\build-dir.init.gradle.kts" testDebugUnitTest assembleDebug --no-daemon --console=plain` → **`BUILD SUCCESSFUL in 5m 25s`** (**89 / 89** unit tests PASS across 11 XML suites).
  - `.\gradlew.bat -I "D:\.gradle\build-dir.init.gradle.kts" :app:assembleRelease --no-daemon --console=plain` → **`BUILD SUCCESSFUL in 16m 8s`** (R8 minification, resource shrinking, `lintVitalRelease` PASS; unsigned).
  - Debug APK: `D:\gradle-builds\Assistant\app\outputs\apk\debug\app-debug.apk` (**296.34 MB**, `310,735,438` B, `2026-12-28 23:23:33`).
  - Release APK (unsigned): `D:\gradle-builds\Assistant\app\outputs\apk\release\app-release-unsigned.apk` (**273.07 MB**, `286,333,390` B, `2026-12-29 10:05:18`, 1 `classes.dex` = `7,192.5 KB`, 36 `.so` libs, `mapping.txt` = `67.77 MB`).
  - **When your realme Narzo 30 is back (runnable handoff checklist):**
    1. Run `D:\Android\Sdk\platform-tools\adb.exe -d install --user 0 -r D:\gradle-builds\Assistant\app\outputs\apk\debug\app-debug.apk` (preserves enrolled voice profile & encrypted Room DB).
    2. Test bare `"Hey Bubbly"`, wake + local command (`"Hey Bubbly, set an alarm for 6 AM"`), wake with no AI provider configured, `"Call Babli"` contact-safety check (cancel before dialing), and mic recovery after silence/error.
    3. Download ~6.0 MB KWS model in **Assistant Settings** and test continuous foreground wake word + Notification Mute/Stop + Android 12 BAL lock-screen behavior.
    4. Complete remaining interactive tracks (`B1–B5`, `D1–D7`, `M1–M4`, `S1–S2` including live `memory_facts`/`saved_reminders`/`attachments` writes and explicit-approval Wipe All).
- **Known Honest Limitations:**
  - Leading ambient/echo words prepended by one-shot Google STT (e.g. `"no provided hey Babli"`) are intentionally **not** stripped blindly so ordinary sentences like `"she said hey Babli"` are never hijacked; true ambient isolation requires downloading the ~6.0 MB local KWS model in Assistant Settings.
  - Neural AASIST PAD runtime remains unavailable (`sherpa-onnx-1.13.2.aar` conflict) and fails closed when enabled.
  - **Phase 11 has NOT started.**

## 4. Failed Tests Log

### FAIL-01 → **RESOLVED & VERIFIED PASS** (Live Android 12 Write Test, `22:40–22:44 IST`)
- **Original Error (before fix, PID `6570`):**
  ```
  E EncryptionUtil: java.security.InvalidAlgorithmParameterException: Caller-provided IV not permitted
      at android.security.keystore2.KeyStoreCryptoOperationUtils.getExceptionForCipherInit(KeyStoreCryptoOperationUtils.java:150)
      at com.app.assistant.db.EncryptionUtil.encrypt(EncryptionUtil.kt:46)
      at com.app.assistant.security.SecurityAuditLog$append$2.invokeSuspend(SecurityRuntime.kt:68)
  E SecurityAuditLog: Failed to persist encrypted audit entry.
  E SecurityAuditLog: java.lang.SecurityException: Local encryption failed; refusing to store plaintext.
  ```
- **Fix Applied (5 production files + regression tests; `setRandomizedEncryptionRequired(true)` preserved):**
  - `EncryptionUtil.kt`: extracted pure-JVM `AesGcmCipherCore`; removed caller-provided `generateIV()`; encryption calls `cipher.init(Cipher.ENCRYPT_MODE, secretKey)` and returns Keystore-generated `cipher.iv`; decryption preserves 12–16 byte IV + `Base64.DEFAULT` backward compatibility.
  - Updated all callers: `DynamicConversationRepository.kt` (×3), `LocalMemoryRepository.kt` (×1), `SecurityRuntime.kt` (×1), `MainViewModel.kt` (×2).
  - Added `EncryptionUtilRegressionTest.kt` (5 tests: unique IVs, byte round-trip, empty/legacy rows, tamper/wrong-IV rejection, wrapped `Base64.DEFAULT` compatibility).
- **Build, Upgrade & Live Hardware Verification (ALL PASS):**
  - `:app:testDebugUnitTest :app:assembleDebug` → **`BUILD SUCCESSFUL in 6m 33s`**, **80 / 80** unit tests passed (10 XML suites, 0 failures/errors/skipped).
  - Rebuilt APK: `app-debug.apk` (**295.81 MB**, `310,177,297` B, `2026-12-28 22:36:41`).
  - Installed in place via `adb -d install --user 0 -r` → `Success` (no uninstall, no data wipe).
  - **Enrolled voice profile & replay cache preserved byte-for-byte** (pre = post-update = post-test SHA-256):
    - `owner_voice_profile.enc`: `3b6b5374e8ca5134d477ebc232929b8380f7865ab004a37eb808a782715de74a`
    - `replay_cache.enc`: `d8f44ab727969c4b0e6218262d7e777138c2581cb1716bf5316193da7e61bfb7`
  - **Fresh logcat (`phase10_live_write_logcat.txt`, `12,362` lines through `22:44:47`):**
    - `EncryptionUtil` / `SecurityAuditLog` errors: **`0`**
    - `Caller-provided IV not permitted`: **`0`**
    - `Failed to persist encrypted`: **`0`**
    - `Local encryption failed` / `FATAL EXCEPTION` / `UnsatisfiedLinkError`: **`0`**
  - **Read-only SQLite metadata inspection (`ro_conv.db` + `ro_conv.db-wal`, zero plaintext exposed):**
    - `conversation.db-wal` grew `74,192 B → 131,872 B` (`22:40`).
    - `groups.title`: **1 row**, `unique_ivs=1`, `decoded_iv_bytes=[12]`, `decoded_ct_bytes=[48]`, `invalid=0`.
    - `messages.text`: **2 rows**, `unique_ivs=2`, `decoded_iv_bytes=[12, 12]`, `decoded_ct_bytes=[25, 190]`, `invalid=0`.
    - `security_audit_logs.detail`: **3 rows**, `unique_ivs=3`, `decoded_iv_bytes=[12, 12, 12]`, `decoded_ct_bytes=[67, 53, 53]`, `invalid=0` (`LOW_QUALITY`, `REJECTED_SPEAKER`, `REJECTED_SPEAKER`).
- **Remaining Untested Write Paths (honest note):** `memory_facts` (`0` rows), `saved_reminders` (`0` rows), and `attachments` (`0` rows) were not yet exercised on device, though all share `EncryptionUtil` / `AesGcmCipherCore`. Confirm clean UI decrypt of chat/audit rows after reopening the app.
