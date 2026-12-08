# Dinochromiums — standalone Chromium V8 engine

This branch is the isolated V8-engine integration track. The previous
`native-android-v1` branch remains unchanged and remains the known native
Android fallback.

## Engine choice

- V8 is embedded through J2V8, using the Android-focused
  `io.github.k4k7us23:j2v8:1.1` package.
- This is the JavaScript engine used by Chromium, not the Chromium browser.
- No WebView, HTML browser view, Chrome process, or browser UI is introduced.
- The V8 isolate is owned by one dedicated thread because J2V8/V8 objects are
  thread-affine.
- The dependency fork updates V8 to the 13.9-era line and addresses Android
  16 KB page alignment; its Android ABI packaging must still be verified in
  the produced APK and on the target handset.

## Canonical game source

The game logic must be ported from the Chromium source already present in this
repository:

`components/neterror/resources/dino_game/`

Important original modules include:

- `offline.ts` — Runner lifecycle, frame scheduling, scoring and game states.
- `trex.ts` — jump physics, running/ducking animation and collision boxes.
- `horizon.ts`, `horizon_line.ts` — ground, clouds and world movement.
- `obstacle.ts` — cactus and pterodactyl spawning, motion and collisions.
- `night_mode.ts`, `distance_meter.ts` — night cycle and score display.

Do not recreate these mechanics in Java. Keep the Chromium TypeScript/JavaScript
implementation authoritative.

## Required native host adapter

The upstream Runner currently expects browser facilities: DOM elements,
HTMLCanvasElement/CanvasRenderingContext2D, image sprites, event listeners,
timers, and audio APIs. V8 does not provide those browser APIs by itself.
Therefore the next stage must implement a small host adapter:

1. Compile the original TypeScript modules into a deterministic JavaScript
   bundle, preserving the upstream game logic.
2. Provide the minimal DOM/canvas surface the Runner actually uses.
3. Translate Canvas draw commands into Android hardware-accelerated rendering
   without changing game simulation calculations.
4. Route touch/key events and frame timestamps from Android into Runner.
5. Route original sound effects to Android audio.
6. Compare score, obstacle positions, jump trajectory and frame progression
   against the unmodified Chromium implementation.

## Current status

The V8 dependency and a thread-confined runtime wrapper are added. A packaged
smoke test verifies that the runtime can evaluate JavaScript once initialized.
This is an integration foundation, not yet the completed game-engine swap:
the existing Android Canvas game remains active until the original Runner
bundle and host adapter pass build and behavior tests.
