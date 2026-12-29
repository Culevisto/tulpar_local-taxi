const env = import.meta.env;

/** Адреса из контракта, раздел 1.1. */
const SERVERS = {
  local: 'http://localhost:8080/api/v1/admin',
  prod: 'https://api.tulpar.kg/api/v1/admin',
} as const;

// Без настройки админка работает с настоящим сервером на этом компьютере. Тестовый режим включается только явно: npm run dev:mock.
const mode = env.VITE_API_MODE || 'local';
if (mode !== 'mock' && mode !== 'local' && mode !== 'prod') {
  throw new Error(`VITE_API_MODE must be "mock", "local" or "prod", got "${mode}"`);
}

export const config = {
  mode,
  isMock: mode === 'mock',
  apiBaseUrl: (env.VITE_API_BASE_URL || SERVERS[mode === 'mock' ? 'local' : mode]).replace(/\/+$/, ''),
  /** Сервер настоящей карты. Пусто = только встроенная схема. */
  mapUrl: (env.VITE_MAP_URL ?? 'https://tiles.openfreemap.org').replace(/\/+$/, ''),
  hashRouter: env.VITE_HASH_ROUTER === 'true',
};
/** Готовые логины на странице входа. Заполняются только в тестовом режиме. */
export const testLogin: { value: { users: string[]; password: string } | null } = { value: null };
/** Кому должен быть выдан токен (раздел 1.1). */
export const CRM_AUDIENCE = 'tulpar-crm';
