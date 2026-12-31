# Dino Runner Web

Página web instalável (PWA) baseada diretamente no jogo original do Chromium.

## O que usa do jogo original

- Os 19 módulos TypeScript originais do diretório `components/neterror/resources/dino_game/` são preservados em `src/dino/`.
- A página inicializa a classe original `Runner`; não substitui física, colisões, obstáculos, contador de distância ou estados do jogo.
- Os sprites 1x/2x e os três efeitos sonoros originais são os mesmos recursos do Chromium.
- Os únicos adaptadores são os dois módulos mínimos de compatibilidade para `assert` e `loadTimeData`, APIs normalmente fornecidas pela página interna do Chromium.

## Online e offline

O service worker guarda a página, o JavaScript compilado, o CSS, o manifesto e as imagens originais no primeiro acesso com conexão. Depois de a instalação do cache terminar, a página pode ser aberta sem internet no mesmo navegador. O navegador exige HTTPS ou localhost para service workers.

## Desenvolvimento

```sh
npm install
npm run dev
npm run build
npm run preview
```

O projeto usa Vite apenas para compilar o TypeScript original para JavaScript de navegador.