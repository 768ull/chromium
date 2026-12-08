// Local strings used by Chromium's original Dino Runner outside chrome:// pages.
const strings: Record<string, string> = {
    dinoGameA11yAriaLabel: "Jogo do dinossauro do Chromium",
    dinoGameA11yDescription: "Toque para iniciar e pular os obstáculos",
    dinoGameA11yGameOver: "Fim de jogo",
    dinoGameA11yHighScore: "Pontuação máxima",
    dinoGameA11yJump: "Pular",
    dinoGameA11yStartGame: "Iniciar jogo",
    dinoGameA11ySpeedToggle: "Velocidade reduzida"
};

export const loadTimeData = {
    valueExists(key: string): boolean {
        return Object.prototype.hasOwnProperty.call(strings, key);
    },
    getString(key: string): string {
        return strings[key] ?? "";
    },
    getValue(key: string): string {
        return strings[key] ?? "";
    },
    getBoolean(_key: string): boolean {
        return false;
    }
};
