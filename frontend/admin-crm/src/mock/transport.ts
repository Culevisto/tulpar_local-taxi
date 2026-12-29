import { config } from '../config';
import { getSettings, handle } from './server';

const wait = (ms: number, signal?: AbortSignal | null) => new Promise<void>((ok, no) => {
  const i = setTimeout(ok, ms);
  signal?.addEventListener('abort', () => { clearTimeout(i); no(new DOMException('Aborted', 'AbortError')); }, { once: true });
});

/** Замена fetch: тот же код приложения, но ответы даёт тестовый сервер. */
export const mockFetch: typeof fetch = async (input, init) => {
  const url = String(input);
  if (!url.startsWith(config.apiBaseUrl)) throw new TypeError(`Mock transport got an unexpected URL: ${url}`);
  await wait(getSettings().slow ? 3000 : 150 + Math.random() * 200, init?.signal);
  if (getSettings().offline) throw new TypeError('Failed to fetch');
  return handle(init?.method ?? 'GET', url.slice(config.apiBaseUrl.length), new Headers(init?.headers), (init?.body as string | undefined) ?? null);
};
