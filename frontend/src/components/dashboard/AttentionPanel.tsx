import { Link } from 'react-router-dom'
import type { AttentionItem } from '../../lib/attention'

const TONE: Record<AttentionItem['tone'], { dot: string; row: string }> = {
  red: { dot: 'bg-red-fill', row: 'hover:bg-red-50/60' },
  amber: { dot: 'bg-amber-400', row: 'hover:bg-amber-50/60' },
}

/** "Needs attention" list on the Dashboard; renders nothing when all is well. */
export function AttentionPanel({ items }: { items: AttentionItem[] }) {
  if (items.length === 0) return null
  return (
    <section aria-label="Needs attention" className="mt-6 rounded-xl border border-amber-200 bg-surface">
      <h2 className="flex items-center gap-2 border-b border-amber-100 px-4 py-3 text-sm font-semibold text-gray-950">
        Needs attention
        <span className="rounded-full bg-amber-100 px-2 py-0.5 text-xs font-medium text-amber-800">{items.length}</span>
      </h2>
      <ul className="divide-y divide-gray-100">
        {items.map(item => (
          <li key={item.key}>
            <Link to={item.to}
                  className={`flex items-start gap-3 px-4 py-2.5 transition-colors focus:bg-accent-50/60 focus:outline-none ${TONE[item.tone].row}`}>
              <span aria-hidden className={`mt-1.5 h-2 w-2 shrink-0 rounded-full ${TONE[item.tone].dot}`} />
              <span className="min-w-0">
                <span className="block text-sm font-medium text-gray-900">{item.title}</span>
                <span className="block truncate text-xs text-gray-500">{item.detail}</span>
              </span>
              <span aria-hidden className="ml-auto text-xs text-accent-600">→</span>
            </Link>
          </li>
        ))}
      </ul>
    </section>
  )
}
