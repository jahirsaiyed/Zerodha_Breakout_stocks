/**
 * Every colour reads a CSS variable from src/styles/themes.css, so the active theme and mode
 * (set on <html> as data-theme and the `dark` class) recolour the whole app without dark: variants.
 */
const SHADES = [50, 100, 200, 300, 400, 500, 600, 700, 800, 900, 950]
const fromVars = name => ({
  ...Object.fromEntries(SHADES.map(s => [s, `rgb(var(--${name}-${s}) / <alpha-value>)`])),
  // Solid fills (buttons, dots): stay saturated in dark mode so white text on them stays readable.
  fill: `rgb(var(--${name}-fill) / <alpha-value>)`,
  'fill-hover': `rgb(var(--${name}-fill-hover) / <alpha-value>)`,
})

/** @type {import('tailwindcss').Config} */
export default {
  content: ['./index.html', './src/**/*.{ts,tsx}'],
  darkMode: 'class',
  theme: {
    colors: {
      transparent: 'transparent',
      current: 'currentColor',
      black: '#000',
      white: '#fff',
      /** Card and panel background: white in light mode, the dark neutral in dark mode. */
      surface: 'rgb(var(--surface) / <alpha-value>)',
      gray: fromVars('gray'),
      accent: fromVars('accent'),
      red: fromVars('red'),
      amber: fromVars('amber'),
      emerald: fromVars('emerald'),
      orange: fromVars('orange'),
      blue: fromVars('blue'),
    },
    extend: {},
  },
  plugins: [],
}
