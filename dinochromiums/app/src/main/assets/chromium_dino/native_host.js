/*
 * Native host adapter for Chromium's original T-Rex Runner.
 * Executes inside standalone V8. It provides only the browser primitives
 * consumed by offline.ts; no WebView, HTML document or browser process.
 */
(function (global) {
  'use strict';

  var state = {
    width: 600,
    height: 150,
    now: 0,
    nextRaf: 1,
    raf: new Map(),
    nextCanvas: 1,
    ops: [],
    sounds: [],
    vibrations: [],
    highScore: 0,
    inverted: false,
    darkMode: false,
    darkModeListeners: [],
    runner: null,
    gameCanvas: null,
    mainCanvasId: 0,
    scoreCanvasId: 0,
    container: null,
    introDeadline: 0,
    lastError: ''
  };

  function listenersFor(target) {
    if (!target.__listeners) target.__listeners = Object.create(null);
    return target.__listeners;
  }

  function addListener(type, listener) {
    var listeners = listenersFor(this);
    if (!listeners[type]) listeners[type] = [];
    listeners[type].push(listener);
  }

  function dispatch(target, event) {
    event.target = event.target || target;
    var listeners = listenersFor(target)[event.type] || [];
    for (var i = 0; i < listeners.length; i++) {
      var listener = listeners[i];
      if (typeof listener === 'function') listener.call(target, event);
      else if (listener && typeof listener.handleEvent === 'function') {
        listener.handleEvent(event);
      }
    }
    return !event.defaultPrevented;
  }

  function makeClassList(owner) {
    var values = new Set();
    return {
      add: function (name) {
        name = String(name);
        values.add(name);
        if (owner === document.documentElement && name === 'inverted') {
          state.inverted = true;
        }
      },
      remove: function (name) {
        name = String(name);
        values.delete(name);
        if (owner === document.documentElement && name === 'inverted') {
          state.inverted = false;
        }
      },
      contains: function (name) { return values.has(String(name)); },
      toggle: function (name, force) {
        name = String(name);
        var enabled = force === undefined ? !values.has(name) : !!force;
        // Keep Chromium's gameplay inversion separate from the Android
        // system appearance. Android day/night is carried as its own flag.
        if (owner === document.documentElement && name === 'inverted') {
          state.inverted = enabled;
        }
        if (enabled) values.add(name); else values.delete(name);
        return enabled;
      },
      toString: function () { return Array.from(values).join(' '); }
    };
  }

  function FakeEvent(type, init) {
    init = init || {};
    this.type = type;
    this.keyCode = init.keyCode || 0;
    this.button = init.button || 0;
    this.pointerType = init.pointerType || '';
    this.target = init.target || null;
    this.defaultPrevented = false;
  }
  FakeEvent.prototype.preventDefault = function () {
    this.defaultPrevented = true;
  };

  function FakeElement(tagName) {
    this.tagName = String(tagName || 'div').toUpperCase();
    this.children = [];
    this.parentNode = null;
    this.__className = '';
    this.id = '';
    this.textContent = '';
    this.attributes = Object.create(null);
    this.style = {};
    var element = this;
    Object.defineProperty(this.style, 'webkitAnimation', {
      configurable: true,
      enumerable: true,
      get: function () { return element.__webkitAnimation || ''; },
      set: function (value) {
        element.__webkitAnimation = String(value || '');
        if (state.container === element && element.__webkitAnimation) {
          state.introDeadline = state.now + 400;
        } else if (state.container === element) {
          state.introDeadline = 0;
        }
      }
    });
    this.classList = makeClassList(this);
    this.offsetHeight = state.height;
    this.offsetWidth = state.width;
    this.complete = true;
    this.checked = true;
    this.disabled = false;
    this.src = '';
    this.__nativeImageId = '';
    this.__nativeCanvasId = 0;
  }
  Object.defineProperty(FakeElement.prototype, 'className', {
    configurable: true,
    get: function () { return this.__className || ''; },
    set: function (value) {
      this.__className = String(value || '');
      if (this.__className.split(/\\s+/).indexOf('runner-container') >= 0) {
        state.container = this;
      }
    }
  });
  FakeElement.prototype.addEventListener = addListener;
  FakeElement.prototype.removeEventListener = function (type, listener) {
    var list = listenersFor(this)[type] || [];
    listenersFor(this)[type] = list.filter(function (item) {
      return item !== listener;
    });
  };
  FakeElement.prototype.dispatchEvent = function (event) {
    return dispatch(this, event);
  };
  FakeElement.prototype.appendChild = function (child) {
    child.parentNode = this;
    this.children.push(child);
    return child;
  };
  FakeElement.prototype.removeChild = function (child) {
    this.children = this.children.filter(function (item) {
      return item !== child;
    });
    child.parentNode = null;
    return child;
  };
  FakeElement.prototype.setAttribute = function (name, value) {
    this.attributes[name] = String(value);
    if (name === 'checked') this.checked = true;
    if (name === 'disabled') this.disabled = true;
    if (name === 'id') this.id = String(value);
    if (name === 'class') this.className = String(value);
  };
  FakeElement.prototype.getAttribute = function (name) {
    return Object.prototype.hasOwnProperty.call(this.attributes, name)
      ? this.attributes[name] : null;
  };
  FakeElement.prototype.removeAttribute = function (name) {
    delete this.attributes[name];
    if (name === 'disabled') this.disabled = false;
  };
  FakeElement.prototype.getBoundingClientRect = function () {
    return { top: 0, left: 0, right: state.width, bottom: state.height,
      width: state.width, height: state.height };
  };
  FakeElement.prototype.focus = function () {};
  FakeElement.prototype.blur = function () {};

  function FakeCanvas() {
    FakeElement.call(this, 'canvas');
    this.__nativeCanvasId = state.nextCanvas++;
    this.width = state.width;
    this.height = state.height;
    this.__context = null;
  }
  FakeCanvas.prototype = Object.create(FakeElement.prototype);
  FakeCanvas.prototype.constructor = FakeCanvas;
  FakeCanvas.prototype.getContext = function (type) {
    if (type !== '2d') return null;
    if (!this.__context) this.__context = new FakeCanvasContext(this);
    return this.__context;
  };
  FakeCanvas.prototype.toDataURL = function () { return 'data:image/png;base64,'; };

  function record(canvas, command) {
    state.ops.push([canvas.__nativeCanvasId].concat(command));
  }

  function FakeCanvasContext(canvas) {
    this.canvas = canvas;
    this._alpha = 1;
    this._alphaStack = [];
    this.fillStyle = '#000000';
    this.strokeStyle = '#000000';
    this.lineWidth = 1;
  }
  Object.defineProperty(FakeCanvasContext.prototype, 'globalAlpha', {
    get: function () { return this._alpha; },
    set: function (value) {
      this._alpha = Math.max(0, Math.min(1, Number(value)));
      record(this.canvas, ['alpha', this._alpha]);
    }
  });
  FakeCanvasContext.prototype.save = function () {
    this._alphaStack.push(this._alpha);
    record(this.canvas, ['save']);
  };
  FakeCanvasContext.prototype.restore = function () {
    if (this._alphaStack.length) this._alpha = this._alphaStack.pop();
    record(this.canvas, ['restore']);
  };
  FakeCanvasContext.prototype.translate = function (x, y) {
    record(this.canvas, ['translate', Number(x) || 0, Number(y) || 0]);
  };
  FakeCanvasContext.prototype.scale = function (x, y) {
    x = Number(x) || 0; y = Number(y) || 0;
    // Positive DPR scaling is represented by Android's native View scale.
    // Keep only mirroring transforms used by the original game for RTL.
    if (x < 0 || y < 0) record(this.canvas, ['scale', x, y]);
  };
  FakeCanvasContext.prototype.setTransform = function () {};
  FakeCanvasContext.prototype.resetTransform = function () {};
  FakeCanvasContext.prototype.clearRect = function (x, y, w, h) {
    record(this.canvas, ['clearRect', x, y, w, h]);
  };
  FakeCanvasContext.prototype.fill = function () {};
  FakeCanvasContext.prototype.fillRect = function (x, y, w, h) {
    record(this.canvas, ['fillRect', x, y, w, h, this.fillStyle]);
  };
  FakeCanvasContext.prototype.strokeRect = function (x, y, w, h) {
    record(this.canvas, ['strokeRect', x, y, w, h, this.strokeStyle, this.lineWidth]);
  };
  FakeCanvasContext.prototype.drawImage = function (image) {
    var args = Array.prototype.slice.call(arguments, 1).map(Number);
    var imageId = image && (image.__nativeImageId || '');
    if (!imageId && image && image.__nativeCanvasId) {
      imageId = 'canvas:' + image.__nativeCanvasId;
    }
    record(this.canvas, ['drawImage', imageId || 'sprite2x'].concat(args, [this._alpha]));
  };

  function makeImage(id) {
    var image = new FakeElement('img');
    image.__nativeImageId = id;
    image.complete = true;
    image.naturalWidth = id === 'sprite1x' ? 1200 : 2400;
    image.naturalHeight = id === 'sprite1x' ? 150 : 300;
    image.src = 'native-resource://' + id;
    return image;
  }

  var sprite1x = makeImage('sprite1x');
  var sprite2x = makeImage('sprite2x');
  var icon = new FakeElement('div');
  var outer = new FakeElement('div');
  outer.id = 'main-content';
  var root = new FakeElement('html');
  root.dir = '';
  root.classList = makeClassList(root);
  var body = new FakeElement('body');
  body.classList = makeClassList(body);
  var resources = new FakeElement('div');
  var template = new FakeElement('template');
  template.content = {
    querySelector: function (selector) {
      var id = String(selector).replace(/^#/, '');
      var payload = id.indexOf('press') >= 0 ? 'cHJlc3M=' :
        (id.indexOf('hit') >= 0 ? 'aGl0' : 'c2NvcmU=');
      return { src: 'data:audio/mp3;base64,' + payload };
    }
  };

  var styleSheet = { insertRule: function () { return 0; } };
  var documentListeners = Object.create(null);
  var document = {
    title: 'Chromium offline Dino',
    hidden: false,
    visibilityState: 'visible',
    documentElement: root,
    firstElementChild: root,
    body: body,
    styleSheets: [styleSheet],
    addEventListener: addListener,
    removeEventListener: FakeElement.prototype.removeEventListener,
    dispatchEvent: function (event) { return dispatch(this, event); },
    createElement: function (tag) {
      return String(tag).toLowerCase() === 'canvas'
        ? new FakeCanvas() : new FakeElement(tag);
    },
    getElementById: function (id) {
      if (id === 'offline-resources') return resources;
      if (id === 'main-content') return outer;
      return null;
    },
    querySelector: function (selector) {
      if (selector === '#main-content') return outer;
      if (selector === '#offline-resources-2x') return sprite2x;
      if (selector === '#offline-resources-1x') return sprite1x;
      if (selector === '#offline-resources') return resources;
      if (selector === '#audio-resources') return template;
      if (selector === '.icon' || selector === '.icon-offline') return icon;
      return null;
    }
  };
  outer.style.paddingLeft = '0px';

  var windowListeners = Object.create(null);
  var windowObject = {
    document: document,
    navigator: {
      userAgent: 'Android',
      vibrate: function (duration) {
        state.vibrations.push(Number(duration) || 0);
      },
      getGamepads: function () { return []; }
    },
    devicePixelRatio: 2,
    innerWidth: 600,
    innerHeight: 300,
    performance: { now: function () { return state.now; } },
    addEventListener: addListener,
    removeEventListener: FakeElement.prototype.removeEventListener,
    dispatchEvent: function (event) { return dispatch(this, event); },
    getComputedStyle: function () { return { paddingLeft: '0px' }; },
    matchMedia: function (query) {
      var media = String(query || '');
      var isDarkQuery = media === '(prefers-color-scheme: dark)';
      function addDarkModeListener(listener) {
        if (isDarkQuery && typeof listener === 'function' &&
            state.darkModeListeners.indexOf(listener) < 0) {
          state.darkModeListeners.push(listener);
        }
      }
      function removeDarkModeListener(listener) {
        state.darkModeListeners = state.darkModeListeners.filter(
          function (item) { return item !== listener; });
      }
      return {
        media: media,
        matches: isDarkQuery ? state.darkMode : false,
        addListener: addDarkModeListener,
        removeListener: removeDarkModeListener,
        addEventListener: function (type, listener) {
          if (type === 'change') addDarkModeListener(listener);
        },
        removeEventListener: function (type, listener) {
          if (type === 'change') removeDarkModeListener(listener);
        }
      };
    },
    errorPageController: {
      trackEasterEgg: function () {},
      updateEasterEggHighScore: function (score) {
        state.highScore = Math.max(state.highScore, Number(score) || 0);
      },
      resetEasterEggHighScore: function () { state.highScore = 0; }
    }
  };
  windowObject.window = windowObject;
  windowObject.self = windowObject;
  windowObject.globalThis = global;
  windowObject.getComputedStyle = windowObject.getComputedStyle;
  windowObject.setTimeout = function () { return 0; };
  windowObject.clearTimeout = function () {};
  windowObject.setInterval = function () { return 0; };
  windowObject.clearInterval = function () {};

  function requestAnimationFrame(callback) {
    var id = state.nextRaf++;
    state.raf.set(id, callback);
    return id;
  }
  function cancelAnimationFrame(id) { state.raf.delete(id); }

  function decodeBase64(input) {
    var alphabet = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/=';
    var output = '';
    var buffer = 0, bits = 0;
    input = String(input).replace(/[^A-Za-z0-9+/=]/g, '');
    for (var i = 0; i < input.length; i++) {
      var value = alphabet.indexOf(input.charAt(i));
      if (value < 0 || value === 64) break;
      buffer = (buffer << 6) | value;
      bits += 6;
      if (bits >= 8) {
        bits -= 8;
        output += String.fromCharCode((buffer >> bits) & 255);
      }
    }
    return output;
  }

  function FakeAudioContext() {
    this.destination = {};
    this.currentTime = 0;
    this.state = 'running';
  }
  FakeAudioContext.prototype.decodeAudioData = function (buffer, callback) {
    var bytes = new Uint8Array(buffer);
    var label = '';
    for (var i = 0; i < bytes.length; i++) label += String.fromCharCode(bytes[i]);
    var sample = { __nativeSoundId: label || 'press' };
    if (callback) callback(sample);
    return Promise.resolve(sample);
  };
  FakeAudioContext.prototype.createBufferSource = function () {
    var source = { buffer: null, connect: function () {},
      start: function () {
        if (source.buffer && source.buffer.__nativeSoundId) {
          state.sounds.push(source.buffer.__nativeSoundId);
        }
      },
      stop: function () {} };
    return source;
  };
  FakeAudioContext.prototype.resume = function () { return Promise.resolve(); };
  FakeAudioContext.prototype.close = function () { return Promise.resolve(); };

  function takeFrame() {
    var result = {
      ops: state.ops,
      sounds: state.sounds,
      vibrations: state.vibrations,
      highScore: state.highScore,
      inverted: state.inverted,
      darkMode: state.darkMode,
      crashed: !!(state.runner && state.runner.crashed),
      width: state.width,
      height: state.height,
      mainCanvasId: state.mainCanvasId,
      scoreCanvasId: state.scoreCanvasId,
      error: state.lastError
    };
    state.ops = [];
    state.sounds = [];
    state.vibrations = [];
    state.lastError = '';
    return JSON.stringify(result);
  }

  var DinoNative = {
    boot: function (width, height, highScore, darkMode) {
      state.width = Math.max(240, Number(width) || 600);
      state.height = 150;
      state.highScore = Math.max(0, Number(highScore) || 0);
      state.darkMode = !!darkMode;
      root.classList.toggle('inverted', false);
      outer.offsetWidth = state.width;
      outer.offsetHeight = state.height;
      windowObject.innerWidth = state.width;
      windowObject.innerHeight = Number(height) || 300;
      return 'native-host-ready';
    },
    start: function () {
      try {
        if (!global.ChromiumDino || !global.ChromiumDino.Runner) {
          throw new Error('Chromium Runner bundle is not loaded');
        }
        state.runner = global.ChromiumDino.Runner.initializeInstance('#main-content');
        // Canvas IDs are captured when the two original Runner canvases are created.
        if (typeof windowObject.initializeEasterEggHighScore === 'function') {
          windowObject.initializeEasterEggHighScore(state.highScore);
        }
        return takeFrame();
      } catch (error) {
        state.lastError = String(error && error.stack || error);
        return takeFrame();
      }
    },
    startFirstGame: function () {
      try {
        if (!state.runner || !state.runner.tRex ||
            typeof state.runner.startGame !== 'function') {
          throw new Error('Original Chromium Runner is not ready for its first game');
        }

        if (!state.runner.activated) {
          // Match the reset performed by Runner.restart(): discard the initial
          // idle/blink RAF before the first live update loop is scheduled.
          if (state.runner.raqId) cancelAnimationFrame(state.runner.raqId);
          state.runner.raqId = 0;
          state.runner.updatePending = false;
          state.raf.clear();

          // Native Canvas is full width immediately; there is no browser CSS
          // intro animation to wait for. Enter Chromium's normal active state
          // used once the intro ends, so the first run moves just like a replay.
          state.runner.activated = true;
          state.runner.playingIntro = false;
          state.runner.tRex.playingIntro = false;
          state.introDeadline = 0;
          state.runner.startGame();
        }

        state.now += 1;
        state.runner.handleEvent(new FakeEvent('touchstart', {
          target: state.container || state.gameCanvas
        }));
        state.now += 1;
        state.runner.handleEvent(new FakeEvent('touchend', {
          target: state.container || state.gameCanvas
        }));
      } catch (error) {
        state.lastError = String(error && error.stack || error);
      }
      return takeFrame();
    },
    frame: function (timestamp) {
      try {
        state.now = Number(timestamp) || (state.now + 16.6667);
        if (state.container && state.introDeadline &&
            state.now >= state.introDeadline) {
          state.introDeadline = 0;
          state.container.dispatchEvent(new FakeEvent('webkitAnimationEnd'));
        }
        var callbacks = Array.from(state.raf.entries());
        state.raf.clear();
        for (var i = 0; i < callbacks.length; i++) {
          callbacks[i][1](state.now);
        }
        // The original Runner's intro transition is 400 ms. Some native
        // V8 builds do not run CSS animations, so arm the matching
        // webkitAnimationEnd notification from the actual playingIntro state.
        if (state.runner && state.runner.playingIntro && !state.introDeadline) {
          state.introDeadline = state.now + 400;
        }
      } catch (error) {
        state.lastError = String(error && error.stack || error);
      }
      return takeFrame();
    },
    input: function (type, keyCode) {
      try {
        if (!state.runner) return takeFrame();
        // Ignore all screen/key input while crashed. Android sends the explicit
        // restart action only after the user presses Chromium's replay button.
        if (state.runner.crashed && type !== 'restart') return takeFrame();
        if (!state.runner.crashed && type === 'restart') return takeFrame();
        state.now += 1;
        var event;
        if (type === 'restart') {
          // Android taps use Chromium's own supported restart key path. This
          // avoids relying on browser hit-testing for a synthetic pointer-up.
          event = new FakeKeyboardEvent('keyup', {
            keyCode: 13, target: state.gameCanvas || state.container
          });
        } else if (type === 'keydown' || type === 'keyup') {
          event = new FakeKeyboardEvent(type, { keyCode: Number(keyCode) || 0,
            target: state.container });
        } else if (type === 'pointerdown' || type === 'pointerup') {
          event = new FakePointerEvent(type, {
            button: 0, pointerType: 'touch', target: state.gameCanvas || state.container
          });
        } else {
          event = new FakeEvent(type, { target: state.container });
        }
        state.runner.handleEvent(event);
      } catch (error) {
        state.lastError = String(error && error.stack || error);
      }
      return takeFrame();
    },
    pause: function () {
      document.hidden = true;
      document.visibilityState = 'hidden';
      windowObject.dispatchEvent(new FakeEvent('blur'));
      return takeFrame();
    },
    resume: function () {
      document.hidden = false;
      document.visibilityState = 'visible';
      windowObject.dispatchEvent(new FakeEvent('focus'));
      return takeFrame();
    },
    resize: function (width, height) {
      state.width = Math.max(240, Number(width) || state.width);
      outer.offsetWidth = state.width;
      windowObject.innerWidth = state.width;
      windowObject.innerHeight = Number(height) || windowObject.innerHeight;
      windowObject.dispatchEvent(new FakeEvent('resize'));
      if (state.runner && typeof state.runner.adjustDimensions === 'function') {
        state.runner.adjustDimensions();
      }
      return takeFrame();
    },
    setDarkMode: function (enabled) {
      var next = !!enabled;
      if (state.darkMode === next) return takeFrame();
      state.darkMode = next;
      // The root class controls the Android-side color filter as well as
      // Chromium's own dark-mode media-query state.
      root.classList.toggle('inverted', false);
      var event = {
        matches: next,
        media: '(prefers-color-scheme: dark)'
      };
      state.darkModeListeners.slice().forEach(function (listener) {
        try { listener.call(windowObject, event); }
        catch (error) { state.lastError = String(error && error.stack || error); }
      });
      return takeFrame();
    },
    // CI-only hooks exercise the real Chromium Game Over and restart handlers.
    __testForceGameOver: function () {
      if (!state.runner || typeof state.runner.gameOver !== 'function') {
        throw new Error('Original Chromium Runner is not initialized');
      }
      state.runner.gameOver();
      return takeFrame();
    },
    __testGameState: function () {
      return {
        crashed: !!(state.runner && state.runner.crashed),
        playing: !!(state.runner && state.runner.playing),
        paused: !!(state.runner && state.runner.paused),
        runnerRafId: state.runner ? state.runner.raqId : null,
        updatePending: state.runner ? !!state.runner.updatePending : null,
        inView: state.runner && typeof state.runner.isCanvasInView === 'function'
          ? state.runner.isCanvasInView() : null,
        currentReplayFrame: state.runner && state.runner.gameOverPanel
          ? state.runner.gameOverPanel.currentFrame : null,
        activated: !!(state.runner && state.runner.activated),
        playingIntro: !!(state.runner && state.runner.playingIntro),
        jumpCount: state.runner && state.runner.tRex
          ? state.runner.tRex.jumpCount : 0,
        jumping: !!(state.runner && state.runner.tRex
          && state.runner.tRex.jumping),
        pendingRafCount: state.raf.size,
        containerDetected: !!(state.runner && state.container
          && state.container === state.runner.containerEl),
        introDeadline: state.introDeadline,
        containerAnimation: state.container
          ? state.container.style.webkitAnimation : null,
        containerHasAnimationEndListener: !!(state.container
          && (listenersFor(state.container).webkitAnimationEnd || []).length),
        horizonX: state.runner && state.runner.horizon
          && state.runner.horizon.horizonLines[0]
          ? state.runner.horizon.horizonLines[0].xPos.slice() : null,
        gameOverAnimationPending: !!(state.runner && state.runner.gameOverPanel
          && state.runner.gameOverPanel.gameOverRafId),
        now: state.now
      };
    },
    takeFrame: takeFrame
  };

  function FakeKeyboardEvent(type, init) { FakeEvent.call(this, type, init); }
  FakeKeyboardEvent.prototype = Object.create(FakeEvent.prototype);
  FakeKeyboardEvent.prototype.constructor = FakeKeyboardEvent;
  function FakeMouseEvent(type, init) { FakeEvent.call(this, type, init); }
  FakeMouseEvent.prototype = Object.create(FakeEvent.prototype);
  FakeMouseEvent.prototype.constructor = FakeMouseEvent;
  function FakePointerEvent(type, init) { FakeMouseEvent.call(this, type, init); }
  FakePointerEvent.prototype = Object.create(FakeMouseEvent.prototype);
  FakePointerEvent.prototype.constructor = FakePointerEvent;

  function FakeTouchEvent(type, init) {
    FakeEvent.call(this, type, init);
    this.touches = init.touches || [];
    this.targetTouches = init.targetTouches || this.touches;
    this.changedTouches = init.changedTouches || this.touches;
  }
  FakeTouchEvent.prototype = Object.create(FakeEvent.prototype);
  FakeTouchEvent.prototype.constructor = FakeTouchEvent;

  var originalCreateElement = document.createElement;
  document.createElement = function (tag) {
    var element = originalCreateElement(tag);
    if (String(tag).toLowerCase() === 'canvas') {
      if (!state.mainCanvasId) {
        state.mainCanvasId = element.__nativeCanvasId;
        state.gameCanvas = element;
      } else {
        state.scoreCanvasId = element.__nativeCanvasId;
      }
    }
    // FakeElement.className identifies the exact .runner-container element;
    // do not guess that it is simply the first div created by Runner.
    return element;
  };

  global.document = document;
  global.window = windowObject;
  Object.defineProperty(global, 'navigator', {
    value: windowObject.navigator, configurable: true, writable: true
  });
  global.performance = windowObject.performance;
  global.requestAnimationFrame = requestAnimationFrame;
  global.cancelAnimationFrame = cancelAnimationFrame;
  windowObject.requestAnimationFrame = requestAnimationFrame;
  windowObject.cancelAnimationFrame = cancelAnimationFrame;
  global.setInterval = windowObject.setInterval;
  global.clearInterval = windowObject.clearInterval;
  global.setTimeout = windowObject.setTimeout;
  global.clearTimeout = windowObject.clearTimeout;
  global.AudioContext = FakeAudioContext;
  global.webkitAudioContext = FakeAudioContext;
  global.Event = FakeEvent;
  global.KeyboardEvent = FakeKeyboardEvent;
  global.MouseEvent = FakeMouseEvent;
  global.PointerEvent = FakePointerEvent;
  // Chromium checks instanceof TouchEvent before MouseEvent in its
  // high-score hit-test path. Provide the missing browser constructor in V8.
  global.TouchEvent = FakeTouchEvent;
  global.atob = decodeBase64;
  global.getComputedStyle = windowObject.getComputedStyle;
  global.DinoNative = DinoNative;
})(globalThis);
