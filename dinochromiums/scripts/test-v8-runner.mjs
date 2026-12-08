import { readFileSync } from "node:fs";
import vm from "node:vm";
import { fileURLToPath } from "node:url";
import { dirname, resolve } from "node:path";

const scriptDir = dirname(fileURLToPath(import.meta.url));
const appAssets = resolve(
  scriptDir,
  "../app/src/main/assets/chromium_dino"
);
const hostPath = resolve(appAssets, "native_host.js");
const runnerPath = resolve(appAssets, "chromium-dino.js");

const hostSource = readFileSync(hostPath, "utf8");
const runnerSource = readFileSync(runnerPath, "utf8");

vm.runInThisContext(hostSource, { filename: "native_host.js" });
vm.runInThisContext(runnerSource, { filename: "chromium-dino.js" });

if (!globalThis.DinoNative) {
  throw new Error("Native host adapter did not expose DinoNative");
}

globalThis.DinoNative.boot(360, 300, 0, false);
const initial = JSON.parse(globalThis.DinoNative.start());
if (initial.error) {
  throw new Error("Original Chromium Runner failed to initialize:\n" + initial.error);
}
if (!Array.isArray(initial.ops) || initial.ops.length === 0) {
  throw new Error("Original Runner initialized but did not emit native Canvas commands");
}

const nightFrame = JSON.parse(globalThis.DinoNative.setDarkMode(true));
if (!nightFrame.darkMode) {
  throw new Error("Android night mode was not applied to the native scene");
}
const dayFrame = JSON.parse(globalThis.DinoNative.setDarkMode(false));
if (dayFrame.darkMode) {
  throw new Error("Android day mode did not restore the light scene");
}

const firstStart = JSON.parse(globalThis.DinoNative.input("start", 13));
if (firstStart.error) {
  throw new Error("First-run Chromium Enter activation failed:\n" + firstStart.error);
}
const touchDown = JSON.parse(globalThis.DinoNative.input("touchstart", 0));
if (touchDown.error) {
  throw new Error("Touch start failed:\n" + touchDown.error);
}
const touchUp = JSON.parse(globalThis.DinoNative.input("touchend", 0));
if (touchUp.error) {
  throw new Error("Touch end failed:\n" + touchUp.error);
}

let lastFrame = touchUp;
const stateBeforeIntro = globalThis.DinoNative.__testGameState();
if (!stateBeforeIntro.containerDetected) {
  throw new Error("Native host did not identify Chromium's .runner-container for the 400 ms intro");
}
const initialHorizonX = stateBeforeIntro.horizonX
  ? stateBeforeIntro.horizonX[0] : null;
let sawOriginalIntro = false;
let horizonMovedAfterIntro = false;

for (let timestamp = 16; timestamp <= 1600; timestamp += 16) {
  lastFrame = JSON.parse(globalThis.DinoNative.frame(timestamp));
  if (lastFrame.error) {
    throw new Error("Runner animation frame failed:\n" + lastFrame.error);
  }
  const current = globalThis.DinoNative.__testGameState();
  if (current.playingIntro) sawOriginalIntro = true;
  if (timestamp > 1100 && !current.playingIntro &&
      initialHorizonX !== null && current.horizonX &&
      current.horizonX[0] !== initialHorizonX) {
    horizonMovedAfterIntro = true;
  }
}
const stateAfterIntro = globalThis.DinoNative.__testGameState();
if (!sawOriginalIntro) {
  throw new Error("The first Play/Enter activation did not enter Chromium's original intro sequence");
}
if (stateAfterIntro.playingIntro) {
  throw new Error("Chromium's 400 ms intro never completed: "
    + JSON.stringify(stateAfterIntro));
}
if (!horizonMovedAfterIntro) {
  throw new Error("The ground/horizon did not start moving after the first-jump intro");
}

// Exercise the actual upstream Game Over/restart handlers, not a local
// Java simulation. The native host exposes these hooks only to CI validation.
const gameOverFrame = JSON.parse(globalThis.DinoNative.__testForceGameOver());
if (gameOverFrame.error) {
  throw new Error("Chromium Game Over rendering failed:\n" + gameOverFrame.error);
}
const gameOverDrawCommands = (gameOverFrame.ops || []).filter(
  (op) => op[1] === "drawImage"
);
const restartSpriteX = (op) =>
  op[2] === "sprite2x" && op[4] === 130 && op[5] === 72 && op[6] === 64
    ? op[3] : null;
const initialLogoFrame = gameOverDrawCommands.some(
  (op) => restartSpriteX(op) === 2
);
if (!initialLogoFrame) {
  throw new Error("Game Over did not begin with Chromium's original logo frame");
}
if (!globalThis.DinoNative.__testGameState().crashed || !gameOverFrame.crashed) {
  throw new Error("Test Game Over did not put the original Runner into crashed state");
}

// Advance the original GameOverPanel RAF queue at 60 Hz. It must show the
// Chromium logo frames first, then the real replay/back icon from the sprite sheet.
// Advance the original GameOverPanel RAF queue at 60 Hz. Match every
// HDPI frame in order: the circular Chrome logo followed by the animation
// frames that resolve into the square replay/back icon.
const expectedReplaySequence = [2, 74, 146, 218, 290, 362, 434, 506];
const actualReplaySequence = [2];
let finalReplayIconDrawn = false;
const gameOverStartTime = globalThis.DinoNative.__testGameState().now;
for (let timestamp = gameOverStartTime + 16;
     timestamp <= gameOverStartTime + 2400; timestamp += 16) {
  const animationFrame = JSON.parse(globalThis.DinoNative.frame(timestamp));
  if (animationFrame.error) {
    throw new Error("Game Over button animation failed:\\n" + animationFrame.error);
  }
  const frameOps = animationFrame.ops || [];
  const frameRestartXs = [];
  for (const op of frameOps) {
    const sourceX = restartSpriteX(op);
    if (sourceX !== null) {
      actualReplaySequence.push(sourceX);
      frameRestartXs.push(sourceX);
    }
  }
  if (finalReplayIconDrawn &&
      frameOps.some((op) => op[1] === "clearRect") &&
      frameRestartXs.length === 0) {
    throw new Error(
      "Native Game Over cleared the final replay icon without drawing a replacement"
    );
  }
  if (frameRestartXs.includes(506)) finalReplayIconDrawn = true;
}
if (!finalReplayIconDrawn) {
  throw new Error("The final square replay icon was never drawn");
}
if (JSON.stringify(actualReplaySequence) !== JSON.stringify(expectedReplaySequence)) {
  throw new Error(
    "Game Over icon sequence differs from Chromium/previous APK. Expected "
    + JSON.stringify(expectedReplaySequence) + ", got "
    + JSON.stringify(actualReplaySequence)
  );
}
const finalGameOverState = globalThis.DinoNative.__testGameState();
if (finalGameOverState.gameOverAnimationPending) {
  throw new Error("Game Over animation kept running after the final replay icon");
}
if (!finalGameOverState.crashed) {
  throw new Error("The final replay button disappeared before the player restarted");
}

const blockedTapDown = JSON.parse(globalThis.DinoNative.input("touchstart", 0));
const blockedTapUp = JSON.parse(globalThis.DinoNative.input("touchend", 0));
const blockedEnterDown = JSON.parse(globalThis.DinoNative.input("keydown", 13));
const blockedEnterUp = JSON.parse(globalThis.DinoNative.input("keyup", 13));
if (!globalThis.DinoNative.__testGameState().crashed || !blockedTapUp.crashed
    || !blockedEnterUp.crashed) {
  throw new Error("A tap or Enter key restarted the game without the replay-button action");
}

const restartFrame = JSON.parse(globalThis.DinoNative.input("restart", 13));
if (restartFrame.error) {
  throw new Error("Chromium Enter-key restart failed:\n" + restartFrame.error);
}
const stateAfterRestart = globalThis.DinoNative.__testGameState();
if (stateAfterRestart.crashed || !stateAfterRestart.playing) {
  throw new Error(
    "Native restart action did not resume the original Chromium Runner: "
    + JSON.stringify(stateAfterRestart)
  );
}

console.log(
  "Standalone V8 smoke test passed: native intro timing and moving horizon, "
  + "Android day/night sync, original Runner, touch, Chromium Game Over "
  + "logo-to-replay animation, Enter-key restart, and animation frames. Canvas commands: "
  + (lastFrame.ops ? lastFrame.ops.length : 0)
);
