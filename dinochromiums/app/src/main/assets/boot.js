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
