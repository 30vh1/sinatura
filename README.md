<p align="center">
  <img src="fastlane/metadata/android/en-US/images/icon.png" width="112" alt="Sinatura icon">
</p>

<h1 align="center">Sinatura</h1>

<p align="center">
  Sign PDFs with your own digital certificate, and check the signatures in any PDF.<br>
  Android · iOS · macOS · Windows · Linux
</p>

<p align="center">
  <a href="../../releases/latest"><b>Download</b></a> ·
  <a href="#how-it-works">How it works</a> ·
  <a href="#build-it-yourself">Build</a> ·
  <a href="CHANGELOG.md">Changelog</a>
</p>

<p align="center">
  <img src="docs/screenshots/desktop-place.png" width="820" alt="Placing a signature on a PDF in the desktop app">
</p>

## What it does

- **Real digital signatures.** Sinatura writes PAdES signatures, the European standard for PDF. Adobe Acrobat and the EU validators can check them, and any later change to the document shows.
- **Your own certificate.** It uses the certificates installed on the device, or a `.p12` / `.pfx` file.
- **Place it where you want.** Pick the page, drag the signature into position, resize it and choose its colour. On desktop you can also leave out the tick icon or the outline.
- **Proof that lasts.** Optionally add a trusted timestamp and long-term validation data, so the signature can still be checked years from now.
- **Several signatures.** Sign a document that is already signed; the earlier signatures stay valid.
- **Checks signatures.** See who signed a PDF, when, and whether it changed afterwards.
- **Private.** Documents and keys never leave the device. There is no account, no ads and no tracking.
- **English, Spanish and Galician**, in light and dark mode.

## How it works

| 1. Open a PDF | 2. Place the signature | 3. Sign and save | 4. Check signatures |
|:---:|:---:|:---:|:---:|
| <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3-welcome.png" width="200" alt="Welcome screen"> | <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1-place.png" width="200" alt="Dragging and resizing the signature on the page"> | <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2-signed.png" width="200" alt="Document signed"> | <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/5-verify.png" width="200" alt="List of valid signatures"> |
| Open it in the app, or use *Open with* from email or your files. | Drag the box to move it and its round handle to resize it. Zoom in for precision. | Save a copy, overwrite the original or share it. | See each signer, the time, and whether the document is intact. |

The desktop app keeps the document in view while you sign it or check its signatures. Drag the signature anywhere, even onto another page; it lines up with the margins and the middle of the page. Zoom by pinching on the trackpad, or with Ctrl (⌘ on a Mac) and the mouse wheel:

| Start | Signed | Signatures |
|:---:|:---:|:---:|
| <img src="docs/screenshots/desktop-welcome.png" width="270" alt="Desktop start screen, with a place to drop a PDF"> | <img src="docs/screenshots/desktop-signed.png" width="270" alt="Desktop app after signing"> | <img src="docs/screenshots/desktop-verify.png" width="270" alt="Signatures listed next to the document in the desktop app"> |

### Where your certificate comes from

| System | Certificates it can use |
|---|---|
| Android | Those installed on the phone, through Android's keystore. A `.p12` / `.pfx` can be imported from the app. |
| iOS | A `.p12` / `.pfx` imported into the app's own keychain. iOS doesn't let apps use the ones installed in Settings. |
| macOS | The login keychain, or a `.p12` / `.pfx` file. |
| Windows | The personal certificate store, including smart cards with a Windows driver, or a `.p12` / `.pfx` file. |
| Linux | The Firefox, Chrome and Chromium certificate databases, or a `.p12` / `.pfx` file. |

### What goes over the internet

Only two optional things, and only while signing. Both can be turned off, and signing then works offline.

- **Trusted timestamp:** sends a hash of the signature to DigiCert's timestamp service, never the document.
- **Long-term validation:** downloads the certificate's status from the authority that issued it, and adds a second timestamp for the signed file.

See the full [privacy policy](https://sites.google.com/view/sinatura-privacy-policy/inicio).

## Install

Get the file for your system from the [latest release](../../releases/latest).

| System | File | First start |
|---|---|---|
| macOS 11 or later, Apple silicon | `Sinatura-<version>-mac-apple-silicon.zip` | Open it once, then *System Settings > Privacy & Security > Open Anyway*. |
| macOS 11 or later, Intel | `Sinatura-<version>-mac-intel.zip` | Same as above. |
| Windows, 64-bit | `Sinatura-<version>-windows-setup.exe` | In SmartScreen, *More info > Run anyway*. |
| Linux, 64-bit | `Sinatura-<version>-linux-x86_64.AppImage` | Run `chmod +x` on it, then open it. |

The extra step on macOS and Windows is there because the desktop downloads aren't signed with a paid developer certificate. There is no Android or iOS download yet: build them [with Gradle](#android) and [with Xcode](#ios).

## Build it yourself

```sh
git clone https://github.com/30vh1/sinatura.git
cd sinatura
```

| To build | You need |
|---|---|
| Android | JDK 17 or later, and the Android SDK with platform 36 |
| iOS | A Mac with Xcode 16 or later |
| Desktop, to run it | JDK 17 or later |
| Desktop, to make the downloads | A 64-bit Intel/AMD Linux machine and a few packages, listed below |

The Gradle wrapper (`./gradlew`, or `gradlew.bat` on Windows) downloads the right Gradle by itself.

### Android

Install [Android Studio](https://developer.android.com/studio) and open the repository folder, or set `ANDROID_HOME` to your SDK and use the command line:

```sh
./gradlew :android:assembleDebug     # android/build/outputs/apk/debug/android-debug.apk
./gradlew :android:installDebug      # install it on a connected phone or emulator
./gradlew :android:bundleRelease     # android/build/outputs/bundle/release/android-release.aab
```

A release build is signed with the debug key unless you set up an upload key. [Publishing on Google Play](docs/publishing-google-play.md) explains that and the rest of the release.

### iOS

1. Open `ios/Sinatura/Sinatura.xcodeproj` in Xcode.
2. Choose the **Sinatura** scheme and a simulator.
3. Press **⌘R**.

To run it on your own iPhone, first pick your team under *Signing & Capabilities*. The [iOS guide](ios/README.md) covers that, and how to put sample files in the simulator.

### macOS, Windows and Linux

On any of the three, this starts the app from the source code:

```sh
./gradlew :desktop:run
```

The downloads for all three systems are made together on Linux:

```sh
sudo apt install curl unzip zip nodejs npm librsvg2-bin imagemagick icnsutils nsis
desktop/packaging/package.sh              # all of them, in desktop/build/downloads
```

To make just one, add its name:

| System | Command |
|---|---|
| macOS, Apple silicon | `desktop/packaging/package.sh mac-arm64` |
| macOS, Intel | `desktop/packaging/package.sh mac-x64` |
| Windows | `desktop/packaging/package.sh windows` |
| Linux | `desktop/packaging/package.sh linux` |

The [desktop guide](desktop/README.md) explains how it shares code with the Android app.

### Tests

```sh
./gradlew :signing-core:testDebugUnitTest    # signs PDFs and checks them with the EU's DSS validator
./gradlew :android:testDebugUnitTest         # draws the Android screens to android/build/screenshots
./gradlew :desktop:test                      # the same signing tests and screens, on desktop
cd ios/SinaturaCore && swift test            # the iOS signing core, on macOS or Linux (needs openssl)
```

### Try it without a certificate of your own

Import [`docs/play-review/test-signer.p12`](docs/play-review/test-signer.p12), password `test1234`. It is a throwaway test certificate, so its signatures show as intact but not trusted.

## How the code is organised

```
android/        Android app (Kotlin, Jetpack Compose)
signing-core/   signing and checking for Android and desktop (Kotlin)
desktop/        macOS, Windows and Linux app (Kotlin, Compose Multiplatform)
ios/            iOS app (SwiftUI) and its own signing core (Swift)
fastlane/       Google Play texts, graphics and screenshots
docs/           publishing guide, screenshots and the test certificate
```

Android and desktop share the signing core and most translations; the desktop app has its own interface. iOS has its own signing core in Swift, and its output is checked with the same EU validator.

Built on [PdfBox-Android](https://github.com/TomRoush/PdfBox-Android), [Apache PDFBox](https://pdfbox.apache.org/), [Bouncy Castle](https://www.bouncycastle.org/) and the [Inter](https://rsms.me/inter/) typeface.
