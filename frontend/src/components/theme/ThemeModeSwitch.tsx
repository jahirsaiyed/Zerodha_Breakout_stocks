import { useTheme } from '../../contexts/theme'
import { MODES, type ThemeMode } from '../../lib/theme'

const ICONS: Record<ThemeMode, string> = {
  light: 'M12 3v2 M12 19v2 M4.22 4.22l1.42 1.42 M18.36 18.36l1.42 1.42 M3 12h2 M19 12h2 M4.22 19.78l1.42-1.42 M18.36 5.64l1.42-1.42 M12 8a4 4 0 1 0 0 8 4 4 0 0 0 0-8z',
  dark: 'M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79z',
  system: 'M4 5h16a1 1 0 0 1 1 1v10a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V6a1 1 0 0 1 1-1z M8 21h8 M12 17v4',
}

/** Light / Dark / System picker. `compact` shows icons only, for the sidebar. */
export function ThemeModeSwitch({ compact = false }: { compact?: boolean }) {
  const { mode, setMode } = useTheme()
  return (
    <div role="radiogroup" aria-label="Colour mode"
         className={`inline-flex rounded-lg border border-gray-200 bg-gray-50 p-0.5 ${compact ? 'w-full' : ''}`}>
      {MODES.map(m => {
        const selected = mode === m.mode
        return (
          <button key={m.mode} type="button" role="radio" aria-checked={selected}
                  aria-label={compact ? `${m.label} mode` : undefined}
                  title={compact ? `${m.label} mode` : undefined}
                  onClick={() => setMode(m.mode)}
                  className={`flex flex-1 items-center justify-center gap-1.5 rounded-md px-2.5 py-1.5 text-xs font-medium
                    transition-colors focus:outline-none focus-visible:ring-2 focus-visible:ring-accent-500 ${
                    selected ? 'bg-surface text-accent-700 shadow-sm' : 'text-gray-500 hover:text-gray-800'}`}>
            <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2"
                 strokeLinecap="round" strokeLinejoin="round" aria-hidden>
              <path d={ICONS[m.mode]} />
            </svg>
            {!compact && m.label}
          </button>
        )
      })}
    </div>
  )
}
