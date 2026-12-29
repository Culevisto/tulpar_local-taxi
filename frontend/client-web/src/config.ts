const env = import.meta.env;
const trim = (s: string) => s.replace(/\/+$/, '');

if (env.VITE_API_MODE && !['mock', 'live'].includes(env.VITE_API_MODE)) {
  throw new Error(`VITE_API_MODE must be "mock" or "live", got "${env.VITE_API_MODE}"`);
}

export const config = {
  // Без настройки сайт работает с настоящим сервером. Тестовый режим включается только явно: npm run dev:mock.
  isMock: env.VITE_API_MODE === 'mock',
  apiBaseUrl: trim(env.VITE_API_BASE_URL || 'http://localhost:8080/api/v1'),
  wsUrl: env.VITE_WS_URL || 'ws://localhost:8080/ws',
  // Карта OpenFreeMap: бесплатно, без ключа, подпись обязательна. Подойдёт любой источник в схеме OpenMapTiles.
  mapSourceUrl: env.VITE_MAP_SOURCE_URL || 'https://tiles.openfreemap.org/planet',
  mapGlyphsUrl: env.VITE_MAP_GLYPHS_URL || 'https://tiles.openfreemap.org/fonts/{fontstack}/{range}.pbf',
  hashRouter: env.VITE_HASH_ROUTER === 'true',
};
