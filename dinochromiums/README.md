# Dinochromiums Native V1

Dinochromiums Native is a game-only Android application. It reuses Chromium's
original T-Rex Runner artwork, sound effects, sprite geometry, obstacle
definitions, collision boxes and movement/jump coefficients, but runs them in
a native Android game view.

## Runtime

- Native Android View with hardware-accelerated Canvas drawing.
- Android Choreographer frame callbacks synchronized to the display's VSYNC.
- No WebView, Chromium browser process, HTML, CSS, JavaScript, embedded browser
  or third-party game engine.
- Landscape orientation, fullscreen immersive mode and Android touch input.
- Original 1x and 2x Chromium Dino sprite sheets and original sound effects are
  packaged in Android resources.
- Best score is stored in Android SharedPreferences.
- The app remains offline and does not request Internet access.

## Original source

The original game source remains in
components/neterror/resources/dino_game/. The native implementation uses its
original values for the T-Rex's running/jumping/ducking frames, gravity,
initial jump velocity, obstacle dimensions, obstacle grouping, minimum gaps,
collision rectangles, flying obstacle frames and world speed.

## Build

    python3 dinochromiums/scripts/prepare_assets.py
    gradle -p dinochromiums :app:assembleRelease

GitHub Actions runs the same native build, then aligns and signs the release
APK with the repository's existing signing Secrets. It verifies V1, V2, V3 and
generates the V4 .idsig sidecar before publishing the release.

The package identifier remains com.dinochromiums.game. The native V1 uses a
higher Android versionCode so it can update the earlier signed app when the
same release key is used. The existing WebView version remains preserved on
the main branch.
