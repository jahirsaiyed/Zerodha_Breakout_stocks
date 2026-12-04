import { createContext, useContext } from 'react'
import type { ResolvedMode, ThemeMode, ThemeName } from '../lib/theme'

export interface ThemeState {
  theme: ThemeName
  mode: ThemeMode
  /** The mode actually shown: `system` resolved against the device setting. */
  resolvedMode: ResolvedMode
  setTheme: (theme: ThemeName) => void
  setMode: (mode: ThemeMode) => void
}

export const ThemeContext = createContext<ThemeState | null>(null)

export function useTheme(): ThemeState {
  const state = useContext(ThemeContext)
  if (!state) throw new Error('useTheme must be used inside <ThemeProvider>')
  return state
}
