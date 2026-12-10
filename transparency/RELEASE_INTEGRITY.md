# Release Integrity

Every official APK published in this repository can be verified locally before installation using three independent checks: **SHA-256 file integrity**, **Android APK signing-certificate verification**, and **compiled manifest inspection**.

---

## Official Signing Certificate Fingerprint

All official OfflineGPT Standalone releases (verified identical across `v3.2.4` and `v3.2.5`) are signed with the same RSA 2048-bit release certificate (APK Signature Scheme v2):

- **Signer #1 Certificate SHA-256:** `d6103f4332d4de395bb62a624a81f1c73a2f1838417852c29f92f358200c7485`
- **Signer #1 Certificate SHA-1:** `5d8f92547c83b5be118739a031f7e0663eaa22dc`

---

## Release Checksums

- **`OfflineGPT-SA-v3.2.5.apk`** (`versionCode 223`, `203,095,444` bytes, 16 KB page-aligned):
  - SHA-256: `63d0ed89ec62d7875db0f1bc03bef921bba3d74653741319695d281c4859f421`
  - Checksum file: [`checksums/OfflineGPT-SA-v3.2.5.apk.sha256`](../checksums/OfflineGPT-SA-v3.2.5.apk.sha256)
- **`OfflineGPT-SA-v3.2.4.apk`** (`versionCode 222`):
  - Checksum file: [`checksums/OfflineGPT-SA-v3.2.4.apk.sha256`](../checksums/OfflineGPT-SA-v3.2.4.apk.sha256)

---

## 1. Verify the APK SHA-256 Checksum

### Linux / macOS
```bash
sha256sum OfflineGPT-SA-v3.2.5.apk
```

### Windows (PowerShell)
```powershell
Get-FileHash -Algorithm SHA256 .\OfflineGPT-SA-v3.2.5.apk
```

Compare the computed hash against the corresponding `.sha256` file in [`checksums/`](../checksums/). Both values must match identically.

---

## 2. Verify the APK Signing Certificate (`apksigner`)

Checking the APK signature confirms that an update was signed by the same release key as previous versions and has not been modified after signing:

```bash
apksigner verify --verbose --print-certs OfflineGPT-SA-v3.2.5.apk
```

Verify that:
1. `Verifies` succeeds for APK Signature Scheme v2.
2. The `Signer #1 certificate SHA-256 digest` matches `d6103f4332d4de395bb62a624a81f1c73a2f1838417852c29f92f358200c7485`.

---

## 3. Inspect the Published Manifest Independently

You can inspect the actual permissions, exported components, `allowBackup="false"`, and absence of `datatransport` components embedded in any downloaded Release APK using Android's `aapt2` or `apkanalyzer`:

```bash
aapt2 dump permissions OfflineGPT-SA-v3.2.5.apk
apkanalyzer manifest print OfflineGPT-SA-v3.2.5.apk
```

Compare the output directly against [`transparency/source/app/src/main/AndroidManifest.xml`](source/app/src/main/AndroidManifest.xml).
