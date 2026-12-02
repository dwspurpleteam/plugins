import { defineConfig } from 'vite';
import { fileURLToPath } from 'node:url';

export default defineConfig({
  base: './',
  resolve: {
    alias: {
      '@dwspurpleteam/plugin-frontend-sdk': fileURLToPath(
        new URL('../../../frontend-sdk/src/index.ts', import.meta.url),
      ),
    },
  },
});
