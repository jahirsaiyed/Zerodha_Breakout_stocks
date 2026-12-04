import { useTheme } from '../../contexts/theme'
import { THEMES } from '../../lib/theme'

/** Colour-theme cards, each previewing its accent on the light and dark backgrounds. */
export function ThemePicker() {
  const { theme, setTheme } = useTheme()
  return (
    <div role="radiogroup" aria-label="Colour theme" className="grid grid-cols-2 gap-3 sm:grid-cols-4">
      {THEMES.map(t => {
        const selected = theme === t.name
        return (
          <button key={t.name} type="button" role="radio" aria-checked={selected} onClick={() => setTheme(t.name)}
                  className={`rounded-xl border p-2.5 text-left transition-colors focus:outline-none
                    focus-visible:ring-2 focus-visible:ring-accent-500 ${
                    selected ? 'border-accent-500 ring-1 ring-accent-500' : 'border-gray-200 hover:border-gray-300'}`}>
            <span aria-hidden className="flex h-12 overflow-hidden rounded-lg border border-gray-200">
              <span className="flex flex-1 items-center justify-center" style={{ background: t.swatch.light }}>
                <span className="h-4 w-4 rounded-full" style={{ background: t.swatch.accent }} />
              </span>
              <span className="flex flex-1 items-center justify-center" style={{ background: t.swatch.dark }}>
                <span className="h-4 w-4 rounded-full" style={{ background: t.swatch.accent }} />
              </span>
            </span>
            <span className="mt-2 block text-sm font-medium text-gray-900">{t.label}</span>
            <span className="block text-xs text-gray-500">{t.description}</span>
          </button>
        )
      })}
    </div>
  )
}
