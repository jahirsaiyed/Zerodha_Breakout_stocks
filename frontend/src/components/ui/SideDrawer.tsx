import { useEffect } from 'react'
import type { ReactNode } from 'react'

interface SideDrawerProps {
  title: string
  subtitle?: string
  onClose: () => void
  children: ReactNode
}

/** Right-hand detail panel. Closes on Escape, the ✕ button, or a click on the backdrop. */
export function SideDrawer({ title, subtitle, onClose, children }: SideDrawerProps) {
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape') onClose() }
    document.addEventListener('keydown', onKey)
    return () => document.removeEventListener('keydown', onKey)
  }, [onClose])

  return (
    <div className="fixed inset-0 z-50 flex justify-end bg-black/30" onClick={e => { if (e.target === e.currentTarget) onClose() }}>
      <aside role="dialog" aria-label={`${title} details`}
             className="flex h-full w-full max-w-md flex-col overflow-y-auto border-l border-gray-200 bg-surface p-6 shadow-xl">
        <div className="flex items-start justify-between">
          <div>
            <h2 className="text-2xl font-semibold tracking-tight text-gray-950">{title}</h2>
            {subtitle && <p className="mt-1 font-mono text-xs text-gray-400">{subtitle}</p>}
          </div>
          <button onClick={onClose} aria-label="Close details"
                  className="rounded-lg p-1.5 text-gray-400 hover:bg-gray-100 hover:text-gray-600">✕</button>
        </div>
        {children}
      </aside>
    </div>
  )
}

/** Three-up Entry / Stop / Target panel used at the top of both drawers. */
export function LevelsPanel({ levels }: { levels: { label: string; value: string; tone: string }[] }) {
  return (
    <dl className="mt-5 grid grid-cols-3 gap-px overflow-hidden rounded-xl border border-gray-100 bg-gray-100">
      {levels.map(({ label, value, tone }) => (
        <div key={label} className="bg-surface px-3 py-3">
          <dt className="text-xs text-gray-400">{label}</dt>
          <dd className={`mt-0.5 font-mono text-sm font-semibold ${tone}`}>{value}</dd>
        </div>
      ))}
    </dl>
  )
}
