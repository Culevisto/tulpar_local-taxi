import { expect, it } from 'vitest';
import { DEFAULT_PREFIXES } from '../src/api/types';
import { en } from '../src/i18n/en';
import { ky } from '../src/i18n/ky';
import { dayEnd, dayStart, formatDateTime, formatMoney, normalizePhone } from '../src/lib/util';
import { niceMax } from '../src/ui/charts';

it('деньги: только целые тыйыны', () => {
  expect(formatMoney(24500)).toBe('245 KGS'); expect(formatMoney(24550)).toBe('245.50 KGS'); expect(formatMoney(14850000)).toBe('148 500 KGS');
  expect(formatMoney(-5)).toBe('−0.05 KGS'); expect(formatMoney(1.5)).toBe('—'); expect(formatMoney(undefined)).toBe('—');
});
it('телефон', () => { for (const p of ['+996 700 12-34-56', '996700123456', '0700 (12) 34 56']) expect(normalizePhone(p)).toBe('+996700123456'); expect(normalizePhone('700123456')).toBeNull(); });
it('сутки по Бишкеку', () => { expect(dayStart('2026-12-18')).toBe('2026-12-17T18:00:00.000Z'); expect(dayEnd('2026-12-18')).toBe('2026-12-18T17:59:59.999Z'); expect(formatDateTime('2026-12-18T18:30:00Z', 'ky')).toBe('19.12.2026 · 00:30'); });
it('коды по умолчанию без повторов', () => expect(new Set(DEFAULT_PREFIXES).size).toBe(DEFAULT_PREFIXES.length));
it('ось графика', () => { expect(niceMax(0)).toBe(1); expect(niceMax(43)).toBe(50); expect(niceMax(210)).toBe(250); });
it('переводы: одинаковые ключи, пустых нет', () => {
  const flat = (o: object, p = ''): [string, string][] => Object.entries(o).flatMap(([k, v]) => (typeof v === 'object' ? flat(v as object, `${p}${k}.`) : [[p + k, v as string]]));
  const e = flat(en), k = flat(ky); expect(k.map((x) => x[0]).sort()).toEqual(e.map((x) => x[0]).sort()); expect([...e, ...k].filter((x) => !x[1])).toEqual([]);
});
