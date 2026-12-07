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

The workflow reads the available GitHub Actions secrets context and detects
Base64/hex-encoded JKS or PKCS#12 keystores. It selects the corresponding
password and optional key alias by secret name. It prints secret NAMES only;
secret values are never written to logs.

The standard secret names are:

- DINOCHROMIUMS_KEYSTORE_BASE64: Base64-encoded release keystore.
- DINOCHROMIUMS_KEYSTORE_PASSWORD: keystore password.
- DINOCHROMIUMS_KEY_ALIAS: alias (optional when the keystore contains one key).
- DINOCHROMIUMS_KEY_PASSWORD: private-key password (optional; defaults to the keystore password).

Other existing secret names containing relevant terms such as ANDROID,
RELEASE, SIGNING, KEYSTORE, PASSWORD or ALIAS are searched automatically.
A build stops with a safe list of detected secret NAMES if the signing
material cannot be identified. It never creates a random temporary key.

The workflow aligns the APK before signing, checks its package ID, validates
the keystore and verifies V1, V2, V3 and the external V4 signature before
publishing.

Important for updates: every release must use the exact same persistent
keystore. Earlier test APKs produced with a temporary key have different
certificates and cannot be updated in place with the new permanent key.
Android requires uninstalling such a test build before installing the first
APK signed with the permanent key; this also removes that app's local data.
