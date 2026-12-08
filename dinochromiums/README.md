# Dinochromiums Native V8

Dinochromiums is a game-only Android application that runs the **original
Chromium T-Rex Runner game logic** inside a standalone V8 isolate and renders
it through Android's native graphics layer.

The previous native-android-v1 branch remains available as the Java-native
fallback. This branch replaces that Java simulation with the upstream Runner
implementation from Chromium.

## Runtime architecture

- The original Chromium TypeScript modules are bundled from
  components/neterror/resources/dino_game/ at build time.
- J2V8 embeds a standalone V8 runtime. The isolate is owned by one dedicated
  worker thread; there is no WebView or browser process.
- A small JavaScript host adapter supplies only the DOM, image, Canvas 2D,
  timer, event and audio interfaces that the original Runner needs.
- Canvas draw commands are replayed by Android's hardware-accelerated
  Canvas on a native View.
- Android touch and keyboard events, display frame timestamps, sound effects,
  vibration and app foreground/background state are sent to the original
  Runner.
- Best score is saved with Android SharedPreferences.
- Original Chromium sprite sheets and sound effects are packaged in the APK.
- The app runs offline and does not request Internet access.

## Source of truth

These original modules remain authoritative for gameplay:

- offline.ts — game lifecycle, frame updates, scoring and collisions.
- trex.ts — jump physics, running/ducking animation and hitboxes.
- horizon.ts, horizon_line.ts — ground, clouds and world movement.
- obstacle.ts — cactus/pterodactyl spawning and movement.
- night_mode.ts, distance_meter.ts — night cycle and score display.

The Android layer does not recreate obstacle generation, jump acceleration,
gravity or collision rules in Java.

## Build

The GitHub Actions workflow checks out the original game TypeScript sources,
bundles them with esbuild, packages Chromium artwork/audio, builds the Android
release APK, then aligns and signs it with the repository's existing signing
Secrets.

Local build commands (run from the repository root):

    npm --prefix dinochromiums install --no-audit --no-fund
    npm --prefix dinochromiums run build:game
    python3 dinochromiums/scripts/prepare_assets.py
    gradle --no-daemon -p dinochromiums :app:assembleRelease

The package identifier remains com.dinochromiums.game. The native release
uses versionCode values above the former WebView release range. The APK is
signed with the existing persistent release key so it can update the installed
app when the same signing key is available.

## Validation status

The standalone V8 runtime, original Runner bundle pipeline, native Canvas
adapter, Android input/lifecycle bridge and release workflow are now wired
together. The next required gate is a successful GitHub Actions build followed
by install/run testing on an Android device; no claim of tested gameplay is
made until that check passes.
