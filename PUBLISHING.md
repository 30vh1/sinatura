# Publishing Sinatura on Google Play

Everything the Play Console asks for is in this repo. Steps marked **(you)** need your accounts or
decisions; nothing here can be done for you from the build machine.

| Item | Where |
|---|---|
| Package name | `dev.aiazo.sinatura` (permanent after the first upload) |
| Version | 1.0.0 (versionCode 1), in `app/build.gradle.kts` |
| App bundle | `./gradlew :app:bundleRelease` → `app/build/outputs/bundle/release/app-release.aab` |
| Store texts | `fastlane/metadata/android/{en-US,es-ES,gl-ES}/` (title, short + full description, changelog) |
| Graphics | same folders, `images/`: `icon.png` 512×512, `featureGraphic.png` 1024×500, `phoneScreenshots/` 4 × 1080×1920 |
| Privacy policy | `docs/privacy-policy.html` (EN/ES/GL in one page) |
| Reviewer test certificate | `docs/play-review/test-signer.p12`, password `test1234` |

## 1. Developer account (you)

1. Sign up at <https://play.google.com/console/signup> as a **personal** account. One-time fee: US$25.
   Google verifies your identity (ID document) and a contact phone number.
2. Developer name: suggestion **Aiazo**, so future apps sit under the same name.
3. New personal accounts must run a **closed test with at least 12 testers for 14 consecutive days**
   before they can publish to production. Plan for that (step 6).

## 2. Upload key (you, once)

Google Play App Signing holds the real app signing key; you only keep an *upload key*. On your Mac:

```sh
keytool -genkeypair -v -keystore upload-key.jks -alias upload \
  -keyalg RSA -keysize 4096 -validity 10000 \
  -dname "CN=Aiazo, C=ES"
cp keystore.properties.example keystore.properties   # then fill in both passwords
```

Keep `upload-key.jks` and its passwords in a password manager **and** a backup. Both files are
git-ignored. If the upload key is ever lost, Google can reset it, but it takes a few days.

## 3. Build the bundle

```sh
./gradlew :signing-core:testDebugUnitTest :app:bundleRelease
```

Without `keystore.properties` the release build is signed with the debug key: fine for testing on
a phone (`./gradlew :app:installRelease`), but Play will reject it.

## 4. Host the privacy policy (you)

Play needs a public URL. Easiest: once the repo is on GitHub, enable **GitHub Pages** for the
`docs/` folder; the URL becomes `https://<user>.github.io/<repo>/privacy-policy.html`.
If you buy **aiazo.dev**, point it there and use `https://aiazo.dev/sinatura/privacy`.
Before publishing, replace `CONTACT_EMAIL` in the file with a support address
(e.g. a new `aiazo.apps@…` mailbox).

## 5. Create the app in Play Console

**Create app**: name *Sinatura*, default language *English (United States)* (then add
*Spanish (Spain)* and *Galician* translations), *App*, *Free*.

### App content (Policy section)

| Question | Answer |
|---|---|
| Privacy policy | the URL from step 4 |
| Ads | No, the app does not contain ads |
| App access | *All or some functionality is restricted*. Instructions for reviewers: "Signing needs a certificate. Download https://…/test-signer.p12 (host it next to the privacy policy), open Sinatura, tap *Import certificate*, choose the file, password `test1234`. Then open any PDF and tap *Sign document*." |
| Content rating | Questionnaire category **Utility, productivity, communication or other**. Answer **No** to every question (no violence, sexual content, profanity, drugs, gambling; no user-to-user interaction; no sharing of location; no purchases). Expected rating: PEGI 3 / Everyone. |
| Target audience | 18 and over (it signs legal documents). Not designed for children. |
| News app | No |
| COVID-19 tracing / health | No |
| Government app | No |
| Financial features | None |
| Data safety | see below |
| Advertising ID | No (the app does not use it) |

### Data safety form

- *Does your app collect or share any of the required user data types?* **No.**
  - Documents, keys and settings never leave the device.
  - The optional timestamp sends only a SHA-256 hash of the signature value to DigiCert. A hash
    of a signature is not one of Play's user data types and cannot identify the user.
- *Is all user data encrypted in transit?* Not applicable (nothing collected).
- *Account deletion*: not applicable, the app has no accounts.

### Store settings and listing

- Category: **Productivity**. Tags: *PDF*, *Document management*.
- Contact email: your support address. Website: optional (aiazo.dev later).
- Copy title, short and full description per language from `fastlane/metadata/android/`.
- Upload `icon.png`, `featureGraphic.png` and the four phone screenshots for each language.
- Countries: all, or start with Spain.

## 6. Testing tracks

1. **Internal testing**: upload `app-release.aab`, add yourself, install from the Play link and try
   it on a real phone. Check that Play's pre-launch report shows no crashes.
2. **Closed testing**: create a track, add at least 12 testers (Google Group or email list), keep it
   running 14 days. Ask testers to actually sign something.
3. **Production**: apply for production access in the Dashboard, then promote the build.
   First review usually takes a few days.

## 7. Optional: automate uploads

The `fastlane/metadata/android` folder follows the layout `fastlane supply` expects, so later you
can push texts, images and bundles from the command line with a Play service-account key.

## Before each new release

- Bump `versionCode` (+1) and `versionName` in `app/build.gradle.kts`.
- Add `fastlane/metadata/android/<locale>/changelogs/<versionCode>.txt` (max 500 characters).
- Run the tests and `:app:bundleRelease`, upload to internal testing first.
