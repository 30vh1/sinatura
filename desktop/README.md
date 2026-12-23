# Sinatura for desktop

Sinatura for macOS, Windows and Linux, with the Android app's signing core and its own interface: Kotlin and Compose Multiplatform on a bundled Java runtime.

## How it shares code with Android

`build.gradle.kts` copies the signing core and the UI files (theme, icons, stamp preview, signature checks) listed in `sharedSources` from the
Android modules into the build directory, swapping a few names (`com.tom_roush.pdfbox` becomes
Apache PDFBox 3, Android resources become the stand-ins in `platform/`). Edit the originals, not
the copies. The Android signing tests run against the desktop build too.

Only on desktop:

- `desktop/AppController.kt`: state and side effects (Android's is `MainActivity`)
- `desktop/Certificates.kt`: installed certificates, see below
- `desktop/AppMenus.kt`: the menus and their shortcuts, used by the macOS menu bar and by the menu button elsewhere
- `desktop/DocumentView.kt`, `desktop/PageImages.kt`: scroll, zoom and motion of the open document, and its pages as images
- `desktop/PinchZoom.kt`: trackpad pinching on macOS; `desktop/SignatureBoxes.kt`: where signatures are on the pages
- `ui/DesktopScreen.kt`: menu and toolbar (on macOS, also the title bar); `ui/DocumentArea.kt`: pages, signature box and thumbnails;
  `ui/SidePanel.kt`: signing options and signatures; `ui/StartScreen.kt`, `ui/AppDialogs.kt`
- `ui/DesktopControls.kt`: colours, theme and controls sized for a mouse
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
