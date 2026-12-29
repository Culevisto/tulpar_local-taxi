import { config } from '../config';
import { jwtIssuedAt, serverNow, storage, syncClock, uuid } from '../lib/util';
import type { ErrorCode, FieldError, Locale, Problem, Tokens } from './types';

export class ApiError extends Error {
  constructor(
    readonly status: number,
    /** NETWORK — ответа не было совсем. UNKNOWN — ответ не в формате problem+json. */
    readonly code: ErrorCode | 'NETWORK' | 'UNKNOWN',
    message: string,
    readonly fieldErrors: FieldError[] = [],
    readonly traceId: string | null = null,
    readonly retryAfterSeconds: number | null = null,
  ) { super(message); }
}
export const toApiError = (e: unknown): ApiError =>
  e instanceof ApiError ? e : new ApiError(0, 'UNKNOWN', e instanceof Error ? e.message : String(e));

// ---------------------------------------------------------------- токены (раздел 1.4)
// accessToken живёт только в памяти. refreshToken хранится в localStorage, чтобы вход переживал перезагрузку.
const REFRESH_KEY = 'tulpar.refreshToken';
let access: { token: string; expiresAt: number } | null = null;
let onSessionLost: (reason: ErrorCode) => void = () => {};
let locale: Locale = 'en';

export const session = {
  hasRefreshToken: () => storage.get(REFRESH_KEY) !== null,
  refreshToken: () => storage.get(REFRESH_KEY),
  /** sentAt — когда ушёл запрос. Время выпуска токена сверяет наши часы с сервером (см. syncClock). */
  save(t: Tokens, sentAt?: number) {
    if (sentAt !== undefined) syncClock(jwtIssuedAt(t.accessToken), sentAt);
    access = { token: t.accessToken, expiresAt: Date.parse(t.accessTokenExpiresAt) };
    storage.set(REFRESH_KEY, t.refreshToken);
  },
  clear() { access = null; storage.remove(REFRESH_KEY); },
  onLost(cb: (reason: ErrorCode) => void) { onSessionLost = cb; },
  setLocale(l: Locale) { locale = l; },
};

let transport: typeof fetch = (input, init) => fetch(input, init);
export const setTransport = (f: typeof fetch) => { transport = f; };

interface Options { method?: string; body?: unknown; auth?: boolean; idempotencyKey?: string; signal?: AbortSignal }

async function send(path: string, o: Options, token: string | null): Promise<Response> {
  const headers: Record<string, string> = { 'Accept-Language': locale, 'X-Request-Id': uuid() };
  if (o.body !== undefined) headers['Content-Type'] = 'application/json';
  if (token) headers.Authorization = `Bearer ${token}`;
  if (o.idempotencyKey) headers['Idempotency-Key'] = o.idempotencyKey;
  const timeout = AbortSignal.timeout(20_000), sentAt = Date.now();
  try {
    const res = await transport(config.apiBaseUrl + path, {
      method: o.method ?? 'GET', headers,
      body: o.body === undefined ? undefined : JSON.stringify(o.body),
      signal: o.signal ? AbortSignal.any([o.signal, timeout]) : timeout,
    });
    // На другом домене Date виден, только если сервер его открыл (Access-Control-Expose-Headers). Сейчас не открыт.
    syncClock(Date.parse(res.headers.get('Date') ?? ''), sentAt);
    return res;
  } catch (e) {
    if (o.signal?.aborted) throw e;
    throw new ApiError(0, 'NETWORK', 'No response from server');
  }
}

async function parseError(res: Response): Promise<ApiError> {
  const ra = Number(res.headers.get('Retry-After'));
  const retryAfter = Number.isFinite(ra) && ra > 0 ? ra : null;
  try {
    const p = (await res.json()) as Partial<Problem>;
    if (p.errorCode) return new ApiError(res.status, p.errorCode, p.detail ?? p.title ?? '', p.fieldErrors ?? [], p.traceId ?? null, retryAfter);
  } catch { /* тело не JSON */ }
  return new ApiError(res.status, 'UNKNOWN', `HTTP ${res.status}`, [], res.headers.get('X-Request-Id'), retryAfter);
}

// ---------------------------------------------------------------- обновление токена
// Повторное использование старого refreshToken отзывает всю семью токенов, поэтому обновление идёт строго
// по одному: внутри вкладки через общий Promise, между вкладками через navigator.locks.
let refreshing: Promise<string> | null = null;

async function doRefresh(): Promise<string> {
  const current = session.refreshToken();
  if (!current) throw new ApiError(401, 'REFRESH_TOKEN_INVALID', 'No refresh token');
  const sentAt = Date.now();
  const res = await send('/auth/refresh', { method: 'POST', body: { refreshToken: current } }, null);
  if (!res.ok) {
    const err = await parseError(res);
    if (err.status === 401 || err.status === 403) {
      session.clear();
      onSessionLost(err.code === 'ACCOUNT_BLOCKED' ? 'ACCOUNT_BLOCKED' : 'REFRESH_TOKEN_INVALID');
    }
    throw err;
  }
  const t = (await res.json()) as Tokens;
  session.save(t, sentAt);
  return t.accessToken;
}

export function refreshAccessToken(): Promise<string> {
  refreshing ??= (navigator.locks
    ? (navigator.locks.request('tulpar-refresh', doRefresh) as Promise<string>)
    : doRefresh()
  ).finally(() => { refreshing = null; });
  return refreshing;
}

/** Действующий accessToken; заранее обновляет тот, что вот-вот истечёт. */
export async function getAccessToken(): Promise<string> {
  if (access && access.expiresAt - serverNow() > 10_000) return access.token;
  return refreshAccessToken();
}

/** Запрос с авторизацией: при 401 UNAUTHORIZED один раз обновляет токен и повторяет запрос. */
export async function rawRequest(path: string, o: Options = {}): Promise<Response> {
  if (o.auth === false) {
    const res = await send(path, o, null);
    if (!res.ok) throw await parseError(res);
    return res;
  }
  const token = await getAccessToken();
  let res = await send(path, o, token);
  if (res.status === 401) {
    // Пока ждали ответа, токен мог обновить другой запрос.
    const fresh = access && access.token !== token ? access.token : await refreshAccessToken();
    res = await send(path, o, fresh);
  }
  if (!res.ok) {
    const err = await parseError(res);
    if (err.code === 'ACCOUNT_BLOCKED') { session.clear(); onSessionLost('ACCOUNT_BLOCKED'); }
    throw err;
  }
  return res;
}

export async function request<T>(path: string, o: Options = {}): Promise<T> {
  const res = await rawRequest(path, o);
  return (res.status === 204 ? undefined : await res.json()) as T;
}
