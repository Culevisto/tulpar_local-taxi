import { ROADS } from '../map/roads';

const COLORS = ['#22C55E', '#22C55E', '#F59E0B', '#22C55E', '#EF4444', '#F59E0B', '#22C55E'];
const N = 256;
/** Мировые координаты от 0 до 1 (Web Mercator). */
const project = (p: { lat: number; lng: number }): [number, number] => {
  const s = Math.sin((p.lat * Math.PI) / 180);
  return [(p.lng + 180) / 360, 0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI)];
};
const LINES = ROADS.filter((r) => r.rank <= 2).map((r) => {
  const points = r.points.map(project), xs = points.map((p) => p[0]), ys = points.map((p) => p[1]);
  // Цвет выдуман, но постоянен для квартала, чтобы соседние плитки совпадали.
  const cell = Math.floor(points[0]![0] * 90_000) + Math.floor(points[0]![1] * 90_000) * 3;
  return { points, rank: r.rank, color: COLORS[cell % COLORS.length]!, x0: Math.min(...xs), x1: Math.max(...xs), y0: Math.min(...ys), y1: Math.max(...ys) };
});

/** Рисует тестовую плитку пробок по настоящим улицам, в тех же координатах z/x/y, что и сервер. */
export async function drawTrafficTile(z: number, x: number, y: number): Promise<Blob | null> {
  const c = document.createElement('canvas'); c.width = c.height = N;
  const g = c.getContext('2d')!, k = 2 ** z, pad = 0.05;
  g.lineCap = 'round'; g.lineJoin = 'round'; g.globalAlpha = 0.85;
  for (const l of LINES) {
    if (z < 13 && l.rank === 2) continue;
    if (l.x1 * k < x - pad || l.x0 * k > x + 1 + pad || l.y1 * k < y - pad || l.y0 * k > y + 1 + pad) continue;
    g.lineWidth = Math.max(1.5, (l.rank === 2 ? 2 : 3) * 1.3 ** (z - 13)); g.strokeStyle = l.color;
    g.beginPath();
    l.points.forEach(([px, py], i) => (i ? g.lineTo : g.moveTo).call(g, (px * k - x) * N, (py * k - y) * N));
    g.stroke();
  }
  return new Promise((r) => c.toBlob(r, 'image/png'));
}
