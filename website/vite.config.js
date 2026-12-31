import { defineConfig } from 'vite';
import { dirname, resolve } from 'node:path';
import { existsSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

const projectRoot = dirname(fileURLToPath(import.meta.url));

export default defineConfig({
  base: '/',
  resolve: {
    alias: [
      {
        find: 'chrome://resources/js/assert.js',
        replacement: resolve(projectRoot, 'src/chromium/assert.ts')
      },
      {
        find: 'chrome://resources/js/load_time_data.js',
        replacement: resolve(projectRoot, 'src/chromium/load_time_data.ts')
      }
    ]
  },
  plugins: [{
    name: 'chromium-js-imports-to-typescript',
    enforce: 'pre',
    resolveId(source, importer) {
      if (!importer || !importer.includes('/src/dino/') ||
          !source.startsWith('.') || !source.endsWith('.js')) {
        return null;
      }
      const typescriptPath = resolve(dirname(importer), source.slice(0, -3) + '.ts');
      return existsSync(typescriptPath) ? typescriptPath : null;
    }
  }],
  build: {
    cssCodeSplit: false,
    rollupOptions: {
      output: {
        entryFileNames: 'assets/game.js',
        chunkFileNames: 'assets/[name].js',
        assetFileNames: (assetInfo) =>
          assetInfo.name && assetInfo.name.endsWith('.css')
            ? 'assets/game.css'
            : 'assets/[name][extname]'
      }
    }
  }
});