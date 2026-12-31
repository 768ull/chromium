import { Runner } from './dino/offline.ts';
import { SOUND_PRESS, SOUND_HIT, SOUND_SCORE } from './audio-data.ts';
import './style.css';

type DinoWindow = Window & {
  errorPageController?: {
    updateEasterEggHighScore: (score: number) => void;
    resetEasterEggHighScore: () => void;
  };
  initializeEasterEggHighScore?: (score: number) => void;
  deferredInstallPrompt?: {
    prompt: () => Promise<void>;
  };
};

const appWindow = window as DinoWindow;
const scoreKey = 'dino-runner-original-best-score';
const bestScore = document.querySelector<HTMLElement>('#best-score');

function readBestScore(): number {
  try {
    return Number.parseInt(localStorage.getItem(scoreKey) || '0', 10) || 0;
  } catch {
    return 0;
  }
}

function renderBestScore(score: number): void {
  if (bestScore) bestScore.textContent = String(Math.max(0, Math.floor(score))).padStart(5, '0');
}

renderBestScore(readBestScore());

appWindow.errorPageController = {
  updateEasterEggHighScore(score: number): void {
    try {
      localStorage.setItem(scoreKey, String(Math.max(readBestScore(), Math.floor(score))));
    } catch {
      // The game remains playable when browser storage is unavailable.
    }
    renderBestScore(Math.max(readBestScore(), score));
  },
  resetEasterEggHighScore(): void {
    try {
      localStorage.removeItem(scoreKey);
    } catch {
      // Ignore private-mode storage restrictions.
    }
    renderBestScore(0);
  }
};

// The original Runner expects the Chromium offline-page audio template.
const audioTemplate = document.createElement('template');
audioTemplate.id = 'audio-resources';
audioTemplate.innerHTML =
  '<audio id="offline-sound-press" src="data:audio/mpeg;base64,' + SOUND_PRESS + '"></audio>' +
  '<audio id="offline-sound-hit" src="data:audio/mpeg;base64,' + SOUND_HIT + '"></audio>' +
  '<audio id="offline-sound-reached" src="data:audio/mpeg;base64,' + SOUND_SCORE + '"></audio>';
document.body.appendChild(audioTemplate);

// Start the unmodified Chromium Runner with its original sprite definitions,
// physics, collision boxes, obstacles, score meter and game-over logic.
Runner.initializeInstance('#main-content');

const chosenSprite = document.querySelector<HTMLImageElement>(
  window.devicePixelRatio > 1 ? '#offline-resources-2x' : '#offline-resources-1x'
);

function loadSavedRecord(): void {
  const gameContainer = document.querySelector('#main-content .runner-container');
  const initializeRecord = appWindow.initializeEasterEggHighScore;
  if (gameContainer && typeof initializeRecord === 'function') {
    initializeRecord(readBestScore());
  }
}

if (chosenSprite?.complete) {
  requestAnimationFrame(loadSavedRecord);
} else {
  chosenSprite?.addEventListener('load', () => requestAnimationFrame(loadSavedRecord), { once: true });
}

const connectionState = document.querySelector<HTMLElement>('#connection-state');
const connectionLabel = document.querySelector<HTMLElement>('#connection-label');

function updateConnection(): void {
  const online = navigator.onLine;
  if (connectionState) connectionState.dataset.state = online ? 'online' : 'offline';
  if (connectionLabel) connectionLabel.textContent = online ? 'Conectado' : 'Sem internet';
}
window.addEventListener('online', updateConnection);
window.addEventListener('offline', updateConnection);
updateConnection();

const offlineMessage = document.querySelector<HTMLElement>('#offline-message');
const offlineReady = document.querySelector<HTMLElement>('#offline-ready');

if ('serviceWorker' in navigator) {
  window.addEventListener('load', () => {
    navigator.serviceWorker.register('/sw.js')
      .then(() => navigator.serviceWorker.ready)
      .then(() => {
        if (offlineReady) {
          offlineReady.textContent = 'PRONTO OFFLINE';
          offlineReady.classList.add('is-ready');
        }
        if (offlineMessage) {
          offlineMessage.textContent = 'Esta página e os arquivos do jogo estão guardados neste navegador. Você já pode abrir o Dino mesmo sem internet.';
        }
      })
      .catch(() => {
        if (offlineReady) offlineReady.textContent = 'CACHE INDISPONÍVEL';
        if (offlineMessage) {
          offlineMessage.textContent = 'O jogo funciona enquanto esta página estiver aberta. Para guardar o modo offline, use um navegador com suporte a PWA e armazenamento local.';
        }
      });
  });
} else if (offlineReady) {
  offlineReady.textContent = 'NAVEGADOR INCOMPATÍVEL';
}

type InstallPromptEvent = Event & {
  prompt: () => Promise<void>;
};
let installPrompt: InstallPromptEvent | null = null;
const installButton = document.querySelector<HTMLButtonElement>('#install-button');

window.addEventListener('beforeinstallprompt', event => {
  event.preventDefault();
  installPrompt = event as InstallPromptEvent;
  if (installButton) installButton.hidden = false;
});

installButton?.addEventListener('click', async () => {
  if (!installPrompt) return;
  await installPrompt.prompt();
  installPrompt = null;
  installButton.hidden = true;
});

window.addEventListener('appinstalled', () => {
  if (installButton) installButton.hidden = true;
});

const fullscreenButton = document.querySelector<HTMLButtonElement>('#fullscreen-button');
fullscreenButton?.addEventListener('click', async () => {
  const target = document.querySelector<HTMLElement>('.game-card');
  if (!target) return;
  try {
    if (document.fullscreenElement) {
      await document.exitFullscreen();
    } else {
      await target.requestFullscreen();
    }
  } catch {
    // Fullscreen is an optional convenience; it does not affect gameplay.
  }
});