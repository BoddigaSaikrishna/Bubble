# BUBBLY – Phase 10 Real Android Device Test Report

**Report Updated:** 2026-12-29 (Synchronized with Phase 11.7 Final Release Verification)  
**Latest Debug APK (Phase 11.6):** `D:\gradle-builds\Assistant\app\outputs\apk\debug\app-debug.apk` (`com.app.assistant`, `versionCode=2`, `versionName=2.1`, `310,758,430` B, **296.36 MB**, `2026-12-29 12:43:08`)  
**Latest Release APK (Phase 11.7, R8, unsigned):** `D:\gradle-builds\Assistant\app\outputs\apk\release\app-release-unsigned.apk` (`286,366,566` B, **273.10 MB**, `708` zip entries, 1 `classes.dex` = `7,251.5 KB` raw / `3,106.5 KB` compressed, 36 `.so` libs, `mapping.txt` = `68.41 MB`)  
**Unit Tests (Phase 11.7):** **112 / 112 PASS** (15 JUnit XML suites, `0` failed, `0` errors, `0` skipped)  
**Phase 10 Status:** **Prior device tests retained verbatim; remaining interactive tests + Phase 11.2–11.7 re-tests PENDING realme Narzo 30 reconnect.**  
**Phase 11 Status:** **COMPLETE (Phases 11.1–11.7). Phase 12 NOT started.**

> [!IMPORTANT]
> **Security & Honesty Notice:**
> - **Neural anti-spoofing (AASIST PAD):** Runtime (`ai.onnxruntime.OrtEnvironment`) is **UNAVAILABLE** alongside `sherpa-onnx-1.13.2.aar`. Enabling `requireNeuralPad` **fails closed** — it is NOT claimed working.
> - **No authentication bypasses** are permitted.
> - **No real calls, SMS, or full data wipes** are executed without explicit user confirmation.
> - Hardware statuses below reflect **verified realme Narzo 30 evidence from Phase 10 only**. Phase 11.2–11.6 code changes are **JVM-verified only** until re-run on the physical phone.

---

## 1. Device Under Test (Verified via ADB during Phase 10)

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
| **Storage (`/data`) Pre- / Post-Install** | `7.6G` free → `7.3G` free (`108G` total) |
| **Android Profiles** | `Owner` (`id=0`), `system_clone` (`id=10`), `New user` (`id=11`) |

---

## 2. Automated Verification Completed on Hardware (Phase 10)

| # | Test Case | Status | Evidence |
| --- | --- | --- | --- |
| A1 | ADB connection & authorization | **PASS** | `RMX2156` authorized (`adb -d` USB transport) |
| A2 | APK package / ABI / signature verification | **PASS** | `com.app.assistant` v2 (`2.1`), `minSdk=24`, `targetSdk=35`, 4 ABIs, valid Android Debug cert |
| A3 | Safe non-destructive install (`--user 0 -r`) | **PASS** | `Performing Streamed Install` → `Success`; clean install into `/data/user/0/com.app.assistant` |
| A4 | First cold launch (`AssistActivity → MainActivity`) | **PASS** | `LaunchState: COLD`, `TotalTime: 4782 ms` (pre-Phase-11.4 `SettingsRepository` singleton — re-measure on latest APK!) |
| A5 | Onboarding screen rendering (`1080×2400`) | **PASS** | Visual inspection: dark navy backdrop, glowing orb, `"Meet BUBBLY"` card, `"Skip"` & `"Next"` render cleanly |
| A6 | Crash / fatal log audit (launch window) | **PASS** | **0** fatal exceptions, `SIGSEGV`, `UnsatisfiedLinkError`, or `VerifyError` in `com.app.assistant` |
| A7 | NetworkSecurityConfig active check | **PASS (debug variant)** | Debug build loaded `network_security_config debugBuild: true`; release enforces strict HTTPS default |

### Notable Real-Device Observations (Non-Fatal)
1. **Cold-start frame drop (debug build, pre-11.4):** `28` skipped frames (`471.87 ms`) during initial startup (`4.78 s` total). Phase 11.4 collapsed `7×` `EncryptedSharedPreferences.create()` calls into singleton `SettingsRepository.getInstance()` — re-measure on device.
2. **ML Kit / Firebase `datatransport` logging:** `TransportRuntime.SQLiteEventStore` logged `FIREBASE_ML_SDK` / `COREML_ON_DEVICE_SOLUTIONS` (no BUBBLY transcripts/keys). Documented in Phase 11.4 audit (`mlkit-translate:17.0.3` / `barcode-scanning:17.3.0`).
3. **OEM graphics driver noise:** `ofbOpen`, `sysOpen`, `ion ioctl`, `fbcNotifyFrameComplete` from realme/MediaTek driver (harmless).

---

## 3. Real-Device Test Matrix

### Track 1: Voice Enrollment & Speaker Verification (CAM++)
| ID | Test Case | Status | Evidence / Notes |
| --- | --- | --- | --- |
| V1 | Grant `RECORD_AUDIO` | **PASS** | `RECORD_AUDIO: granted=true` (`USER_SET`) |
| V2 | Download CAM++ speaker model (`29,596,979` B) & SHA-256 verify | **PASS** | Verified on device (`3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx` + `.installed`) |
| V3 | Enroll 5–8 voice samples & save encrypted centroid profile | **PASS** | `owner_voice_profile.enc` (`2,151` B) & `replay_cache.enc` (`2,174` B), preserved byte-for-byte across `-r` updates |
| V4 | Verify genuine owner voice | **PASS** | `VOICE_AUTH [VERIFIED_OWNER] score=0.838 threshold=0.65`; `LOW_QUALITY` quiet-audio rejection verified |
| V5 | Reject unauthorized second speaker | **PASS (via persisted audit)** | 2 encrypted `REJECTED_SPEAKER` audit rows persisted on hardware |
| V6 | Replay protection after force-stop & restart | `PENDING` | Needs live replay test |
| V7 | Lockout cooldown after repeated failures | `PENDING` | Confirm countdown & grant revocation |
| V8 | `requireNeuralPad` fail-closed check | `PENDING` | Confirm UI discloses unavailable runtime and denies voice auth |

### Track 2: Biometric & Device Credential Authentication
| ID | Test Case | Status | Evidence / Notes |
| --- | --- | --- | --- |
| B1–B5 | Class 3 Fingerprint, strong-only excluding Face, API 31 credential fallback, policy-weakening guard, profile overwrite guard | `PENDING` | Plus Phase 11.4 `ChallengePhraseGenerator` read-aloud prompt & `"New prompt"` button |

### Track 3: Wake-Word Detection (`"Hey Bubbly"`) & Background Mic Service
| ID | Test Case | Status | Evidence / Notes |
| --- | --- | --- | --- |
| W1–W2 | Download KWS model (~6.04 MB, Apache-2.0, HF mirror / GitHub fallback) & enable FGS | `PENDING` | `files/sherpa-onnx-kws/` not yet downloaded on phone |
| W3 | Wake-word detection (app foreground) | `PENDING RECONNECT` | Latest Phase 11.6 APK includes permanent wake architecture + default 2-phrase keywords (`HEY BUBBLY`/`HI BUBBLY`) |
| W4 | Wake-word detection (backgrounded / locked) | `PENDING` | Test Phase 11.2 high-priority tap-to-open BAL alert notification (`ID 5003`) |
| W5 | Pause/resume around voice capture, enrollment & Screen Share | `PENDING` | Verify Phase 11.2 `ScreenCaptureService` hands-free mutual exclusion |
| W6 | Audio routing (`AudioRoutingHelper`, API 31 `setCommunicationDevice`) | `PENDING` | Speakerphone, wired, Bluetooth |

### Track 4: Device Integrations (Phase 10 + Phase 11.5 Additions)
| ID | Test Case | Status | Evidence / Notes |
| --- | --- | --- | --- |
| D1–D7 | `CALL` (confirm/cancel), `SEND_SMS` (draft/confirm/cancel), `SET_ALARM`, `SET_REMINDER`, `OPEN_APP`, `NAVIGATE` (`geo:` fallback), `GET_WEATHER` (API 31 `Geocoder`), `READ_NOTIFICATIONS` (OTP/bank blocklist) | `PENDING` | Execute zero real calls/SMS without explicit approval |
| D8 | Phase 11.5: `ADD_CALENDAR_EVENT`, `OPEN_SETTING`, `MEDIA_CONTROL`, `tel:` `#` encoding, blank YouTube key search fallback | `PENDING` | JVM-tested (`DeviceIntegrationsTest` 10/10); untested on hardware |

### Track 5: AI Conversations, Encrypted Memory, Consent & History
| ID | Test Case | Status | Evidence / Notes |
| --- | --- | --- | --- |
| M1–M4 | Offline fallback, live multi-provider failover, Ollama endpoint verification, opt-in `sharePreferencesWithAi`, memory/reminder CRUD | `PENDING` | Also verify Phase 11.3 `AttachmentUploadConsentDialog` (unchecked by default) & Phase 11.6 **Stop Generating** button |
| M5 | Conversation history title encryption & in-memory body search | **PASS (write verified; reload & Phase 11.6 body search pending)** | `groups` (1 row, `[12]` IV) & `messages` (2 rows, 2 unique `[12]` IVs), `invalid=0` |
| M6 | Encrypted security audit log persistence | **PASS** | `3/3` rows persisted with unique 12-byte IVs (`LOW_QUALITY`, `REJECTED_SPEAKER`, `REJECTED_SPEAKER`), `0` encryption errors |

### Track 6: Encryption, Backup Exclusion, Crash Safety & Data Wipe
| ID | Test Case | Status | Evidence / Notes |
| --- | --- | --- | --- |
| S1 | Backup exclusions & non-plaintext prefs inspection | `PENDING` | Confirm `app_prefs.xml`, `secure_prefs.xml`, `conversation.db`, `speaker_profiles/` excluded |
| S2 | **Wipe ALL Local BUBBLY Data** *(requires explicit approval!)* | `PENDING` | Confirm full wipe works with singleton `SettingsRepository` |
| S3 | R8 release APK smoke test *(requires signed release or test-signed clone)* | `PENDING` | Confirm zero `ClassNotFoundException` / JNI / Room / Commons Compress issues in R8 |

---

## 4. Failed Tests Log

### FAIL-01 → **RESOLVED & VERIFIED PASS** (Phase 10 Live Android 12 Write Test)
- Original error: `EncryptionUtil: Caller-provided IV not permitted` (`KeyStoreCryptoOperationUtils`, Android 12 Keystore2).
- Fixed in `EncryptionUtil.kt` (`AesGcmCipherCore` using Keystore-generated `cipher.iv`; `setRandomizedEncryptionRequired(true)` preserved) and callers.
- Verified live on realme Narzo 30 (`12,362` logcat lines): **0** Keystore/encryption errors, `6/6` encrypted DB rows with unique 12-byte IVs, enrolled profile & replay cache SHA-256 unchanged across `-r` upgrade.

---

## 5. Next-Reconnect Verification Checklist (When realme Narzo 30 Returns)

1. Install in place (preserves encrypted DB & enrolled voice profile):  
   `D:\Android\Sdk\platform-tools\adb.exe -d install --user 0 -r D:\gradle-builds\Assistant\app\outputs\apk\debug\app-debug.apk`
2. Re-measure cold-start time (confirm benefit of Phase 11.4 `SettingsRepository` singleton).
3. Run 5 live wake-phrase acceptance checks (bare `"Hey Bubbly"`, wake + alarm, no AI provider, `"Call Babli"` safety check, silence/error recovery).
4. Download ~6.0 MB Apache-2.0 KWS model, test backgrounded/locked BAL tap-to-open alert notification & Screen Share mutual exclusion.
5. Test Phase 11.3 `AttachmentUploadConsentDialog`, Ollama URL check, multi-provider failover (if 2+ keys entered), and Phase 11.6 **Stop Generating** + encrypted message-body search.
6. Test Phase 11.5 `ADD_CALENDAR_EVENT`, `OPEN_SETTING`, `MEDIA_CONTROL`, `NAVIGATE`, and `READ_NOTIFICATIONS` blocklist.
7. Run remaining Tracks `B1–B5`, `D1–D7`, `M4` live `memory_facts`/`saved_reminders`/`attachments` writes, and explicit-approval `S2` wipe.
