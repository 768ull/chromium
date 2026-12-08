# Dinochromiums — standalone Chromium V8 engine

This branch integrates the original Chromium T-Rex Runner into a native
Android APK. The earlier native-android-v1 branch remains available as a
separate native Java fallback.

## Engine

- Embedded standalone V8 through the Android J2V8 binding
  io.github.k4k7us23:j2v8:1.1.
- No WebView, Chrome browser process, browser UI or external game website.
- The V8 isolate is owned by one dedicated worker thread because V8 objects
  are thread-affine.
- The J2V8 fork identifies its V8 build as 13.8.258.19 and documents Android
  16 KB page-alignment support. The final APK still needs to be checked for
  included ABIs and tested on the target phone.

## Original game code

The authoritative source is Chromium's own
components/neterror/resources/dino_game/ directory. The build script
bundles offline.ts and its imported modules with esbuild. The resulting
chromium-dino.js is packaged in the APK and evaluated directly by V8.

The key modules are:

- offline.ts — Runner lifecycle, frame scheduling, collisions and scoring.
- trex.ts — jump physics and running/ducking animation.
- horizon.ts, horizon_line.ts — ground, clouds and scrolling world.
- obstacle.ts — cactus and pterodactyl movement/spawn logic.
- distance_meter.ts, night_mode.ts — score and night cycle.

The game simulation is not reimplemented in Java.

## Native host adapter

V8 does not supply browser APIs. native_host.js provides a minimal
compatibility layer for the subset used by Chromium Runner: the required DOM
elements, sprite image handles, Canvas 2D command recording, requestAnimationFrame,
touch/keyboard events and audio buffers.

ChromiumV8Runtime evaluates the adapter and original bundle on its V8 thread.
ChromiumV8GameView forwards input and display timestamps to Runner, then
replays the resulting Canvas commands using Android's hardware-accelerated
Canvas. Android's SoundPool handles the original packaged sound effects.

## Validation still required

The implementation is now connected end-to-end in source and the V8 release
workflow compiles the original game bundle before packaging the APK. It still
requires a green Actions build and physical-device testing. In particular,
verify jump hold/release, ducking, all obstacle types, score/high-score,
game-over restart, night-mode inversion, orientation/resize, app pause/resume
and sound timing against Chromium's reference game.
