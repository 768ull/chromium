/*
 * Standalone V8 runtime smoke test for Dinochromiums.
 * This is intentionally not a replacement for Chromium's Runner yet.
 * The complete original Runner bundle will be loaded after the native
 * Canvas/DOM compatibility host is implemented and validated.
 */
(function () {
  'use strict';
  const engine = {
    runtime: 'V8',
    chromiumGameSource: 'components/neterror/resources/dino_game',
    webViewRequired: false,
    ready: true
  };
  if (typeof globalThis !== 'object' || !globalThis) {
    throw new Error('V8 globalThis support is unavailable');
  }
  globalThis.DinoChromiumsEngine = engine;
  return engine.runtime + ' standalone runtime ready';
})()
