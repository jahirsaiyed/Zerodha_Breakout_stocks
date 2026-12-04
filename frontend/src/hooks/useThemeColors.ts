import { useMemo } from 'react'
import { useTheme } from '../contexts/theme'

/** Colours for SVG charts, which need real colour values rather than CSS variables. */
export interface ChartColors {
  accent: string
  grid: string
  axis: string
  zeroLine: string
  tooltipBg: string
  tooltipBorder: string
}

// Light Indigo values, used where CSS variables can't be read (e.g. tests).
const FALLBACK: ChartColors = {
  accent: '#6366f1', grid: '#f3f4f6', axis: '#9ca3af', zeroLine: '#e5e7eb', tooltipBg: '#ffffff', tooltipBorder: '#e5e7eb',
}

function readVar(style: CSSStyleDeclaration, name: string, fallback: string): string {
  const value = style.getPropertyValue(name).trim()
  return value ? `rgb(${value})` : fallback
}

/**
 * Reads the chart colours from the variables on <html>. Takes the theme and mode only so callers
 * re-read when they change; ThemeProvider has already applied them to <html> by then.
 */
function readChartColors(_theme: string, _mode: string): ChartColors {
  if (typeof window === 'undefined') return FALLBACK
  const style = getComputedStyle(document.documentElement)
  return {
    accent: readVar(style, '--accent-500', FALLBACK.accent),
    grid: readVar(style, '--gray-100', FALLBACK.grid),
    axis: readVar(style, '--gray-400', FALLBACK.axis),
    zeroLine: readVar(style, '--gray-200', FALLBACK.zeroLine),
    tooltipBg: readVar(style, '--surface', FALLBACK.tooltipBg),
    tooltipBorder: readVar(style, '--gray-200', FALLBACK.tooltipBorder),
  }
}

/** Chart colours for the active theme and mode; recomputed when either changes. */
export function useChartColors(): ChartColors {
  const { theme, resolvedMode } = useTheme()
  return useMemo(() => readChartColors(theme, resolvedMode), [theme, resolvedMode])
}
