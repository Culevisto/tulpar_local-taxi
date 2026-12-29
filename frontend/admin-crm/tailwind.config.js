// Цвета и скругления взяты из макета «Tulpar — Admin CRM — Operations Portal».
const v = (name) => `color-mix(in srgb, var(${name}) calc(<alpha-value> * 100%), transparent)`;

/** @type {import('tailwindcss').Config} */
export default {
  content: ['./index.html', './src/**/*.{ts,tsx}'],
  darkMode: 'class',
  theme: {
    extend: {
      fontFamily: {
        sans: ['"Inter Variable"', 'Inter', '"Noto Sans"', 'system-ui', 'sans-serif'],
        mono: ['"JetBrains Mono Variable"', '"JetBrains Mono"', 'monospace'],
      },
      colors: {
        canvas: v('--bg-canvas'), surface: v('--bg-surface'), elevated: v('--bg-elevated'), bordercol: v('--border-col'),
        txt: v('--text-primary'), muted: v('--text-secondary'), brand: v('--brand-teal'), accent: v('--accent-blue'),
        women: v('--women-pink'), success: v('--color-success'), warning: v('--color-warning'), danger: v('--color-danger'),
      },
      borderRadius: { btn: '10px', card: '12px', modal: '14px' },
    },
  },
};
