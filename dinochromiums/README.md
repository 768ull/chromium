# Dinochromiums

Dinochromiums is a game-only Android application built from the T-Rex Runner
source maintained in this Chromium repository at
components/neterror/resources/dino_game/.

## Game and engine

- The game logic is the Chromium project's original TypeScript Runner.
- The page is bundled into the APK and loads only local assets; it does not
  open websites or expose browser navigation.
- The native shell uses Android WebView and AndroidX WebKit
  (WebViewAssetLoader). Android WebView uses the Chromium-based provider
  installed by Android. AndroidX WebKit exposes modern APIs for that WebView;
  it is not a second standalone Chromium engine embedded in this APK.
- Zoom, long-press selection, context menus, scrolling and external navigation
  are disabled.
- The best score is written automatically to WebView local storage.

The original Chromium sprites and sounds are included in the APK. The build
also copies the existing adaptive launcher icon pack from
dinochromiums-icones-adaptativos.zip. Chromium licence text is included in
the app assets.

## Build

Run from the repository root:

```sh
npm --prefix dinochromiums install
npm --prefix dinochromiums run build:game
python3 dinochromiums/scripts/prepare_assets.py
gradle -p dinochromiums :app:assembleRelease
```

The GitHub Actions workflow performs these steps and publishes
Dinochromiums.apk plus the external Dinochromiums.apk.idsig file.

## Release signing

The workflow reads the signing material directly from named GitHub Actions
secrets. Note: the GitHub secrets context must never be exported as a whole
(for example with toJSON(secrets)); GitHub holds such runs for manual review.

The required secret names are:

- DINOCHROMIUMS_KEYSTORE_BASE64: Base64-encoded release keystore (JKS or PKCS#12).
- DINOCHROMIUMS_KEYSTORE_PASSWORD: keystore password.
- DINOCHROMIUMS_KEY_PASSWORD: private-key password (optional; defaults to the keystore password).
- DINOCHROMIUMS_KEY_ALIAS: alias (optional when the keystore contains one key).

The workflow decodes the keystore, detects its format, validates it with
keytool, aligns the APK, signs it and verifies V1, V2, V3 and the external V4
signature before publishing. It only prints whether each secret is set, never
their values.


## Version downloads

The game APK contains no in-app "Versões" button, release browser or download
interface. New builds are published under the repository's GitHub **Releases**
tab. The Android app remains an offline game-only experience.

The activity follows the device's current orientation instead of forcing
landscape. This prevents the game canvas and score from appearing rotated when
the phone is held upright.
