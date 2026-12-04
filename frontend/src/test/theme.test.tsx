import { describe, it, expect, beforeEach, afterEach } from 'vitest'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { ThemeProvider } from '../contexts/ThemeProvider'
import { ThemeModeSwitch } from '../components/theme/ThemeModeSwitch'
import { ThemePicker } from '../components/theme/ThemePicker'
import {
  MODE_STORAGE_KEY, THEME_STORAGE_KEY, applyTheme, loadPreference, resolveMode,
} from '../lib/theme'

type Listener = () => void

/** A controllable matchMedia: `setDark` flips the device setting and notifies listeners. */
function mockMatchMedia(initiallyDark: boolean) {
  let dark = initiallyDark
  const listeners = new Set<Listener>()
  window.matchMedia = ((query: string) => ({
    get matches() { return dark },
    media: query, onchange: null,
    addEventListener: (_: string, l: Listener) => listeners.add(l),
    removeEventListener: (_: string, l: Listener) => listeners.delete(l),
    addListener: () => {}, removeListener: () => {}, dispatchEvent: () => false,
  })) as unknown as typeof window.matchMedia
  return { setDark(next: boolean) { dark = next; listeners.forEach(l => l()) } }
}

const root = document.documentElement
const originalMatchMedia = window.matchMedia

function renderControls() {
  return render(<ThemeProvider><ThemeModeSwitch /><ThemePicker /></ThemeProvider>)
}

beforeEach(() => {
  localStorage.clear()
  root.className = ''
  delete root.dataset.theme
})
afterEach(() => { window.matchMedia = originalMatchMedia })

describe('theme helpers', () => {
  it('resolves System against the device setting', () => {
    expect(resolveMode('system', true)).toBe('dark')
    expect(resolveMode('system', false)).toBe('light')
    expect(resolveMode('light', true)).toBe('light')
  })

  it('ignores unknown saved values', () => {
    localStorage.setItem(THEME_STORAGE_KEY, 'neon')
    localStorage.setItem(MODE_STORAGE_KEY, 'dim')
    expect(loadPreference()).toEqual({ theme: 'indigo', mode: 'system' })
  })

  it('marks <html> with the theme and the dark class', () => {
    applyTheme('ocean', 'dark', root)
    expect(root.dataset.theme).toBe('ocean')
    expect(root).toHaveClass('dark')
    applyTheme('ocean', 'light', root)
    expect(root).not.toHaveClass('dark')
  })
})

describe('ThemeProvider with the mode switch and theme picker', () => {
  it('starts on System and the Indigo theme', () => {
    mockMatchMedia(false)
    renderControls()
    expect(screen.getByRole('radio', { name: /system/i })).toHaveAttribute('aria-checked', 'true')
    expect(screen.getByRole('radio', { name: /indigo/i })).toHaveAttribute('aria-checked', 'true')
    expect(root.dataset.theme).toBe('indigo')
    expect(root).not.toHaveClass('dark')
  })

  it('switches to dark mode and remembers it', async () => {
    mockMatchMedia(false)
    renderControls()
    await userEvent.click(screen.getByRole('radio', { name: /dark/i }))
    expect(root).toHaveClass('dark')
    expect(localStorage.getItem(MODE_STORAGE_KEY)).toBe('dark')
  })

  it('follows the device while on System, but not once a mode is chosen', async () => {
    const device = mockMatchMedia(false)
    renderControls()
    device.setDark(true)
    expect(await screen.findByRole('radio', { name: /system/i })).toHaveAttribute('aria-checked', 'true')
    expect(root).toHaveClass('dark')

    await userEvent.click(screen.getByRole('radio', { name: /light/i }))
    device.setDark(true)
    expect(root).not.toHaveClass('dark')
  })

  it('changes and remembers the colour theme', async () => {
    mockMatchMedia(false)
    renderControls()
    await userEvent.click(screen.getByRole('radio', { name: /ocean/i }))
    expect(root.dataset.theme).toBe('ocean')
    expect(localStorage.getItem(THEME_STORAGE_KEY)).toBe('ocean')
    expect(screen.getByRole('radio', { name: /ocean/i })).toHaveAttribute('aria-checked', 'true')
  })

  it('restores the saved theme and mode on the next visit', () => {
    mockMatchMedia(false)
    localStorage.setItem(THEME_STORAGE_KEY, 'violet')
    localStorage.setItem(MODE_STORAGE_KEY, 'dark')
    renderControls()
    expect(root.dataset.theme).toBe('violet')
    expect(root).toHaveClass('dark')
  })
})
