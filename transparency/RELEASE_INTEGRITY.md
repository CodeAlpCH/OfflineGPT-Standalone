# Release Integrity

Every official APK published in this repository can be verified locally before installation using three independent checks: **SHA-256 file integrity**, **Android APK signing-certificate verification**, and **compiled manifest inspection**.

---

## Official Signing Certificate Fingerprint

All official OfflineGPT Standalone releases (verified identical across `v3.2.4`, `v3.2.5`, `v3.2.6`, and `v3.2.7`) are signed with the same RSA 2048-bit release certificate (APK Signature Scheme v2):

- **Signer #1 Certificate SHA-256:** `d6103f4332d4de395bb62a624a81f1c73a2f1838417852c29f92f358200c7485`
- **Signer #1 Certificate SHA-1:** `5d8f92547c83b5be118739a031f7e0663eaa22dc`

The same certificate is required for in-place updates. An APK signed with a different certificate cannot replace an existing Standalone installation.

---

## Release Checksums

- **`OfflineGPT-SA-v3.2.7.apk`** (`versionCode 225`, `versionName 3.2.7`, `198,844,596` bytes, 16 KB page-aligned):
  - SHA-256: `6e9880a313fab71f736028235dc3839a325e1a355a92d50d20c172064cf94606`
  - Checksum file: [`checksums/OfflineGPT-SA-v3.2.7.apk.sha256`](../checksums/OfflineGPT-SA-v3.2.7.apk.sha256)
- **`OfflineGPT-SA-v3.2.6.apk`** (`versionCode 224`, `versionName 3.2.6`, `198,919,632` bytes, 16 KB page-aligned):
  - SHA-256: `065768472fd2df15f9ec5385b56a05923cd4d1ccb722e27b3af3c3353a89b20e`
  - Checksum file: [`checksums/OfflineGPT-SA-v3.2.6.apk.sha256`](../checksums/OfflineGPT-SA-v3.2.6.apk.sha256)
- **`OfflineGPT-SA-v3.2.5.apk`** (`versionCode 223`, `203,095,444` bytes, 16 KB page-aligned):
  - SHA-256: `63d0ed89ec62d7875db0f1bc03bef921bba3d74653741319695d281c4859f421`
  - Checksum file: [`checksums/OfflineGPT-SA-v3.2.5.apk.sha256`](../checksums/OfflineGPT-SA-v3.2.5.apk.sha256)
- **`OfflineGPT-SA-v3.2.4.apk`** (`versionCode 222`):
  - Checksum file: [`checksums/OfflineGPT-SA-v3.2.4.apk.sha256`](../checksums/OfflineGPT-SA-v3.2.4.apk.sha256)

The current release hash is also recorded in [`checksums/app-release.apk.sha256`](../checksums/app-release.apk.sha256). Always compare against the published asset name `OfflineGPT-SA-v3.2.7.apk`.

---

## 1. Verify the APK SHA-256 Checksum

### Linux / macOS
```bash
sha256sum OfflineGPT-SA-v3.2.7.apk
```

### Windows (PowerShell)
```powershell
Get-FileHash -Algorithm SHA256 .\OfflineGPT-SA-v3.2.7.apk
```

Compare the computed hash against the corresponding `.sha256` file in [`checksums/`](../checksums/). Both values must match identically.

---

## 2. Verify the APK Signing Certificate (`apksigner`)

Checking the APK signature confirms that an update was signed by the same release key as previous versions and has not been modified after signing:

```bash
apksigner verify --verbose --print-certs OfflineGPT-SA-v3.2.7.apk
```

Verify that:
1. `Verifies` succeeds for APK Signature Scheme v2.
2. The `Signer #1 certificate SHA-256 digest` matches `d6103f4332d4de395bb62a624a81f1c73a2f1838417852c29f92f358200c7485`.

---

## 3. Inspect the Published Manifest Independently

You can inspect the actual package name, version, permissions, exported components, `allowBackup="false"`, and absence of `datatransport` components embedded in any downloaded Release APK using Android's `aapt2` or `apkanalyzer`:

```bash
aapt2 dump badging OfflineGPT-SA-v3.2.7.apk
aapt2 dump permissions OfflineGPT-SA-v3.2.7.apk
apkanalyzer manifest print OfflineGPT-SA-v3.2.7.apk
```

Confirm at least:
- package `com.offlinegpt.app.standalone`
- `versionName` `3.2.7`
- `versionCode` `225`
- `allowBackup="false"`
- the APK is not debuggable

The files under [`transparency/source/`](source/) are the inspection snapshot published with `v3.2.5`. They are not refreshed in this release because the full application source remains local. For `v3.2.7`, treat the compiled APK manifest as the authoritative permission and component list.
