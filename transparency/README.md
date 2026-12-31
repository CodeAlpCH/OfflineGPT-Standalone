# Selective Source Transparency

OfflineGPT Standalone is a source-closed Android application that publishes its security- and privacy-relevant components, verification tests, behavioral test procedures, and release integrity artifacts for independent inspection.

This transparency program rests on three pillars:

1. **Source Transparency** — Exact, unmodified copies of 18 security- and privacy-relevant source files plus 6 automated verification test suites from the release codebase.
2. **Behavioral Transparency** — Reproducible, per-UID network and runtime verification instructions so anyone can observe what the installed APK does on a physical device ([`BEHAVIORAL_VERIFICATION.md`](BEHAVIORAL_VERIFICATION.md)).
3. **Release Integrity** — Cryptographic SHA-256 checksums and signing-certificate verification instructions for published APKs ([`RELEASE_INTEGRITY.md`](RELEASE_INTEGRITY.md)).

---

## 1. Published Source Files (`transparency/source/`)

The files under [`source/`](source/) are the unmodified inspection snapshot published with `v3.2.5`. No simplified or public-only substitute implementations are used. This snapshot is not refreshed for `v3.2.7`, because the full application source remains local. Independent verification of the published `v3.2.7` APK uses the compiled manifest, signing certificate, and SHA-256 checksum.

| Area | File | Purpose |
|---|---|---|
| Manifest & Permissions | [`AndroidManifest.xml`](source/app/src/main/AndroidManifest.xml) | Declared permissions, `allowBackup="false"`, exported components, and removal of transitive ML Kit `datatransport` telemetry components |
| Transport & Backup XML | [`network_security_config.xml`](source/app/src/main/res/xml/network_security_config.xml) | Cleartext configuration for local LAN AI servers, paired with application-layer enforcement |
| Backup Exclusion | [`data_extraction_rules.xml`](source/app/src/main/res/xml/data_extraction_rules.xml), [`backup_rules.xml`](source/app/src/main/res/xml/backup_rules.xml) | Disables automatic cloud backup and device-to-device transfer across all app data domains |
| Storage & `MANAGE_EXTERNAL_STORAGE` | [`ExternalStorageAccess.kt`](source/app/src/main/java/com/offlinegpt/app/standalone/utils/ExternalStorageAccess.kt), [`ModelStorageManager.kt`](source/app/src/main/java/com/offlinegpt/app/standalone/utils/ModelStorageManager.kt) | App-private default storage, opt-in custom model folder / SD card handling, SAF-to-POSIX path resolution, and non-destructive linked-file tracking |
| Transport Security | [`NetworkTransportPolicy.kt`](source/app/src/main/java/com/offlinegpt/app/standalone/utils/NetworkTransportPolicy.kt) | Enforces HTTPS for public hosts, blocks HTTP downgrade redirects and SSRF redirects, permits cleartext only for verified loopback / RFC-1918 LAN / `.local` hosts |
| Secret Storage | [`DeviceSecretCipher.kt`](source/app/src/main/java/com/offlinegpt/app/standalone/utils/DeviceSecretCipher.kt) | AndroidKeyStore AES-256-GCM encryption for API keys and tokens with lossless legacy migration |
| Custom API Transport & Token Store | [`ApiTokenVault.kt`](source/app/src/main/java/com/offlinegpt/app/standalone/api/ApiTokenVault.kt), [`ApiWireTransport.kt`](source/app/src/main/java/com/offlinegpt/app/standalone/api/ApiWireTransport.kt) | Encrypted API token storage and transport-policy-guarded wire transport |
| Optional Web Search Preferences | [`WebSearchPrefs.kt`](source/app/src/main/java/com/offlinegpt/app/standalone/api/WebSearchPrefs.kt) | Opt-in web search configuration (DDG Lite / BYOK Brave & Tavily) with encrypted API key storage |
| Model Downloads | [`HfParallelDownloader.kt`](source/app/src/main/java/com/offlinegpt/app/standalone/services/HfParallelDownloader.kt) | User-initiated parallel HTTPS model downloads with redirect validation and streaming SHA-256 verification |
| Archive Extraction Safety | [`SdNpuZipExtractor.kt`](source/app/src/main/java/com/offlinegpt/app/standalone/sd/SdNpuZipExtractor.kt) | Zip Slip path-traversal protection when extracting local image-generation model archives |
| Manual Update Checker | [`GitHubUpdateChecker.kt`](source/app/src/main/java/com/offlinegpt/app/standalone/utils/GitHubUpdateChecker.kt) | User-initiated GitHub Releases check over validated HTTPS; no background polling |
| Local Diagnostics & Lifecycle | [`ProcessExitDiagnostics.kt`](source/app/src/main/java/com/offlinegpt/app/standalone/utils/ProcessExitDiagnostics.kt), [`MemoryTrimCoordinator.kt`](source/app/src/main/java/com/offlinegpt/app/standalone/utils/MemoryTrimCoordinator.kt), [`OfflineGPTApp.kt`](source/app/src/main/java/com/offlinegpt/app/standalone/OfflineGPTApp.kt) | On-demand local `ApplicationExitInfo` reader, Android 14+ memory trim handling for idle secondary runtimes, and cold-start state reset |
| Standalone Entitlements | [`ProBillingManager.kt`](source/app/src/main/java/com/offlinegpt/app/standalone/billing/ProBillingManager.kt) | No-op entitlement holder confirming absence of external billing SDKs |

---

## 2. Published Verification Tests (`transparency/tests/`)

The following JVM unit tests and on-device Android instrumented tests from the release codebase are published alongside the source files:

- **JVM Unit Tests:**
  - [`SecurityHardeningTest.kt`](tests/app/src/test/java/com/offlinegpt/app/standalone/utils/SecurityHardeningTest.kt) — transport policy, SSRF/downgrade blocking, secret encryption/migration, Zip Slip protection.
  - [`StabilityHardeningTest.kt`](tests/app/src/test/java/com/offlinegpt/app/standalone/utils/StabilityHardeningTest.kt) — `ProcessExitDiagnostics` classification & safe formatting, Android 14+ `MemoryTrimCoordinator` behavior, Whisper busy guard.
  - [`GitHubUpdateCheckerTest.kt`](tests/app/src/test/java/com/offlinegpt/app/standalone/utils/GitHubUpdateCheckerTest.kt) — semantic version comparison, release JSON parsing, draft filtering, URL sanitization.
- **On-Device Instrumented Tests:**
  - [`SecurityHardeningInstrumentedTest.kt`](tests/app/src/androidTest/java/com/offlinegpt/app/standalone/security/SecurityHardeningInstrumentedTest.kt) — real `AndroidKeyStore` encryption, local bundled ML Kit OCR without `datatransport`, SELinux `/proc/net/tcp` check.
  - [`StabilityHardeningInstrumentedTest.kt`](tests/app/src/androidTest/java/com/offlinegpt/app/standalone/StabilityHardeningInstrumentedTest.kt) — real `ApplicationExitInfo` reading, Coil cache trim, busy guards on physical devices.
  - [`BehavioralTransparencyInstrumentedTest.kt`](tests/app/src/androidTest/java/com/offlinegpt/app/standalone/BehavioralTransparencyInstrumentedTest.kt) — per-UID `TrafficStats` verification across startup soak, local OCR, storage AppOps, transport policy, and explicit manual update check.

---

## 3. Permissions & Licensing

- **Permissions:** See [`PERMISSIONS.md`](PERMISSIONS.md) for a complete explanation of all declared Android permissions, including **`MANAGE_EXTERNAL_STORAGE` (All Files Access)** and every intended use of `INTERNET`.
- **License:** All files under `transparency/source/` and `transparency/tests/` are **Source-Available (Inspection Only)** under [`LICENSE_TRANSPARENCY.md`](LICENSE_TRANSPARENCY.md). They are provided for independent security and privacy inspection and are **not** open-source licensed for reuse or redistribution.

---

## 4. Scope, Limitations & Residual Risks

Transparency is only credible when its boundaries are stated clearly:

- **Not full open source / not reproducible builds:** Because the full application source code and build pipeline are not public, publishing selected source files alone does not cryptographically prove that a distributed APK was compiled exclusively from those files. Independent runtime inspection of the published Release APK (network monitoring per UID, manifest inspection via `apkanalyzer` / `aapt2`, and signing-certificate verification) remains essential.
- **Prebuilt native libraries and bundled runtimes:** OfflineGPT Standalone ships prebuilt native components for local inference and tools (including llama.cpp, LiteRT-LM, MNN, Whisper, Supertonic ONNX, prebuilt `libstable_diffusion_core.so`, and Chaquopy Python packages). Prebuilt binaries carry their own upstream vulnerability surface and are updated on a best-effort basis.
- **Local-only storage model:** Chats and local workspace files rely on Android's application sandbox and File-Based Encryption (FBE) rather than an additional app-level passphrase. API keys and gateway tokens are additionally encrypted via `AndroidKeyStore` (`DeviceSecretCipher.kt`).
- **Verification status:** Static checks (package name, version, signature, 16 KB alignment, compiled manifest, SHA-256) were completed on the final signed `v3.2.7` Release APK (`6e9880a3...`). The last published dynamic soak remains the `v3.2.5` measurement recorded in [`BEHAVIORAL_VERIFICATION.md`](BEHAVIORAL_VERIFICATION.md). Remaining interactive end-to-end checks are explicitly tracked as pending in that document.
