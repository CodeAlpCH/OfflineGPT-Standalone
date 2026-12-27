# Android Permissions

This document explains the Android permissions declared in [`AndroidManifest.xml`](source/app/src/main/AndroidManifest.xml), why each permission exists, and when it is used.

---

## **`MANAGE_EXTERNAL_STORAGE` (All Files Access)**

**`MANAGE_EXTERNAL_STORAGE` (All Files Access) is optional and is NOT required for normal use of OfflineGPT Standalone.**

- **Standard operation without this permission:** By default, OfflineGPT Standalone stores all chats, settings, and downloaded AI models inside its Android app-private storage (`filesDir` / app-specific external directory). Normal chatting, local LLM inference, image generation, OCR, speech recognition, and TTS work without granting All Files Access.
- **When it is requested:** The app requests **`MANAGE_EXTERNAL_STORAGE`** exclusively when you explicitly choose a **custom external model storage folder** (for example, a user-chosen folder on internal shared storage or an SD card) in storage settings.
- **Why direct file paths are required:** Native on-device inference engines (`llama.cpp`, LiteRT-LM, MNN, Whisper, ONNX Runtime, Stable Diffusion) load multi-gigabyte model files via POSIX file paths (`fopen` / `mmap`). Android's Storage Access Framework (`content://` URIs) does not provide direct POSIX paths suitable for memory-mapped multi-GB model loading without copying entire models into app-private storage.
- **Broad access scope granted by Android:** When you grant **`MANAGE_EXTERNAL_STORAGE`** in Android system settings, Android technically grants the app read and write access to all shared storage files on the device (not only your chosen model folder). OfflineGPT Standalone only accesses the model folder you select and user-initiated import/export files, but you should only grant this permission if you specifically want to store models in a custom external folder or on an SD card. You can revoke it at any time in Android system settings.
- **Inspectable implementation:** See [`ExternalStorageAccess.kt`](source/app/src/main/java/com/offlinegpt/app/standalone/utils/ExternalStorageAccess.kt) and [`ModelStorageManager.kt`](source/app/src/main/java/com/offlinegpt/app/standalone/utils/ModelStorageManager.kt).

---

## `INTERNET`

Android grants `INTERNET` at install time. OfflineGPT Standalone does **not** use `INTERNET` for analytics, crash reporting, advertising, account sync, or background telemetry.

All intended network uses are explicitly user-initiated:

1. **Model downloads:** Downloading user-selected LLM, image-generation, Whisper, or Supertonic TTS model files (primarily from Hugging Face over validated HTTPS with streaming SHA-256 verification where available).
2. **Optional web search:** Sending queries to the user-selected search backend (DuckDuckGo Lite, or BYOK Brave / Tavily / AnySearch) only when web search is enabled for a prompt.
3. **Optional custom API endpoints:** Connecting to user-configured OpenAI-compatible servers (remote HTTPS endpoints or local LAN servers such as Ollama / LM Studio on loopback / RFC-1918 / `.local` addresses).
4. **Optional link previews on online answers:** Fetching page metadata only for online-generated answers (disabled for purely local offline answers).
5. **Manual GitHub update check:** Querying the public GitHub Releases API (`https://api.github.com/repos/CodeAlpCH/OfflineGPT-Standalone/releases/latest`) exclusively when the user taps **Check for Updates** in the app menu.
6. **External links opened by user tap:** Opening documentation, privacy, Ko-fi, or GitHub release links in the device browser only when tapped by the user.

Transport enforcement is centralized in [`NetworkTransportPolicy.kt`](source/app/src/main/java/com/offlinegpt/app/standalone/utils/NetworkTransportPolicy.kt): public internet hosts must use HTTPS (HTTP downgrades and SSRF redirects are blocked), while cleartext HTTP is allowed only for verified loopback, RFC-1918 private LAN, and `.local` hosts.

---

## Other Declared Permissions

| Permission | Scope & Usage |
|---|---|
| `RECORD_AUDIO` | Requested only when using local Whisper voice input. Audio is transcribed locally on-device. |
| `CAMERA` | Requested only when taking a photo for local vision/OCR input. |
| `POST_NOTIFICATIONS` | Optional runtime permission (Android 13+) for progress notifications during long-running model downloads or active generation. |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_DATA_SYNC` / `FOREGROUND_SERVICE_SPECIAL_USE` | Keeps user-initiated model downloads, active Stable Diffusion image generation, active API generation, or active local on-device generation alive while switching apps. Not used for background polling. |
| `WAKE_LOCK` | Prevents the CPU from sleeping mid-download or mid-generation while a user-initiated task is running. |
| `ACCESS_NETWORK_STATE` | Merged transitively by AndroidX runtime libraries to read local connectivity state (does not transmit data). |
| `READ_EXTERNAL_STORAGE` / `WRITE_EXTERNAL_STORAGE` (`maxSdkVersion="29"`) | Legacy storage compatibility on Android 10 and older only; not requested on Android 11+. |
