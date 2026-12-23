# Sinatura for desktop

The Android app for macOS, Windows and Linux: Kotlin and Compose Multiplatform on a bundled Java runtime.

## How it shares code with Android

`build.gradle.kts` copies the signing core and the UI files listed in `sharedSources` from the
Android modules into the build directory, swapping a few names (`com.tom_roush.pdfbox` becomes
Apache PDFBox 3, Android resources become the stand-ins in `platform/`). Edit the originals, not
the copies. The Android signing tests run against the desktop build too.

Only on desktop:

- `desktop/AppController.kt`: state and side effects (Android's is `MainActivity`)
- `desktop/Certificates.kt`: installed certificates, see below
- `ui/DesktopScreen.kt`, `ui/AppDialogs.kt`: the wide-window layout and its dialogs
- `src/main/strings`: wording that differs from the phone app (English, Spanish, Galician)

## Where certificates come from

| System  | Source |
|---------|--------|
| macOS   | The login keychain. macOS asks for permission when a key is used. Keys marked as not exportable can't be used. |
| Windows | The personal certificate store, including smart cards with a Windows driver. |
| Linux   | Chrome/Chromium and Firefox databases (needs the system's NSS library, `libnss3`). Databases with a master password aren't read. |
| All     | A `.p12`/`.pfx` file. The app remembers where the file is, never its password. |

## Commands

```
./gradlew :desktop:run                 # start the app
./gradlew :desktop:test                # tests; screens are drawn to desktop/build/screenshots
desktop/packaging/package.sh           # all downloads, in desktop/build/downloads (Linux x64 only)
desktop/packaging/package.sh linux     # just one: linux, windows, mac-arm64 or mac-x64
```

The version is `appVersion` in `build.gradle.kts`.

## Signing the downloads

They aren't signed by a known developer, so the first start needs an extra step:

- **macOS**: open it once, then System Settings > Privacy & Security > *Open Anyway*. Removing this
  needs an Apple Developer ID certificate and notarization.
- **Windows**: SmartScreen > *More info* > *Run anyway*. Removing this needs a code-signing certificate.
