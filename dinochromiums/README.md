# Dinochromiums

Dinochromiums is a game-only Android application built from the T-Rex Runner
source maintained in this Chromium repository at
`components/neterror/resources/dino_game/`.

## Game and engine

- The game logic is the Chromium project's original TypeScript `Runner`.
- The page is bundled into the APK and loads only local assets; it does not
  open websites or expose browser navigation.
- The native shell uses Android WebView and AndroidX WebKit
  (`WebViewAssetLoader`). Android WebView uses the Chromium-based provider
  installed by Android. AndroidX WebKit exposes modern APIs for that WebView;
  it is not a second standalone Chromium engine embedded in this APK.
- Zoom, long-press selection, context menus, scrolling and external navigation
  are disabled.
- The best score is written automatically to WebView local storage.

The original Chromium sprites and sounds are included in the APK. The build
also copies the existing adaptive launcher icon pack from
`dinochromiums-icones-adaptativos.zip`. Chromium licence text is included in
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
`Dinochromiums.apk` plus the external `Dinochromiums.apk.idsig` file.

## Release signing

The APK is signed with Android APK Signature Schemes V1, V2 and V3. V4 is
generated separately as the `.idsig` sidecar file; it is not embedded inside
the APK.

To use a persistent release key across updates, create these repository
Actions secrets:

- `DINOCHROMIUMS_KEYSTORE_BASE64`: Base64-encoded release keystore.
- `DINOCHROMIUMS_KEYSTORE_PASSWORD`: keystore password.
- `DINOCHROMIUMS_KEY_ALIAS`: alias (optional; defaults to `dinochromiums`).
- `DINOCHROMIUMS_KEY_PASSWORD`: private-key password (optional; defaults to the keystore password).

Keep the same keystore and passwords for every future release. Changing the
signing key will prevent Android from installing an update over the existing
app.
