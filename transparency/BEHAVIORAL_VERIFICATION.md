# Behavioral Transparency & Reproducible Verification

This document describes how to independently verify OfflineGPT Standalone's runtime network behavior, background jobs, alarms, and storage permissions on a physical Android device.

---

## Verification Status (Important Distinction)

- **Final signed `v3.2.7` Release APK (`6e9880a3...`, `versionCode 225`, `198,844,596` bytes) static & artifact checks (completed):** `apksigner` signature verified (APK Signature Scheme v2, RSA 2048-bit, signer SHA-256 `d6103f4332d4de395bb62a624a81f1c73a2f1838417852c29f92f358200c7485`, identical to official `v3.2.4`, `v3.2.5`, and `v3.2.6`), 4-byte and 16 KB `zipalign` verified, SHA-256 checksum recorded, compiled Release Manifest verified (`package=com.offlinegpt.app.standalone`, `versionCode=225`, `versionName=3.2.7`, `targetSdkVersion=36`, `allowBackup=false`, non-debuggable, 0 `datatransport` / PlayCore / billing components). Dynamic soak and in-place upgrade measurements below remain the previously published `v3.2.5` results.
- **Final signed `v3.2.6` Release APK (`06576847...`, `versionCode 224`, `198,919,632` bytes) static & artifact checks (completed):** `apksigner` signature verified (APK Signature Scheme v2, RSA 2048-bit, signer SHA-256 `d6103f4332d4de395bb62a624a81f1c73a2f1838417852c29f92f358200c7485`, identical to official `v3.2.4` and `v3.2.5`), 4-byte and 16 KB `zipalign` verified, SHA-256 checksum recorded, compiled Release Manifest verified (`package=com.offlinegpt.app.standalone`, `versionCode=224`, `versionName=3.2.6`, `targetSdkVersion=36`, `allowBackup=false`, non-debuggable, 0 `datatransport` / PlayCore / billing components). Dynamic soak and in-place upgrade measurements below remain the previously published `v3.2.5` results.
- **Final signed `v3.2.5` Release APK (`63d0ed89...`, `versionCode 223`, `203,095,444` bytes) static & artifact checks (completed):** `apksigner` signature verified (APK Signature Scheme v2, RSA 2048-bit, signer SHA-256 `d6103f4332d4de395bb62a624a81f1c73a2f1838417852c29f92f358200c7485`, identical to official `v3.2.4`), 4-byte & 16 KB `zipalign` verified, SHA-256 checksum recorded, compiled Release Manifest verified (`versionCode=223`, `versionName=3.2.5`, `targetSdkVersion=36`, `allowBackup=false`, non-debuggable, 0 `datatransport` / PlayCore / billing components).
- **Final signed `v3.2.5` Release APK (`63d0ed89...`) dynamic soak on `SM-A165F` (Android 17 / SDK 37, active Wi-Fi, UID `10364`, completed):**
  - Clean install succeeded, `run-as` rejected as non-debuggable, `MANAGE_EXTERNAL_STORAGE` remained `default`.
  - 30 s steady-state background + foreground soak with active Wi-Fi measured **`dRx = 0 B`, `dTx = 0 B`** (0 packets) in `dumpsys netstats detail` for UID `10364`, **`0` scheduled jobs** for `com.offlinegpt.app.standalone`, **`0` alarms**, and **`0` crashes**.
- **Earlier `v3.2.5` Release candidate (`50b56bf0...`, pre-final UI copy polish) in-place upgrade test on `SM-A165F` (completed):**
  - In-place upgrade from official GitHub `v3.2.4` (`versionCode=222`) to signed `v3.2.5` (`versionCode=223`) via `adb install -r` succeeded without uninstall (`firstInstallTime` preserved, release signature identical) with **`dRx = 0 B`, `dTx = 0 B`** over a 32 s FG/BG/resume soak (`0` jobs, `0` alarms, `0` crashes).
- **Pre-release `qaDebug` automated instrumented tests (completed on `SM-A165F`, UID `10360`):** Automated per-UID `TrafficStats` checks for startup soak, local bundled ML Kit OCR (`dTx = 0 B`, `dRx = 0 B`), storage AppOps, transport policy, and explicit manual GitHub update check.
- **Interactive Release-APK E2E checks (pending manual confirmation on the final published `v3.2.5` APK `63d0ed89...`):** Interactive UI verification with loaded local models (chat history continuity, local inference, URL-in-answer check, custom API endpoint usage, local SD/OCR/Whisper/Supertonic, manual GitHub Update Checker UI, and Privacy & Transparency menu).

---

## 1. Pre-Release Measurements (`qaDebug`, `SM-A165F`, Active Wi-Fi)

Tools used: kernel per-UID byte counters (`TrafficStats.getUidTxBytes` / `getUidRxBytes`), `adb shell dumpsys jobscheduler`, `adb shell dumpsys alarm`, `adb shell appops get`, and `adb logcat`. Using per-UID counters isolates OfflineGPT's traffic unambiguously from Android system services and all other apps.

| Scenario | Method | Observed Result (`qaDebug`, UID `10360`) |
|---|---|---|
| App startup + 10 s idle soak (active Wi-Fi) | `TrafficStats` per-UID delta | `dTx = 0 B`, `dRx = 0 B` |
| Foreground + background soak (12 s FG + 20 s BG + resume) | `dumpsys jobscheduler`, `dumpsys alarm` | `0` scheduled jobs (no `datatransport` job), `0` alarms |
| Local bundled ML Kit OCR + 2 s flush wait | Recognized `'OFFLINEGPT AUDIT 2026'` + `TrafficStats` delta | `dTx = 0 B`, `dRx = 0 B` |
| Standard operation without `MANAGE_EXTERNAL_STORAGE` | `Environment.isExternalStorageManager()` + `appops get` | `false` / `default`; app-private `filesDir` writable |
| Transport policy checks | `NetworkTransportPolicy` on-device test | Public HTTP rejected; public HTTPS & RFC-1918 LAN allowed (`0 B`) |
| Manual GitHub update check | Explicit `GitHubUpdateChecker.checkForUpdate()` | `0 B` prior to call; single HTTPS request (`dTx = 1,555 B`, `dRx = 6,362 B`) on explicit call |

---

## 2. Static Source Verification (Pending Full Release-APK E2E Confirmation)

The following scenarios were verified in source code and unit tests, and remain scheduled for end-to-end confirmation on the final Release APK with real models:

- Local LLM chat generating answers containing `https://` URLs (automatic link previews disabled for local offline answers in `MessageList.kt`).
- Local Stable Diffusion image generation (loopback-only `127.0.0.1` local backend communication).
- Local Whisper voice transcription and Supertonic ONNX TTS after model download.
- Real model downloads over HTTPS with streaming SHA-256 verification (`HfParallelDownloader.kt`).
- Optional web search and custom OpenAI-compatible endpoints (remote HTTPS and local LAN).
- Explicit `MANAGE_EXTERNAL_STORAGE` prompt only when selecting a custom external model folder.

---

## 3. Reproducible Release-APK Verification Plan (ADB)

Anyone with a physical Android device and ADB can reproduce these checks against the published Release APK (`com.offlinegpt.app.standalone`):

### Step 1 — Identify the App UID
```bash
adb shell dumpsys package com.offlinegpt.app.standalone | grep userId=
```
Note the numeric UID (for example `10357`).

### Step 2 — Record Baseline Per-UID Network Stats, Jobs, Alarms, and AppOps
```bash
adb shell dumpsys netstats detail | grep -A 3 "uid=<UID>"
adb shell dumpsys jobscheduler | grep -i offlinegpt
adb shell dumpsys alarm | grep -i offlinegpt
adb shell appops get com.offlinegpt.app.standalone MANAGE_EXTERNAL_STORAGE
```

### Step 3 — Run Offline Scenarios with Active Wi-Fi
1. Cold-start OfflineGPT Standalone and leave it idle for 2 minutes (including 1 minute in the background), then return to the app.
2. Load a local LLM and run a prompt that outputs URLs (e.g., *"List three example HTTPS URLs"*). Verify no link-preview cards are fetched.
3. Run local Stable Diffusion image generation, local OCR, Whisper transcription, and Supertonic TTS (using already-downloaded local models).
4. Re-run Step 2 commands and compare per-UID byte totals, pending jobs, and alarms. Expected result: no unexpected outbound bytes for `<UID>`, no telemetry jobs, and no background alarms.

### Step 4 — Verify Explicit Online Actions
1. Open **About the App → Check for Updates** and tap **Check for updates**. Confirm HTTPS traffic to `api.github.com` occurs only after tapping.
2. Optionally test a model download, web search, or a custom endpoint, and verify traffic occurs only during those actions.

### Step 5 — Verify `MANAGE_EXTERNAL_STORAGE` Behavior
1. Confirm `appops get com.offlinegpt.app.standalone MANAGE_EXTERNAL_STORAGE` stays `default` during normal use.
2. Select a custom external model folder in storage settings and confirm the system All Files Access prompt appears only at that point.
