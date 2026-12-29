/** Картинка карты со страницы входа, перенесена из макета. */
export function DecorativeMap() {
  const blocks = [40, 240, 450, 670].flatMap((x, i) => [[40, 120], [210, 160], [410, 140]].map(([y, h]) => ({ x, y: y!, w: [170, 180, 190, 190][i]!, h: h! })));
  const line = (x1: number, y1: number, x2: number, y2: number, stroke: string, w: number, opacity = 1) =>
    <line key={`${x1}-${y1}-${x2}-${y2}-${w}`} x1={x1} y1={y1} x2={x2} y2={y2} stroke={stroke} strokeWidth={w} strokeLinecap="round" opacity={opacity} />;
  return (
    <svg viewBox="0 0 900 600" preserveAspectRatio="xMidYMid slice" className="w-full h-full block select-none" style={{ background: 'var(--map-bg)' }} aria-hidden>
      {blocks.map((b) => <rect key={`${b.x}-${b.y}`} x={b.x} y={b.y} width={b.w} height={b.h} rx={8} fill="var(--map-block)" />)}
      <rect x="370" y="130" width="110" height="55" rx="12" fill="var(--map-park)" />
      <rect x="605" y="425" width="90" height="65" rx="12" fill="var(--map-park)" />
      {[125, 330, 545, 765].map((x) => line(x, 0, x, 600, 'var(--map-road-minor)', 5))}
      {[100, 290, 485].map((y) => line(0, y, 900, y, 'var(--map-road-minor)', 5))}
      {line(0, 190, 900, 190, 'var(--map-road)', 14)}
      {line(225, 0, 225, 600, 'var(--map-road)', 12)}
      {line(0, 390, 900, 390, 'var(--map-road)', 12)}
      {line(435, 0, 435, 600, 'var(--map-road)', 12)}
      {line(655, 0, 655, 600, 'var(--map-road)', 11)}
      {line(150, 190, 435, 190, '#F59E0B', 5, 0.85)}
      {line(435, 190, 655, 190, '#EF4444', 5, 0.85)}
      {line(655, 190, 860, 190, '#22C55E', 5, 0.85)}
      {line(225, 120, 225, 390, '#22C55E', 5, 0.8)}
      {line(435, 190, 435, 420, '#F59E0B', 5, 0.8)}
      {line(435, 390, 720, 390, '#22C55E', 5, 0.8)}
      <path d="M 320 240 Q 480 270 640 420" fill="none" stroke="var(--brand-teal)" strokeWidth="5" strokeLinecap="round" strokeDasharray="10 6" opacity=".9" />
      <g transform="translate(484 303)">
        <circle r="18" fill="var(--brand-teal)" opacity=".22" className="pulse-ring" />
        <circle r="12" fill="var(--brand-teal)" stroke="#fff" strokeWidth="2.5" />
        <polygon points="0,-6 5,5 0,2 -5,5" fill="#fff" transform="rotate(115)" />
      </g>
    </svg>
  );
}
