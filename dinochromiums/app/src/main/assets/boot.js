(() => {
    "use strict";

    const HIGH_SCORE_KEY = "dinochromiums.highScore.v1";

    const readHighScore = () => {
        try {
            const value = Number(window.localStorage.getItem(HIGH_SCORE_KEY) || 0);
            return Number.isFinite(value) && value > 0 ? value : 0;
        } catch (_) {
            return 0;
        }
    };

    const saveHighScore = (score) => {
        const value = Math.max(0, Math.ceil(Number(score) || 0));
        try {
            if (value > readHighScore()) {
                window.localStorage.setItem(HIGH_SCORE_KEY, String(value));
            }
        } catch (_) {
            // The game remains playable if storage is unavailable.
        }
    };

    // Chromium calls this profile bridge whenever a new high score is reached.
    // The Android app stores that score locally so it survives app restarts.
    window.errorPageController = {
        updateEasterEggHighScore: saveHighScore,
        resetEasterEggHighScore: () => {
            try {
                window.localStorage.removeItem(HIGH_SCORE_KEY);
            } catch (_) {}
        },
        trackEasterEgg: () => {}
    };

    const startGame = () => {
        const Runner = window.ChromiumDino && window.ChromiumDino.Runner;
        if (!Runner) {
            window.requestAnimationFrame(startGame);
            return;
        }

        // Chromium's desktop/mobile intro expands the runner container from
        // the Dino's width to the viewport width. In this fullscreen WebView
        // flex layout that animation makes the whole game appear to slide
        // sideways/shrink on the first touch. Keep the canvas full-width and
        // start the normal game loop immediately, without changing jump physics.
        const runnerPrototype = Runner.prototype;
        if (!runnerPrototype.__dinochromiumsStableIntro &&
                typeof runnerPrototype.playIntro === "function") {
            const originalPlayIntro = runnerPrototype.playIntro;
            runnerPrototype.playIntro = function () {
                if (this.crashed) {
                    this.restart();
                    return;
                }
                if (this.activated) return;
                if (!this.containerEl || !this.tRex || !this.dimensions) {
                    originalPlayIntro.apply(this, arguments);
                    return;
                }

                this.containerEl.style.webkitAnimation = "none";
                this.containerEl.style.animation = "none";
                this.containerEl.style.width = this.dimensions.width + "px";
                this.containerEl.style.height = this.dimensions.height + "px";
                this.playingIntro = false;
                this.tRex.playingIntro = false;
                this.activated = true;
                this.startGame();
            };
            Object.defineProperty(runnerPrototype,
                "__dinochromiumsStableIntro", { value: true });
        }

        if (window.__dinochromiumsStarted) return;
        window.__dinochromiumsStarted = true;
        Runner.initializeInstance(".interstitial-wrapper");

        // The original Runner exposes this callback in its constructor. Wait
        // until its canvas exists before restoring the locally saved high score.
        const restoreScore = () => {
            if (document.querySelector("canvas.runner-canvas")
                    && typeof window.initializeEasterEggHighScore === "function") {
                window.initializeEasterEggHighScore(readHighScore());
                return;
            }
            window.requestAnimationFrame(restoreScore);
        };
        restoreScore();
    };

    if (document.readyState === "loading") {
        document.addEventListener("DOMContentLoaded", startGame, { once: true });
    } else {
        startGame();
    }
})();
