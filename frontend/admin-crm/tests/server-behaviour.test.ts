/** Поведение настоящего сервера, которого нет в схеме. Найдено при запуске бэкенда, проверяется здесь без него. */
import { describe, expect, it } from 'vitest';
import { detailToField } from '../src/api/http';
import type { TimeseriesPoint } from '../src/api/types';
import { fillBuckets, searchText } from '../src/lib/util';

describe('графики', () => {
  const p = (bucketStart: string): TimeseriesPoint => ({ bucketStart, tripsCompleted: 2, tripsCancelled: 1, revenueMinorUnits: 35200, avgCongestionRatio: 0.67, avgEtaErrorSeconds: 562 });
  it('дни без поездок возвращаются нулями, сутки по Бишкеку', () => {
    const r = fillBuckets([p('2026-12-28T18:00:00Z')], '2026-12-26T18:00:00Z', '2026-12-29T09:00:00Z', 'DAY');
    expect(r.map((x) => [x.bucketStart, x.tripsCompleted])).toEqual([['2026-12-26T18:00:00.000Z', 0], ['2026-12-27T18:00:00.000Z', 0], ['2026-12-28T18:00:00Z', 2]]);
    expect(r[0]!.avgEtaErrorSeconds).toBeNull();
  });
  it('часы', () => {
    const r = fillBuckets([p('2026-12-29T01:00:00Z')], '2026-12-28T18:00:00Z', '2026-12-29T02:30:00Z', 'HOUR');
    expect(r).toHaveLength(9); expect(r[7]!.tripsCompleted).toBe(2);
  });
});

it('поиск: начало номера приводится к виду, в котором его хранит сервер', () => {
  expect(['0555 98-76', '996 555 987 654', '+996555', '01KG 482', 'Chuy Ave 148', '9f04', '01234567890123', ' Azamat '].map(searchText))
    .toEqual(['+9965559876', '+996555987654', '+996555', '01KG 482', 'Chuy Ave 148', '9f04', '+9961234567890123', 'Azamat']);
});

it('ошибка, описанная только фразой, попадает к своему полю', () => {
  expect(detailToField('Staff account with this email already exists.')[0]).toMatchObject({ field: 'email', code: 'DUPLICATE_EMAIL' });
  expect(detailToField('quoteTtlSeconds must be in [60, 1800].')[0]).toMatchObject({ field: 'quoteTtlSeconds', code: 'OUT_OF_RANGE' });
  expect(detailToField('Something new')).toEqual([]);
});
