# BUBBLY – Phase 11.8: APK Size Optimization Report

**Date:** 2026-12-29  
**Baseline Git Commit:** `0d6cebb` (`master`)  
**Scope:** Phase 11.8 ONLY (baseline measurement, AAB build & analysis, NDK/ELF symbol stripping verification, dependency-to-feature audit). **No source files, dependencies, native libraries, or features were removed or modified.** **Phase 12 NOT started.**

> [!IMPORTANT]
> **Key Reality Check:**
> - **An AAB file (`129.12 MB`) is NOT what a user downloads.** Google Play splits the bundle by ABI, density, and language and applies Play delivery compression.
> - **Installing Android NDK will save `0.00 MB` in `.so` size** because byte-level ELF inspection confirmed all 36 `.so` native libraries are **already stripped** (`.debug*` = `0.00 MB`, `.symtab`/`.strtab` = `0.00 MB`).
> - **No real-device verification was run in Phase 11.8** (realme Narzo 30 remains disconnected). All Phase 11.2–11.8 checks are JVM/build-artifact verified only.

---

## 1. Build Configuration & Baseline Sizes

### Project Configuration Inspected (Read-Only)
- [app/build.gradle.kts](app/build.gradle.kts): `compileSdk = 35`, `minSdk = 24`, `targetSdk = 35`, `versionCode = 2`, `versionName = "2.1"`, `isMinifyEnabled = true`, `isShrinkResources = true`, no `splits {}` block, no custom `bundle {}` block (uses AGP `8.12.3` defaults enabling ABI/density/language splits), no `useLegacyPackaging` override (modern uncompressed page-aligned `.so` packaging).
- [settings.gradle.kts](settings.gradle.kts): single module `:app`.
- [gradle.properties](gradle.properties): `org.gradle.jvmargs=-Xmx2048m`, `android.useAndroidX=true`, `android.nonTransitiveRClass=true`, `kotlin.compiler.execution.strategy=in-process`.
- **Disk Space:** `C:` = **`2.60 GB` free** / `D:` = **`859.94 GB` free** (all Gradle builds/caches kept on `D:`).
- **SDK Installed (`D:\Android\Sdk`):** `platforms/android-35`, `build-tools/35.0.0`, `cmdline-tools/latest` (`sdkmanager.bat`), `platform-tools`, `licenses`. **No `ndk/` directory; `ANDROID_NDK_HOME` unset.**

### Artifact Size Comparison (Before & After — Zero Features Removed)

| Artifact | File Path (`D:\gradle-builds\Assistant\app\outputs\...`) | Exact Bytes | Size (MB) | Signing |
| --- | --- | ---: | ---: | --- |
| Debug APK (baseline) | `apk\debug\app-debug.apk` | `310,758,430` | **296.36 MB** | Android Debug |
| Universal Release APK (R8 + shrunk resources) | `apk\release\app-release-unsigned.apk` | `286,366,566` | **273.10 MB** | **UNSIGNED** |
| **Release App Bundle (AAB, R8 + shrunk resources)** | `bundle\release\app-release.aab` | `135,393,216` | **129.12 MB** | **UNSIGNED** |
| R8 Mapping File | `mapping\release\mapping.txt` | `71,733,177` | 68.41 MB | N/A |

- **Universal APK vs Release AAB file size:** `-150,973,350` B (**`-143.98 MB`**, `-52.7%`) even though the AAB still contains **all 4 ABIs** plus `BUNDLE-METADATA` (`68.44 MB` raw / `5.09 MB` compressed R8 mapping not delivered to users).

---

## 2. Android App Bundle (`app-release.aab`) Breakdown & ABI Delivery

- **Bundle Tooling:** `BundleConfig.pb` (`628` B, bundletool `1.18.1`), `715` zip entries, `HAS_BUNDLE_CONFIG_PB=True`.
- **Signing:** `META-INF` contains **no** `.RSA`/`.DSA`/`.EC`/`.SF`/`MANIFEST.MF` (unsigned — see [docs/RELEASE_SIGNING.md](docs/RELEASE_SIGNING.md)).

### AAB Category Breakdown

| Category | Compressed in AAB | Raw / Uncompressed | Notes |
| --- | ---: | ---: | --- |
| `base/lib (.so)` (36 files × 4 ABIs) | **99.61 MB** | 243.03 MB | Play delivers **1 ABI only** per device |
| `base/assets` | **20.62 MB** | 25.71 MB | `model.tflite` = `20.03 MB` comp / `24.87 MB` raw |
| `BUNDLE-METADATA` | 5.09 MB | 68.44 MB | R8 `mapping.txt` & metadata (**NOT** sent to users) |
| `base/dex` | 3.03 MB | 7.08 MB | Single `classes.dex` |
| `base/resources.pb` | 0.21 MB | 0.65 MB | Resource table (Play splits density/language) |
| `base/res` | 0.20 MB | 0.42 MB | Shrunk resources |
| `other` | 0.20 MB | 0.44 MB | Manifest/config |

### Per-ABI Native Library Sizes (9 `.so` libs per ABI)

| ABI | `.so` Count | APK Stored (Raw) | AAB Compressed | Est. Single-ABI Compressed ZIP Payload* | Est. Single-ABI Uncompressed* |
| --- | ---: | ---: | ---: | ---: | ---: |
| `arm64-v8a` *(e.g. realme Narzo 30)* | 9 | 60.22 MB | 23.77 MB | **48.04 MB** | 94.52 MB |
| `armeabi-v7a` | 9 | 42.12 MB | 21.28 MB | **45.55 MB** | 76.42 MB |
| `x86` *(emulator)* | 9 | 70.81 MB | 27.50 MB | **51.76 MB** | 105.12 MB |
| `x86_64` *(emulator / Chromebook)* | 9 | 69.88 MB | 27.06 MB | **51.32 MB** | 104.18 MB |

*\*Common base excluding `BUNDLE-METADATA`/`META-INF`: `24.26 MB` compressed / `34.30 MB` raw.*

> [!NOTE]
> **How Google Play Delivers ABI-Specific APKs (and Why AAB Size ≠ User Download Size):**  
> Google Play compiles the AAB into split APKs: a shared `base` APK (`dex`, `assets`, core `res`) plus one ABI split (`config.arm64_v8a.apk`, etc.), one density split, and the user's device language split. It then serves those splits compressed over the wire. The **`48.04 MB` `arm64-v8a` figure above is a ZIP-compressed upper-bound estimate** — actual Google Play download size can differ slightly (typically smaller with Brotli/dictionary compression, and larger/smaller depending on uncompressed install alignment), while on-device installed disk footprint is closer to `~95 MB` (uncompressed `.so` + `model.tflite` mmap alignment) rather than `273.10 MB`. All 4 ABIs remain preserved in the AAB.

---

## 3. Native Library & ELF Debug-Symbol Stripping Audit

Byte-level ELF section-header inspection (`scratch/inspect_elf.py`) scanned **all 36 `.so` files** in `app-release-unsigned.apk`:

| `arm64-v8a` Library | Size (MB) | ELF Debug Sections (`.debug*`) | `.symtab`/`.strtab` | Status |
| --- | ---: | ---: | ---: | --- |
| `libonnxruntime.so` | 24.63 MB | `0 KB` | `0 KB` | **ALREADY STRIPPED** |
| `libtranslate_jni.so` | 15.60 MB | `0 KB` | `0 KB` | **ALREADY STRIPPED** |
| `libmediapipe_tasks_text_jni.so` | 6.29 MB | `0 KB` | `0 KB` | **ALREADY STRIPPED** |
| `libbarhopper_v3.so` | 4.72 MB | `0 KB` | `0 KB` | **ALREADY STRIPPED** |
| `libsherpa-onnx-jni.so` | 4.41 MB | `0 KB` | `0 KB` | **ALREADY STRIPPED** |
| `libsherpa-onnx-c-api.so` | 4.13 MB | `0 KB` | `0 KB` | **ALREADY STRIPPED** |
| `libsherpa-onnx-cxx-api.so` | 0.40 MB | `0 KB` | `0 KB` | **ALREADY STRIPPED** |
| `libimage_processing_util_jni.so` | 0.03 MB | `0 KB` | `0 KB` | **ALREADY STRIPPED** |
| `libandroidx.graphics.path.so` | 0.01 MB | `0 KB` | `0 KB` | **ALREADY STRIPPED** |

- **Totals across all 36 `.so` files (4 ABIs):** `TOTAL_SO = 243.03 MB` | `TOTAL_DEBUG = 0.00 MB` | `TOTAL_SYMTAB_STRTAB = 0.00 MB` | **`MAX_THEORETICAL_STRIP = 0.00 MB`**.
- **AGP stripping setting:** Default stripping remains enabled (no `doNotStrip` or `keepDebugSymbols` overrides added).
- **NDK recommendation:** Android NDK is currently absent from `D:\Android\Sdk\ndk\`. Installing one is **NOT needed for APK size reduction** (expected savings: **`0.00 MB`**). Only install a side-by-side NDK on **`D:\Android\Sdk\ndk\`** (never `C:`, which has only `2.60 GB` free) if you want to silence the non-fatal AGP warning or later compile native C++ (e.g., an ABI-matched native AASIST PAD runner):
  ```powershell
  # Optional only — NOT required for size optimization
  D:\Android\Sdk\cmdline-tools\latest\bin\sdkmanager.bat --sdk_root=D:\Android\Sdk "ndk;27.2.12479018"
  ```

---

## 4. Dependency-to-Feature Breakdown (No Removals Made)

| Binary / Asset | Raw Size (4 ABIs) | `arm64-v8a` Raw | Source Dependency | Active Feature(s) Using It | Key Finding |
| --- | ---: | ---: | --- | --- | --- |
| `libonnxruntime.so` | **101.62 MB** | 24.63 MB | `app/libs/sherpa-onnx-1.13.2.aar` (`56,655,608` B) | On-device KWS wake word (`SherpaKeywordSpotterEngine`), CAM++ speaker verification (`SpeakerEmbeddingEngine`), Parakeet STT (`SpeechRecognizerManager`), Silero VAD (`VadIntelligenceProcessor`), Supertonic-3 TTS (`OfflineTtsManager`) | **Core / Required** for all offline speech & voice-auth features. Note: bundles native C API without Java `ai.onnxruntime.*`. |
| `libtranslate_jni.so` | **59.70 MB** | **15.60 MB** | `com.google.mlkit:translate:17.0.3` | `TranslatorManager.kt` + language download/toggle in `SettingsViewModel.kt` | **High-impact finding:** `translateToEnglish()` and `translateFromEnglish()` have **ZERO callers** in `MainViewModel`/`MainActivity`. Also brings transitive `datatransport` telemetry. **Pending your approval before touching.** |
| `libmediapipe_tasks_text_jni.so` | 27.27 MB | 6.29 MB | `com.google.mediapipe:tasks-text:0.10.29` | `TextClassifierHelper.kt` called by `MainViewModel.kt` | Fallback local intent classifier when `LocalIntentRulesEngine` and optional LLM `planIntent()` return `GENERAL_CHAT`. |
| `assets/model.tflite` | **24.87 MB** *(single copy)* | 24.87 MB *(20.03 MB in AAB)* | `app/src/main/assets/model.tflite` | `TextClassifierHelper.kt` | Single largest common-base asset (~83% of compressed base!). Only needed if retaining MediaPipe fallback classifier. |
| `libbarhopper_v3.so` + `assets/mlkit_barcode_models/*` | 19.29 MB + 0.83 MB | 4.72 MB + 0.83 MB | `com.google.mlkit:barcode-scanning:17.3.0` | `QrScannerDialog.kt` (used in `AiProviderConfigScreen`, `AssistantSettingsScreen`, `PermissionsIntegrationsScreen`) | Used **solely** for scanning API-key QR codes. Also contributes transitive `datatransport` telemetry. |
| `libsherpa-onnx-jni.so` | 17.31 MB | 4.41 MB | `app/libs/sherpa-onnx-1.13.2.aar` | Same 5 Sherpa-ONNX modules as `libonnxruntime.so` | **Core / Required** JNI bridge. |
| `libsherpa-onnx-c-api.so` | 16.28 MB | 4.13 MB | `app/libs/sherpa-onnx-1.13.2.aar` | Same 5 Sherpa-ONNX modules | **Core / Required** C runtime. |
| `libsherpa-onnx-cxx-api.so` | 1.41 MB | 0.40 MB | `app/libs/sherpa-onnx-1.13.2.aar` | Same 5 Sherpa-ONNX modules | **Core / Required** C++ wrapper. |
| `libimage_processing_util_jni.so` | 0.13 MB | 0.03 MB | `androidx.camera:camera-*:1.4.0` | `VisualBufferManager`, `MainAssistantScreen`, `CameraPreviewContainer`, `QrScannerDialog` | Negligible size; required for CameraX. |
| `libandroidx.graphics.path.so` | 0.04 MB | 0.01 MB | AndroidX Graphics (transitive via Compose) | Compose vector/path rendering | Negligible size; required. |

---

## 5. Verification Results (Tests, APKs, AAB & Security Preservation)

- **Command:** `.\gradlew.bat -I "D:\.gradle\build-dir.init.gradle.kts" :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease :app:bundleRelease --no-daemon --console=plain`
- **Gradle Exit Code:** **`0`** (`BUILD SUCCESSFUL in 1m 26s`; `103` actionable tasks: `8` executed for bundle generation, `95` UP-TO-DATE).
- **JUnit XML Counts (`D:\gradle-builds\Assistant\app\test-results\testDebugUnitTest\`, 15 suites):** **`112 / 112 PASS`** (`0` fail, `0` error, `0` skip) — `AiOrchestratorAndIntentTest` (9), `Phase11AiOrchestrationTest` (7), `Phase11CrashAndUxTest` (3), `LocalMemoryRepositoryTest` (4), `EncryptionUtilRegressionTest` (5), `RoomMigrationAndSchemaTest` (2), `DeviceIntegrationsTest` (10), `CustomModelFetchingTest` (5), `ActionAuthorizationAndBiometricTest` (14), `Phase11SecurityHardeningTest` (3), `Phase9BSecurityRemediationTest` (10), `SecurityHardeningPhase9Test` (4), `SpeakerVerificationAndAuthTest` (13), `PermanentWakePhraseArchitectureTest` (6), `VoicePipelineAndWakeWordTest` (17).
- **Preserved intact:** Zero source/manifest/dependency/security edits — all Phase 9B–11.7 security gates, action-bound single-use grants, Keystore2 AES-GCM IV encryption, fail-closed neural PAD, permanent wake-phrase architecture, AI provider failover, attachment upload consent, Room v6 schema (`6.json`), and device integrations are unchanged.
- **Real-device testing:** **NOT performed** in Phase 11.8 (phone disconnected).

---

## 6. Remaining Approval-Gated Optimization Opportunities

| Option | Estimated `arm64-v8a` Savings | Risk / Trade-off | Requires Approval? |
| --- | ---: | --- | --- |
| **1. Distribute via AAB (`bundleRelease`)** *(already built!)* | **~225 MB vs universal APK** (`273.10 MB → ~48.04 MB` est. ZIP payload) | Zero feature loss; requires Play signing upload key ([docs/RELEASE_SIGNING.md](docs/RELEASE_SIGNING.md)) | No (use for Play Store) |
| **2. Remove unused `mlkit-translate` or move to Play Feature Delivery** | **`15.60 MB` raw** (~`5–7 MB` compressed) + **`59.70 MB` universal** | Removes unused `TranslatorManager` (translation methods currently have **0** callers); also reduces ML Kit `datatransport` footprint. *(Or wire translation properly if you want the feature!)* | **YES** |
| **3. Replace `mlkit-barcode-scanning` (QR key import) with ZXing/manual paste** | **`5.55 MB` raw** (`4.72 MB` `.so` + `0.83 MB` assets) + removes remaining ML Kit `datatransport` telemetry | Replaces ML Kit QR scanner UI with lighter alternative or manual paste | **YES** |
| **4. Replace/quantize/drop `assets/model.tflite` + `mediapipe:tasks-text`** | **`24.87 MB` asset + `6.29 MB` `.so`** (`20.03 MB` compressed in AAB!) | Biggest **remaining common-base reduction** (~`83%` of base asset payload!). Requires benchmarking whether `LocalIntentRulesEngine` + optional LLM `planIntent()` suffice without the TFLite fallback | **YES** |
| **5. Add explicit `splits { abi }` for direct sideload APKs** | Drops direct `arm64-v8a` APK from `273.10 MB → ~95 MB` | Produces per-ABI APKs for GitHub Releases / direct install (still preserves all 4 ABIs as separate APKs) | **YES** |
| **6. Rebuild `sherpa-onnx` with minimal ORT operators / quantize custom build** | Potential ~`5–10 MB` on `libonnxruntime.so` | High engineering/maintenance risk; custom binary breaks drop-in AAR upgrades | **YES (low priority)** |

**Recommended next action:** Adopt **AAB (`bundleRelease`)** for Play Store releases immediately (zero removals) and decide whether you want **(a)** `splits { abi }` for direct sideload APKs, **(b)** removal vs proper wiring of unused `mlkit-translate`, **(c)** benchmarking/removing `model.tflite` + MediaPipe fallback, and **(d)** replacing `mlkit-barcode-scanning` for zero-telemetry QR scanning.
