import { useCallback, useEffect, useMemo, useState } from 'react'
import type { ReactNode } from 'react'
import { ThemeContext, type ThemeState } from './theme'
import {
  DARK_QUERY, applyTheme, loadPreference, resolveMode, savePreference, systemPrefersDark,
  type ThemeMode, type ThemeName,
} from '../lib/theme'

interface Preference { theme: ThemeName; mode: ThemeMode; prefersDark: boolean }

/** Applies and saves straight away, so anything rendered next already sees the new colours. */
function commit(next: Preference): Preference {
  applyTheme(next.theme, resolveMode(next.mode, next.prefersDark))
  savePreference(next.theme, next.mode)
  return next
}

/** Holds the colour theme and light/dark/system mode, saves them, and applies them to <html>. */
export function ThemeProvider({ children }: { children: ReactNode }) {
  const [pref, setPref] = useState<Preference>(() => commit({ ...loadPreference(), prefersDark: systemPrefersDark() }))

  // Track the device's light/dark setting so "System" follows it live.
  useEffect(() => {
    if (typeof window.matchMedia !== 'function') return
    const mql = window.matchMedia(DARK_QUERY)
    const onChange = () => setPref(p => commit({ ...p, prefersDark: mql.matches }))
    mql.addEventListener('change', onChange)
    return () => mql.removeEventListener('change', onChange)
  }, [])

  const setTheme = useCallback((theme: ThemeName) => setPref(p => commit({ ...p, theme })), [])
  const setMode = useCallback((mode: ThemeMode) => setPref(p => commit({ ...p, mode })), [])

  const value = useMemo<ThemeState>(() => ({
    theme: pref.theme,
    mode: pref.mode,
    resolvedMode: resolveMode(pref.mode, pref.prefersDark),
    setTheme,
    setMode,
  }), [pref, setTheme, setMode])

  return <ThemeContext.Provider value={value}>{children}</ThemeContext.Provider>
}
