# Sinatura for iOS

Native SwiftUI app (iOS 17+, iPhone and iPad) with the same features as the Android app:
sign PDFs with a visible PAdES signature, optional trusted timestamp and long-term validation,
check the signatures in a PDF, and save, overwrite or share the result. English, Spanish and Galician.

```
ios/
  Sinatura/                 Xcode project (open Sinatura.xcodeproj)
    Sinatura/               app sources (SwiftUI), strings, icon, privacy manifest
    Info.plist              document types (PDF, .p12), network exception for timestamp/OCSP/CRL
    project.yml             XcodeGen fallback for the project file
  SinaturaCore/             Swift package: PDF reading/writing, CMS/PAdES, timestamps, LTV, verifier
  samples/                  a PDF to sign and two signed PDFs to check
  tools/                    generators (strings, project file, icon) and a Simulator helper
```

## Run it in the Simulator

You need a Mac with **Xcode 16 or newer** (free from the App Store). No Apple Developer account
is needed for the Simulator.

1. Open `ios/Sinatura/Sinatura.xcodeproj` in Xcode. It resolves the local `SinaturaCore`
   package by itself (no internet needed).
2. At the top of the window pick the **Sinatura** scheme and a simulator, e.g. **iPhone 16**.
3. Press **⌘R**. The app starts on the welcome screen.
4. Put a PDF and a certificate into the Simulator's Files app. From the repository root, with the
   Simulator running:

   ```sh
   ios/tools/sim-add-files.sh docs/play-review/test-signer.p12 ios/samples/*.pdf
   ```

   (Or open **Files** in the Simulator once first if it says so.)
5. In Sinatura: **Import certificate** → *On My iPhone* → `test-signer.p12`, password `test1234`.
6. **Open PDF** → `sample.pdf`. Drag the stamp, resize it with the round handle, pick a colour,
   then **Sign document**. Share, **Save as…**, or **Overwrite**.
7. **Check a PDF's signatures** → `signed-lta.pdf` or `two-signatures.pdf` to see the verifier.
   The test certificates are not issued by a trusted authority, so they show *Trust unknown*:
   intact, but not trusted. A real certificate (FNMT, DNIe, Camerfirma…) shows *Valid*.

Settings worth knowing:
- Change the Simulator language in the scheme (**Product › Scheme › Edit Scheme › Run › Options ›
  App Language**: Spanish or Galician) to check the translations.
- The trusted timestamp uses DigiCert's free service and needs internet; turn it off to sign offline.

## Run it on an iPhone

In the project settings, **Signing & Capabilities**, choose your team (a free Apple ID works for
your own device for 7 days). Then pick the phone as the run destination and press ⌘R.

## Why certificates are imported into the app

iOS does not let apps use certificates installed in Settings › VPN & Device Management. So the
user imports their `.p12` / `.pfx` once (from Files, Mail, AirDrop, or "Open in Sinatura"). The
key goes into the app's own keychain, marked *this device only*, and is used only through the
Security framework (`SecKeyCreateSignature`); it is never exported.

## Tests

The signing core is plain Swift and is tested on Linux and macOS (needs `openssl` on the PATH,
used as the test key store and test timestamp authority):

```sh
cd ios/SinaturaCore && swift test
```

19 tests cover parsing (classic and compressed cross-reference tables, object streams, rotated
pages, damaged files), signing with RSA and EC keys, second signatures, timestamps, LTV, tamper
detection and the verifier. The PDFs they produce are also checked with the EU DSS validator from
the Android tests:

```sh
SINATURA_IOS_OUT=/tmp/sinatura-out ./gradlew :signing-core:testDebugUnitTest --tests app.pdfsigner.core.IosInteropTest
```

Result on 2026-11-30: every signature intact and valid; the B-LTA file is TOTAL_PASSED offline,
and the others only lack revocation data (expected without LTV), exactly like the Android output.

## Differences from Android

- The stamp uses the PDF standard font Helvetica (no font embedding) instead of Inter, so names
  are limited to Western European characters; others print as "?".
- Certificates are imported into the app instead of being picked from the system store.

## Before the App Store

- An Apple Developer Program membership (99 €/year) is needed to publish.
- App Store Connect needs the privacy policy URL (<https://sites.google.com/view/sinatura-privacy-policy/inicio>, same as Play),
  screenshots, and the export compliance answer (the app uses only standard encryption for
  signatures: `ITSAppUsesNonExemptEncryption` is already set to NO).
- App Review may ask why `NSAllowsArbitraryLoads` is on: timestamp, OCSP and CRL services of
  certificate authorities are plain HTTP and their answers are signed, and no user data is sent.
