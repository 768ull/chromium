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

globalThis.DinoNative.boot(360, 300, 0);
const initial = JSON.parse(globalThis.DinoNative.start());
if (initial.error) {
  throw new Error("Original Chromium Runner failed to initialize:\n" + initial.error);
}
if (!Array.isArray(initial.ops) || initial.ops.length === 0) {
  throw new Error("Original Runner initialized but did not emit native Canvas commands");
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
for (const timestamp of [16, 32, 48, 416, 432, 448, 464]) {
  lastFrame = JSON.parse(globalThis.DinoNative.frame(timestamp));
  if (lastFrame.error) {
    throw new Error("Runner animation frame failed:\n" + lastFrame.error);
  }
}

console.log(
  "Standalone V8 smoke test passed: original Runner initialized, "
  + "accepted touch input, and advanced animation frames. "
  + "Canvas commands: " + (lastFrame.ops ? lastFrame.ops.length : 0)
);
