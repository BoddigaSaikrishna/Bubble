# BUBBLY – Phase 11.9: ABI-Specific APK Delivery Report

**Date:** 2026-12-29  
**Baseline Git Commit:** `0d6cebb` (`master`)  
**Phase 12 Status:** **NOT STARTED**  
**Signing Status:** **UNSIGNED** (no keystore or temporary signing key generated or committed)

> [!IMPORTANT]
> **Honesty & Verification Boundary:**
> - **No real-device testing** was performed in Phase 11.9 (realme Narzo 30 remains disconnected). All APK/AAB checks are build-artifact, `zipfile`, `aapt2`, and JVM unit-test verified only.
> - **Direct APK size vs Play Store download size:** `app-arm64-v8a-release-unsigned.apk` is **`90.07 MB`** because `.so` native libraries (`60.22 MB`) and `assets/model.tflite` (`24.87 MB`) are stored **uncompressed** for `mmap` / modern Android packaging. Through Google Play AAB delivery (Phase 11.8), the **estimated compressed ZIP download** is **`~48.04 MB`** (actual Play download varies with Brotli/density/language splits).
> - **No features, dependencies, ABIs, AI providers, speaker verification, wake-word, encryption, or security policies were removed or weakened.**

---

## 1. Configuration Changes ([app/build.gradle.kts](app/build.gradle.kts))

1. **ABI-specific APK splits (preserving all 4 ABIs + universal APK):**
   ```kotlin
   // AGP 8.12.3 fails :app:buildReleasePreBundle when ABI splits are enabled alongside
   // resource shrinking (https://issuetracker.google.com/402800800). Disable APK splits
   // only for bundle tasks so both ABI-split APKs and AAB builds succeed cleanly.
   val isBuildingBundle = gradle.startParameter.taskNames.any {
       it.contains("bundle", ignoreCase = true)
   }
   splits {
       abi {
           isEnable = !isBuildingBundle
           reset()
           include("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
           isUniversalApk = true
       }
   }
   ```
2. **Explicit Android App Bundle split configuration:**
   ```kotlin
   bundle {
       abi { enableSplit = true }
       language { enableSplit = true }
       density { enableSplit = true }
   }
   ```
3. **Preserved unchanged:** `isMinifyEnabled = true`, `isShrinkResources = true`, `proguard-rules.pro`, `versionCode = 2`, `versionName = "2.1"`, `minSdk = 24`, `targetSdk = 35`, all dependencies, and external env-var signing config.

### AGP 8.12.3 Compatibility Fix Encountered
Running `:app:assembleRelease :app:bundleRelease` inside a single Gradle invocation failed in `:app:buildReleasePreBundle` with **AGP issue `402800800`** (*"Multiple shrunk-resources files found ... Please disable building multiple APKs when building an Android app bundle"*).  
Guarding `splits.abi.isEnable = !isBuildingBundle` and invoking APK builds and `:app:bundleRelease` as **two separate Gradle commands** cleanly resolved the issue without disabling R8 or resource shrinking:

```powershell
# 1. Unit tests + debug APKs + ABI-split & universal release APKs
.\gradlew.bat -I "D:\.gradle\build-dir.init.gradle.kts" :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease --no-daemon --console=plain

# 2. Release Android App Bundle (all 4 ABIs, Play splits enabled)
.\gradlew.bat -I "D:\.gradle\build-dir.init.gradle.kts" :app:bundleRelease --no-daemon --console=plain
```

*(Note: Direct sideloading via `versionCode = 2` matches existing installs; if uploading multiple ABI APKs manually outside Play AAB, distinct `versionCodeOverride` values would be needed — not added here to keep `versionCode = 2` identical across AAB, universal APK, and ARM64 APK.)*

---

## 2. Exact Size Comparison vs Phase 11.8

### Release Artifacts (`D:\gradle-builds\Assistant\app\outputs\...`)

| Artifact | Exact Bytes | Size (MB) | vs Phase 11.8 Universal (`273.10 MB`) | ABIs | `.so` Count | Signing |
| --- | ---: | ---: | ---: | --- | ---: | --- |
| **`app-arm64-v8a-release-unsigned.apk`** *(realme Narzo 30)* | **`94,447,421`** | **90.07 MB** | **`-183.03 MB` (`-67.0%`)** | `arm64-v8a` | 9 (`60.22 MB`) | UNSIGNED |
| `app-armeabi-v7a-release-unsigned.apk` | `75,490,271` | 71.99 MB | `-201.11 MB` (`-73.6%`) | `armeabi-v7a` | 9 (`42.12 MB`) | UNSIGNED |
| `app-x86_64-release-unsigned.apk` | `104,583,866` | 99.74 MB | `-173.36 MB` (`-63.5%`) | `x86_64` | 9 (`69.88 MB`) | UNSIGNED |
| `app-x86-release-unsigned.apk` | `105,551,563` | 100.66 MB | `-172.44 MB` (`-63.1%`) | `x86` | 9 (`70.81 MB`) | UNSIGNED |
| `app-universal-release-unsigned.apk` *(preserved)* | `286,366,566` | **273.10 MB** | `0.00 MB` (exact match) | All 4 | 36 (`243.03 MB`) | UNSIGNED |
| `app-release.aab` *(preserved)* | `135,393,220` | **129.12 MB** | `+4 B` (Phase 11.8: `135,393,216` B) | All 4 | 36 | UNSIGNED |

### Debug Artifacts (`D:\gradle-builds\Assistant\app\outputs\apk\debug\`)

| Artifact | Exact Bytes | Size (MB) | vs Universal Debug (`295.64 MB`) |
| --- | ---: | ---: | ---: |
| **`app-arm64-v8a-debug.apk`** *(in-place `-r` upgrade for realme Narzo 30)* | **`118,079,782`** | **112.61 MB** | **`-183.03 MB` (`-61.9%`)** |
| `app-armeabi-v7a-debug.apk` | `99,122,632` | 94.53 MB | `-201.11 MB` (`-68.0%`) |
| `app-x86_64-debug.apk` | `128,216,227` | 122.28 MB | `-173.36 MB` (`-58.6%`) |
| `app-x86-debug.apk` | `129,183,924` | 123.20 MB | `-172.44 MB` (`-58.3%`) |
| `app-universal-debug.apk` | `309,998,927` | 295.64 MB | `0.00 MB` |

*(Phase 11.8 estimated ARM64 **uncompressed** APK-equivalent size was `94.52 MB` / **compressed AAB ZIP payload** was `48.04 MB`; the actual built `app-arm64-v8a-release-unsigned.apk` landed at **`90.07 MB`**, matching the prediction closely once ZIP compression of `dex`/resources is accounted for.)*

---

## 3. ARM64 Release APK Integrity Verification

Verified via `verify_phase11_9_apks.py` and `D:\Android\Sdk\build-tools\35.0.0\aapt2.exe dump badging`:

- **Package & Version:** `com.app.assistant`, `versionCode='2'`, `versionName='2.1'`, `compileSdkVersion='35'`, `targetSdkVersion='35'`.
- **Native ABI:** `native-code: 'arm64-v8a'` (**`0`** unexpected other ABIs).
- **All 9 Required `arm64-v8a` `.so` Libraries Present (`ARM64_MISSING=[]`):**
  1. `libandroidx.graphics.path.so`
  2. `libbarhopper_v3.so`
  3. `libimage_processing_util_jni.so`
  4. `libmediapipe_tasks_text_jni.so`
  5. `libonnxruntime.so`
  6. `libsherpa-onnx-c-api.so`
  7. `libsherpa-onnx-cxx-api.so`
  8. `libsherpa-onnx-jni.so`
  9. `libtranslate_jni.so`
- **DEX & Assets:** Single `classes.dex` (`3,106.5 KB` compressed / `7,251.5 KB` raw); `assets = 25.72 MB`; `entries = 681`.
- **Permissions (all 19 unchanged):** `INTERNET`, `RECORD_AUDIO`, `VIBRATE`, `MODIFY_AUDIO_SETTINGS`, `READ_CONTACTS`, `CALL_PHONE`, `SEND_SMS`, `ACCESS_COARSE_LOCATION`, `ACCESS_FINE_LOCATION`, `USE_BIOMETRIC`, `SET_ALARM`, `CAMERA`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`, `FOREGROUND_SERVICE_MICROPHONE`, `POST_NOTIFICATIONS`, `ACCESS_NETWORK_STATE`, `USE_FINGERPRINT`, `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`.
- **Release AAB:** `BundleConfig.pb=True`, `abis=['arm64-v8a', 'armeabi-v7a', 'x86', 'x86_64']`.

---

## 4. Build & Unit-Test Results

- **Gradle Exit Codes:** Step 1 (`testDebugUnitTest assembleDebug assembleRelease`) = **`0`**; Step 2 (`bundleRelease`) = **`0`** (`9m 21s` combined).
- **JUnit XMLs (`D:\gradle-builds\Assistant\app\test-results\testDebugUnitTest\`, 15 suites):** **`112 / 112 PASS`** (`0` failed, `0` errors, `0` skipped) — identical to Phase 11.7/11.8.

---

## 5. Installing on Your realme Narzo 30 (When Connected)

- **To upgrade in place over the existing Phase 10 debug install (preserves encrypted DB & enrolled voice profile):**
  ```powershell
  D:\Android\Sdk\platform-tools\adb.exe -d install --user 0 -r "D:\gradle-builds\Assistant\app\outputs\apk\debug\app-arm64-v8a-debug.apk"
  ```
- **To install the ARM64 release APK (`90.07 MB`):** First sign it using your offline PKCS12 keystore env vars per [docs/RELEASE_SIGNING.md](docs/RELEASE_SIGNING.md) (unsigned APKs cannot be installed directly on Android). Note that switching from debug-signed to release-signed requires a clean install — back up nothing sensitive or accept clearing app data only with explicit intent.
- **Note:** Real-device testing on the realme Narzo 30 has **NOT** been performed yet for Phase 11.2–11.9.
