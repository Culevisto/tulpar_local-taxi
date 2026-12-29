type L10n = { en: string; ky: string };

/** Схема главных улиц. Координаты примерные, это не навигационная карта. */
export const AVENUES_H: { name: L10n; lat: number; from: number; to: number; major?: boolean }[] = [
  { name: { en: 'Jibek Jolu Ave', ky: 'Жибек Жолу пр.' }, lat: 42.8880, from: 74.5000, to: 74.6900, major: true },
  { name: { en: 'Frunze St', ky: 'Фрунзе көч.' }, lat: 42.8792, from: 74.5550, to: 74.6500 },
  { name: { en: 'Chuy Ave', ky: 'Чүй пр.' }, lat: 42.8757, from: 74.4700, to: 74.7000, major: true },
  { name: { en: 'Toktogul St', ky: 'Токтогул көч.' }, lat: 42.8722, from: 74.5550, to: 74.6400 },
  { name: { en: 'Moskovskaya St', ky: 'Москва көч.' }, lat: 42.8697, from: 74.5400, to: 74.6400 },
  { name: { en: 'Gorky St', ky: 'Горький көч.' }, lat: 42.8570, from: 74.5600, to: 74.6700, major: true },
  { name: { en: 'Akhunbaev St', ky: 'Ахунбаев көч.' }, lat: 42.8430, from: 74.5400, to: 74.6700, major: true },
  { name: { en: 'Yuzhnaya Magistral', ky: 'Түштүк Магистраль' }, lat: 42.8215, from: 74.5400, to: 74.6700, major: true },
];
export const AVENUES_V: { name: L10n; lng: number; from: number; to: number; major?: boolean }[] = [
  { name: { en: 'Fuchik St', ky: 'Фучик көч.' }, lng: 74.5560, from: 42.8570, to: 42.9100 },
  { name: { en: 'Molodaya Gvardiya Blvd', ky: 'Жаш Гвардия бул.' }, lng: 74.5760, from: 42.8650, to: 42.8980 },
  { name: { en: 'Manas Ave', ky: 'Манас пр.' }, lng: 74.5868, from: 42.8100, to: 42.8950, major: true },
  { name: { en: 'Erkindik Blvd', ky: 'Эркиндик бул.' }, lng: 74.6055, from: 42.8642, to: 42.8850 },
  { name: { en: 'Abdrakhmanov St', ky: 'Абдрахманов көч.' }, lng: 74.6118, from: 42.8150, to: 42.9000, major: true },
  { name: { en: 'Shabdan Baatyr St', ky: 'Шабдан Баатыр көч.' }, lng: 74.6340, from: 42.8150, to: 42.8900, major: true },
  { name: { en: 'Alma-Atinskaya St', ky: 'Алматы көч.' }, lng: 74.6520, from: 42.8400, to: 42.9300 },
];
export const PARKS: { bounds: [[number, number], [number, number]] }[] = [
  { bounds: [[42.8765, 74.6063], [42.8790, 74.6112]] },
  { bounds: [[42.8795, 74.5875], [42.8850, 74.5960]] },
  { bounds: [[42.8230, 74.5990], [42.8390, 74.6110]] },
  { bounds: [[42.8890, 74.6400], [42.9150, 74.6620]] },
];
