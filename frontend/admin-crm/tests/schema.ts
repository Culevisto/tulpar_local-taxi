/** Сверка запросов и ответов со схемой бэкенда. Общая часть для contract.test.ts (тестовый сервер) и live.test.ts (настоящий). */
import spec from '../contract/openapi-generated.json';

export interface Schema { $ref?: string; type?: string; format?: string; enum?: string[]; properties?: Record<string, Schema>; required?: string[]; items?: Schema; minLength?: number; maxLength?: number }
export interface Operation { parameters?: { name: string; in: string; required?: boolean; schema: Schema }[]; requestBody?: { content: Record<string, { schema: Schema }> }; responses: Record<string, { content?: Record<string, { schema: Schema }> }> }
export const paths = spec.paths as unknown as Record<string, Record<string, Operation>>, schemas = spec.components.schemas as unknown as Record<string, Schema>;
const deref = (s: Schema): Schema => (s.$ref ? schemas[s.$ref.split('/').at(-1)!]! : s);
const FORMAT: Record<string, RegExp> = { uuid: /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/, 'date-time': /^\d{4}-\d\d-\d\dT[\d:.]+Z$/, date: /^\d{4}-\d\d-\d\d$/ };

/** request: поля могут отсутствовать, кроме обязательных. response: сервер присылает все поля схемы, пустые — как null. */
export function check(schema: Schema, v: unknown, at: string, kind: 'request' | 'response', out: string[]) {
  const s = deref(schema);
  if (v === null) { if (kind === 'request' && at.includes('*')) out.push(`${at}: null`); return; }
  if (s.enum && !s.enum.includes(v as string)) out.push(`${at}: ${String(v)} нет в enum`);
  if (s.type === 'array') { if (!Array.isArray(v)) out.push(`${at}: не массив`); else v.forEach((x) => check(s.items!, x, `${at}[]`, kind, out)); return; }
  if (s.properties) {
    if (typeof v !== 'object') { out.push(`${at}: не объект`); return; }
    const o = v as Record<string, unknown>;
    for (const k of Object.keys(o)) if (!s.properties[k]) out.push(`${at}.${k}: лишнее поле`);
    for (const k of kind === 'request' ? s.required ?? [] : Object.keys(s.properties)) if (o[k] === undefined || (kind === 'request' && o[k] === null)) out.push(`${at}.${k}: нет поля`);
    for (const [k, x] of Object.entries(o)) if (s.properties[k] && x !== undefined) check(s.properties[k], x, `${at}.${k}`, kind, out);
    return;
  }
  if (s.type === 'integer' && !Number.isInteger(v)) out.push(`${at}: не целое число`);
  if (s.type === 'number' && typeof v !== 'number') out.push(`${at}: не число`);
  if ((s.type === 'string' || s.type === 'boolean') && typeof v !== s.type) out.push(`${at}: не ${s.type}`);
  if (typeof v === 'string') {
    if (s.format && FORMAT[s.format] && !FORMAT[s.format]!.test(v)) out.push(`${at}: «${v}» не ${s.format}`);
    if (v.length < (s.minLength ?? 0) || v.length > (s.maxLength ?? Infinity)) out.push(`${at}: длина ${v.length}`);
  }
}

export const PREFIX = '/api/v1/admin';
/** Оборачивает сервер: каждое расхождение со схемой попадает в problems, каждый адрес — в used. */
export function watch(server: typeof fetch, problems: string[], used: Set<string>): typeof fetch {
  return async (input, init) => {
    const url = new URL(String(input)), method = (init?.method ?? 'GET').toLowerCase(), at = `${method.toUpperCase()} ${url.pathname.slice(PREFIX.length)}`;
    const path = Object.keys(paths).find((p) => paths[p]![method] && new RegExp(`^${p.replace(/\{\w+\}/g, '[^/]+')}$`).test(url.pathname));
    const res = await server(input, init);
    if (!path) { problems.push(`${at}: такого адреса нет в схеме`); return res; }
    const op = paths[path]![method]!, query = (op.parameters ?? []).filter((p) => p.in === 'query');
    used.add(`${method.toUpperCase()} ${path.slice(PREFIX.length)}`);
    for (const [k, v] of url.searchParams) {
      const p = query.find((x) => x.name === k);
      if (!p) problems.push(`${at}: параметра ${k} нет в схеме`); else check(p.schema, /^(integer|number|boolean)$/.test(p.schema.type ?? '') ? JSON.parse(v) : v, `${at}?${k}`, 'request', problems);
    }
    for (const p of query) if (p.required && !url.searchParams.has(p.name)) problems.push(`${at}: нет обязательного параметра ${p.name}`);
    const body = op.requestBody?.content['application/json']?.schema;
    if (!body !== !init?.body) problems.push(`${at}: тело запроса ${body ? 'обязательно' : 'не предусмотрено'}`);
    if (res.ok && body && init?.body) check(body, JSON.parse(init.body as string), at, 'request', problems);
    const expected = op.responses[res.status];
    if (!expected && res.status < 400) { problems.push(`${at}: ответа ${res.status} нет в схеме`); return res; }
    const out = Object.values(expected?.content ?? {})[0]?.schema;
    if (out && !path.endsWith('/export')) check(out, await res.clone().json(), `${at} → `, 'response', problems);
    return res;
  };
}
