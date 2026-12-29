import { config, CRM_AUDIENCE } from '../config';
import { serverNow, syncClock, tabStorage, uuid } from '../lib/util';
import type { ErrorCode, FieldError, Locale, Problem, StaffLoginResponse, StaffView, Tokens } from './types';

export class ApiError extends Error {
  constructor(
    readonly status: number,
    /** NETWORK — ответа не было совсем. UNKNOWN — ответ не в формате problem+json. */
    readonly code: ErrorCode | 'NETWORK' | 'UNKNOWN',
    message: string,
    readonly fieldErrors: FieldError[] = [],
    readonly traceId: string | null = null,
    /** Момент, раньше которого повторять нельзя (Retry-After), по часам сервера. */
    readonly retryAt: number | null = null,
  ) { super(message); }
}
export const toApiError = (e: unknown): ApiError =>
  e instanceof ApiError ? e : new ApiError(0, 'UNKNOWN', e instanceof Error ? e.message : String(e));

// ---------------------------------------------------------------- токены (раздел 1.4)
// accessToken живёт только в памяти. refreshToken и карточка сотрудника лежат в sessionStorage: вход переживает
// обновление страницы, но исчезает вместе с вкладкой. Cookie не используются.
const KEY = 'tulpar.crm.session';
interface Saved { refreshToken: string; me: StaffView }
type Lost = ErrorCode | 'WRONG_AUDIENCE' | null;
let access: { token: string; expiresAt: number } | null = null;
let saved: Saved | null = read();
let onLost: (reason: Lost) => void = () => {};
let locale: Locale = 'en';

function read(): Saved | null {
  try { const s = JSON.parse(tabStorage.get(KEY) ?? 'null') as Saved | null; return s?.refreshToken && s.me ? s : null; } catch { return null; }
}
function write(s: Saved | null) { saved = s; if (s) tabStorage.set(KEY, JSON.stringify(s)); else tabStorage.remove(KEY); }

/** Содержимое JWT без проверки подписи: только чтобы узнать aud и время выдачи. Проверяет токен всегда сервер. */
export function jwtClaims(token: string): Record<string, unknown> | null {
  try {
    const b = token.split('.')[1]!.replace(/-/g, '+').replace(/_/g, '/');
    return JSON.parse(new TextDecoder().decode(Uint8Array.from(atob(b), (c) => c.charCodeAt(0)))) as Record<string, unknown>;
  } catch { return null; }
}
function hasCrmAudience(token: string): boolean {
  const aud = jwtClaims(token)?.aud;
  return aud === undefined || (Array.isArray(aud) ? aud : [aud]).includes(CRM_AUDIENCE);
}
// Копия вкладки («Дублировать») получает тот же refreshToken. Чтобы вкладки не потратили его дважды, новый токен
// сразу передаётся остальным вкладкам с тем же входом.
const channel = typeof BroadcastChannel === 'undefined' ? null : new BroadcastChannel('tulpar-crm-session');
if (channel) {
  channel.onmessage = (e: MessageEvent<{ old: string; tokens: Tokens | null }>) => {
    if (!saved || saved.refreshToken !== e.data.old) return;
    if (e.data.tokens) store(e.data.tokens, saved.me); else drop(null);
  };
}
function store(t: Tokens, me: StaffView) {
  // Сервер пока не открывает заголовок Date для чтения из браузера, поэтому часы сверяем по времени выдачи токена.
  // Иначе на компьютере со спешащими часами токен обновлялся бы перед каждым запросом.
  const iat = jwtClaims(t.accessToken)?.iat, now = Date.now();
  if (typeof iat === 'number') syncClock(new Date(iat * 1000).toUTCString(), now - 5000, now);
  access = { token: t.accessToken, expiresAt: Date.parse(t.accessTokenExpiresAt) };
  write({ refreshToken: t.refreshToken, me });
}
function drop(reason: Lost) { access = null; write(null); onLost(reason); }

export const session = {
  me: () => saved?.me ?? null,
  accessToken: () => access?.token ?? null,
  refreshToken: () => saved?.refreshToken ?? null,
  onLost(cb: (reason: Lost) => void) { onLost = cb; },
  setLocale(l: Locale) { locale = l; },
  clear() { access = null; write(null); },
};

let transport: typeof fetch = (input, init) => fetch(input, init);
export const setTransport = (f: typeof fetch) => { transport = f; };

export interface Options { method?: string; body?: unknown; signal?: AbortSignal; timeoutMs?: number }

async function send(path: string, o: Options, token: string | null): Promise<Response> {
  const headers: Record<string, string> = { 'Accept-Language': locale, 'X-Request-Id': uuid() };
  if (o.body !== undefined) headers['Content-Type'] = 'application/json';
  if (token) headers.Authorization = `Bearer ${token}`;
  const timeout = AbortSignal.timeout(o.timeoutMs ?? 20_000), sentAt = Date.now();
  try {
    const res = await transport(config.apiBaseUrl + path, {
      method: o.method ?? 'GET', headers, credentials: 'omit',
      body: o.body === undefined ? undefined : JSON.stringify(o.body),
      signal: o.signal ? AbortSignal.any([o.signal, timeout]) : timeout,
    });
    syncClock(res.headers.get('Date'), sentAt);
    return res;
  } catch (e) {
    if (o.signal?.aborted) throw e;
    throw new ApiError(0, 'NETWORK', 'No response from server');
  }
}

/** Retry-After бывает числом секунд или датой. */
export function parseRetryAfter(v: string | null): number | null {
  if (!v) return null;
  if (/^\d+$/.test(v.trim())) return serverNow() + Number(v) * 1000;
  const t = Date.parse(v);
  return Number.isNaN(t) ? null : t;
}
/**
 * Часть проверок сервер описывает только английской фразой в detail, без fieldErrors. Превращаем такие фразы в ошибку
 * нужного поля, чтобы человек видел её рядом с полем и на своём языке. Незнакомые фразы не трогаем.
 */
const DETAILS: [RegExp, string | null, string][] = [
  [/^Staff account with this email already exists/, 'email', 'DUPLICATE_EMAIL'],
  [/^User not found for phone/, 'phone', 'NO_SUCH_USER'],
  [/^Driver must submit license and vehicle/, 'approveVehicle', 'NO_APPLICATION'],
  [/^(commissionRatePercent|dispatchOfferTimeoutSeconds|quoteTtlSeconds) must be in/, null, 'OUT_OF_RANGE'],
];
export function detailToField(detail: string): FieldError[] {
  for (const [re, field, code] of DETAILS) { const m = re.exec(detail); if (m) return [{ field: field ?? m[1]!, code, message: detail }]; }
  return [];
}
async function parseError(res: Response): Promise<ApiError> {
  const retryAt = parseRetryAfter(res.headers.get('Retry-After'));
  try {
    const p = (await res.json()) as Partial<Problem>;
    if (p.errorCode) return new ApiError(res.status, p.errorCode, p.detail ?? p.title ?? '', p.fieldErrors?.length ? p.fieldErrors : detailToField(p.detail ?? ''), p.traceId ?? null, retryAt);
  } catch { /* тело не JSON */ }
  const byStatus: Record<number, ErrorCode> = { 401: 'UNAUTHORIZED', 403: 'FORBIDDEN', 404: 'RESOURCE_NOT_FOUND', 429: 'RATE_LIMIT_EXCEEDED' };
  return new ApiError(res.status, byStatus[res.status] ?? 'UNKNOWN', `HTTP ${res.status}`, [], res.headers.get('X-Request-Id'), retryAt);
}

// ---------------------------------------------------------------- вход, обновление, выход (раздел 9.1)
export async function login(email: string, password: string): Promise<StaffView> {
  const res = await send('/auth/login', { method: 'POST', body: { email, password } }, null);
  if (!res.ok) throw await parseError(res);
  const r = (await res.json()) as StaffLoginResponse;
  if (!hasCrmAudience(r.accessToken)) throw new ApiError(403, 'FORBIDDEN', `Token audience is not ${CRM_AUDIENCE}`);
  if (r.staff?.role !== 'ADMIN' && r.staff?.role !== 'MANAGER') throw new ApiError(403, 'FORBIDDEN', 'Not a staff account');
  store(r, r.staff);
  return r.staff;
}

/** На устройстве токены стираются сразу. Сервер требует для выхода действующий accessToken, поэтому истёкший сначала обновляем. */
export async function logout(): Promise<void> {
  await refreshing?.catch(() => undefined);
  let refreshToken = session.refreshToken(), token = access && access.expiresAt - serverNow() > 10_000 ? access.token : null;
  session.clear();
  if (!refreshToken) return;
  channel?.postMessage({ old: refreshToken, tokens: null });
  try {
    if (!token) {
      const res = await send('/auth/refresh', { method: 'POST', body: { refreshToken } }, null);
      if (!res.ok) return; // вход уже недействителен
      const t = (await res.json()) as Tokens;
      token = t.accessToken; refreshToken = t.refreshToken;
    }
    await send('/auth/logout', { method: 'POST', body: { refreshToken } }, token);
  } catch { /* сбой сети выходу не мешает */ }
}

// Повторное использование старого refreshToken отзывает всю семью токенов, поэтому обновление идёт строго
// по одному: внутри вкладки через общий Promise, между вкладками через navigator.locks.
let refreshing: Promise<string> | null = null;
async function doRefresh(before: string | null): Promise<string> {
  await new Promise((r) => setTimeout(r, 0)); // даём дойти сообщению от другой вкладки
  if (access && access.token !== before && access.expiresAt - serverNow() > 10_000) return access.token;
  const s = saved;
  if (!s) throw new ApiError(401, 'REFRESH_TOKEN_INVALID', 'No refresh token');
  const res = await send('/auth/refresh', { method: 'POST', body: { refreshToken: s.refreshToken } }, null);
  if (!res.ok) {
    const err = await parseError(res);
    if ((err.status === 401 || err.status === 403) && saved?.refreshToken === s.refreshToken) {
      drop(err.code === 'ACCOUNT_BLOCKED' ? 'ACCOUNT_BLOCKED' : 'REFRESH_TOKEN_INVALID');
    }
    throw err;
  }
  const t = (await res.json()) as Tokens;
  if (saved?.refreshToken !== s.refreshToken) throw new ApiError(401, 'REFRESH_TOKEN_INVALID', 'Signed out'); // вышли, пока ждали
  if (!hasCrmAudience(t.accessToken)) { drop('WRONG_AUDIENCE'); throw new ApiError(403, 'FORBIDDEN', 'Wrong token audience'); }
  store(t, s.me);
  channel?.postMessage({ old: s.refreshToken, tokens: t });
  return t.accessToken;
}
export function refreshAccessToken(): Promise<string> {
  const before = access?.token ?? null;
  refreshing ??= (globalThis.navigator?.locks
    ? (navigator.locks.request('tulpar-crm-refresh', () => doRefresh(before)) as Promise<string>)
    : doRefresh(before)
  ).finally(() => { refreshing = null; });
  return refreshing;
}
async function getAccessToken(): Promise<string> {
  if (access && access.expiresAt - serverNow() > 10_000) return access.token;
  return refreshAccessToken();
}

// ---------------------------------------------------------------- запросы
/** Запрос с авторизацией: при 401 один раз обновляет токен и повторяет запрос. */
export async function rawRequest(path: string, o: Options = {}): Promise<Response> {
  const token = await getAccessToken();
  let res = await send(path, o, token);
  if (res.status === 401) {
    // Пока ждали ответа, токен мог обновить другой запрос.
    const fresh = access && access.token !== token ? access.token : await refreshAccessToken();
    res = await send(path, o, fresh);
  }
  if (!res.ok) {
    const err = await parseError(res);
    if (err.code === 'ACCOUNT_BLOCKED') drop('ACCOUNT_BLOCKED');
    else if (err.status === 401) drop('UNAUTHORIZED');
    throw err;
  }
  return res;
}
/** 204 No Content приходит без тела. */
export async function request<T>(path: string, o: Options = {}): Promise<T> {
  const text = await (await rawRequest(path, o)).text();
  if (!text) return undefined as T;
  try { return JSON.parse(text) as T; } catch { throw new ApiError(200, 'UNKNOWN', 'Response is not JSON'); }
}
