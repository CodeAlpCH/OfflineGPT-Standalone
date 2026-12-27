# OfflineGPT Standalone

**Max Offline. Max Efficiency.**  
*Your AI. Your device. Your data.*

## [⬇ Download OfflineGPT (SA) – Latest Version](https://github.com/CodeAlpCH/OfflineGPT-Standalone/releases/latest)

## Screenshots

<p align="center">
  <img width="220" alt="02 - Stay Organized" src="https://github.com/user-attachments/assets/73d6df52-43d6-492f-af32-d53864e38056" />
  <img width="220" alt="03 - Run AI on Device" src="https://github.com/user-attachments/assets/e4a3407c-8c8a-4d86-8ba4-d28019f44137" />
  <img width="220" alt="04 - Generate Images Locally" src="https://github.com/user-attachments/assets/a0702f41-6a3d-48ef-a017-7494d3fd6ccb" />
<img width="220" alt="08 - Make It Yours" src="https://github.com/user-attachments/assets/5b93d449-beec-434b-95ff-90ad15175149" />
</p>

OfflineGPT Standalone is an independent, local-first Android AI application built to run directly on your device—with no Google Play Store requirement, no account, and no subscriptions.

## Highlights

- **Local-first AI architecture** — Language models, image generation (including Snapdragon NPU support), speech recognition, text-to-speech, OCR, and document processing run directly on your device.
- **Efficient memory & stability** — Refined resource management, improved background memory handling, and local on-device exit diagnostics.
- **Full control over models & storage** — Store models in app-private storage by default, or use a custom folder or SD card when needed.
- **Optional online capabilities** — User-initiated model downloads, optional web search (DuckDuckGo Lite, Brave, Tavily, or AnySearch), custom OpenAI-compatible API endpoints (including local LAN servers), and an optional manual GitHub update checker.
- **Code Lab with integrated Python** — Run and test local Python scripts offline.
- **Independent & free to use** — No account required, no subscriptions, and installable alongside the Google Play edition.

## Installation

1. Open the download link above.
2. Download the APK under **Assets** (`OfflineGPT-SA-v3.2.6.apk`).
3. Install the APK on your Android device.
4. Open **OfflineGPT (SA)**.

OfflineGPT (SA) can be installed alongside the original OfflineGPT app.

## Selective Source Transparency

*Privacy you can inspect. Transparency you can verify.*

OfflineGPT Standalone is **not** a fully open-source application. Instead, it publishes selected security- and privacy-relevant source files, verification tests, behavioral test procedures, and release integrity artifacts for independent review ([`transparency/`](transparency/README.md)).

| **18** Source code files | **6** Verification test suites |
|---|---|
| Unmodified `v3.2.5` inspection snapshot in [`transparency/source/`](transparency/source/) | Automated JVM & on-device Android tests in [`transparency/tests/`](transparency/tests/) |

The program is built on three pillars:

- **Source Transparency** — 18 selected original source files from the `v3.2.5` inspection snapshot, covering manifest permissions, storage handling, backup rules, transport policy, AndroidKeyStore secret encryption, token/search preferences, model download integrity, Zip Slip protection, manual update checking, memory trim handling, and local diagnostics. Published under an inspection-only license ([`LICENSE_TRANSPARENCY.md`](transparency/LICENSE_TRANSPARENCY.md)). The snapshot is not refreshed for `v3.2.6`; verify the published APK with the compiled manifest, signature, and checksum.
- **Behavioral Transparency** — 6 publicly inspectable test suites ([`transparency/tests/`](transparency/tests/)), documented verification results, and reproducible ADB verification instructions for per-UID network, job, alarm, and permission checks ([`BEHAVIORAL_VERIFICATION.md`](transparency/BEHAVIORAL_VERIFICATION.md)).
- **Release Integrity** — SHA-256 checksums ([`checksums/`](checksums/)), signing-certificate fingerprints, and `apksigner` / manifest inspection steps to verify official downloads before installation ([`RELEASE_INTEGRITY.md`](transparency/RELEASE_INTEGRITY.md)).

## Permissions & `MANAGE_EXTERNAL_STORAGE`

Normal operation of OfflineGPT Standalone does **not** require `MANAGE_EXTERNAL_STORAGE` (All Files Access). By default, all chats, settings, and downloaded models remain inside Android's app-private storage.

`MANAGE_EXTERNAL_STORAGE` is strictly **optional** and is only requested if you choose to store AI models in a **custom external folder or on an SD card**. On-device inference engines (`llama.cpp`, LiteRT-LM, MNN, Whisper, ONNX Runtime, Stable Diffusion) load multi-gigabyte model files via direct POSIX paths (`fopen` / `mmap`), which Android's Storage Access Framework cannot provide without duplicating entire models into app-private storage. You can revoke this permission at any time in Android system settings.

- Full permission breakdown (including all uses of `INTERNET`): [`transparency/PERMISSIONS.md`](transparency/PERMISSIONS.md)
- Inspectable storage implementation: [`ExternalStorageAccess.kt`](transparency/source/app/src/main/java/com/offlinegpt/app/standalone/utils/ExternalStorageAccess.kt) · [`ModelStorageManager.kt`](transparency/source/app/src/main/java/com/offlinegpt/app/standalone/utils/ModelStorageManager.kt)

## Download Verification (Optional)

SHA-256 checksums for official releases are published in [`checksums/`](checksums/). Step-by-step checksum, signing-certificate, and manifest verification instructions are available in [`transparency/RELEASE_INTEGRITY.md`](transparency/RELEASE_INTEGRITY.md).

## Support Development

OfflineGPT (SA) is free to use. If you enjoy the app and would like to support its continued development:

[Support OfflineGPT on Ko-fi](https://ko-fi.com/offlinegpt)

---

Developed by **CodeAlp**.

This repository provides official APK releases and selected security- and privacy-relevant source files for independent inspection. The full application source code is not publicly available.
