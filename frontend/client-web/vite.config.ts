import react from '@vitejs/plugin-react';
import type { PluginOption } from 'vite';
import { defineConfig } from 'vitest/config';
import { viteSingleFile } from 'vite-plugin-singlefile';

// `vite build` собирает обычный сайт в dist/.
// `vite build --mode preview` собирает один файл dist-preview/index.html (см. .env.preview).
export default defineConfig(({ mode }) => {
  const single = mode === 'preview';
  return {
    plugins: [react(), ...(single ? [viteSingleFile() as PluginOption] : [])],
    // Порт жёсткий: бэкенд разрешает запросы только с адресов из TULPAR_CLIENT_CORS_ORIGINS.
    server: { port: 5173, strictPort: true },
    preview: { port: 5173, strictPort: true },
    test: { environment: 'jsdom' },
    build: { outDir: single ? 'dist-preview' : 'dist', chunkSizeWarningLimit: 1600 },
  };
});
