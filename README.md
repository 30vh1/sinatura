# Sinatura

Sinatura (package `dev.aiazo.sinatura`) is a free, simple app to sign PDFs with certificates installed on the device and to verify existing
signatures. Android first (Kotlin), iOS later (Swift). Open-source libraries only.

## Status: step 1 (signing spike)

- `signing-core/`: Android library that adds a visible **PAdES** signature as an incremental update.
  - PDF handling: [PdfBox-Android](https://github.com/TomRoush/PdfBox-Android) (Apache 2.0)
  - CMS/CAdES and timestamps: [Bouncy Castle](https://www.bouncycastle.org/) (MIT-style)
  - Profiles: PAdES B-B, and B-T when a timestamp server (RFC 3161) is given. LTV (B-LT/B-LTA) is step 3.
  - Appearance font: Inter (SIL Open Font License, see `assets/fonts/Inter-LICENSE.txt`).
- `app/`: minimal Compose app. Open PDF, pick a device certificate (Android KeyChain), sign page 1
  at a fixed position, then *Save as…* or *Overwrite*. Placement/resize UI and sharing come in step 2.

## Build

Needs JDK 17+ and the Android SDK (platform 36).

```
./gradlew :signing-core:testDebugUnitTest   # signs PDFs and validates them with EU DSS
./gradlew :app:assembleDebug                # app/build/outputs/apk/debug/app-debug.apk
```

The unit tests use a throwaway test PKI and an in-process timestamp authority, then check the
output with the European Commission's DSS validator (test dependency only, not shipped).
Signed sample PDFs are written to `signing-core/build/test-output/`.

## Trying it on a phone

1. Install a certificate with its private key: copy a `.p12`/`.pfx` to the phone, then
   Settings > Security > Encryption & credentials > Install a certificate > VPN & app user certificate.
2. Install the debug APK, open a PDF, choose the certificate, sign, save.
3. Or pick **PDF Signer** from *Open with* / *Share* on any PDF (file manager, mail, browser
   downloads): the app opens straight into signature placement. PDFs received this way are
   usually read-only, so *Overwrite* is hidden and you save a copy or share it instead.
See PUBLISHING.md for the Google Play release.

## Desktop (macOS, Windows, Linux)

See [desktop/README.md](desktop/README.md). It shares the signing core, screens and translations with the Android app.
