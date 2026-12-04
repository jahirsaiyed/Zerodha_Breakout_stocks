export interface SummaryItem {
  label: string
  value: string
  /** Small line under the value, e.g. "12 closed trades". */
  hint?: string
  /** Text colour class for the value, e.g. a P&L colour. */
  tone?: string
}

const COLS: Record<number, string> = {
  1: 'sm:grid-cols-1', 2: 'sm:grid-cols-2', 3: 'sm:grid-cols-3', 4: 'sm:grid-cols-4', 5: 'sm:grid-cols-3 lg:grid-cols-5',
}

/** A row of headline numbers between two rules, used at the top of the trade tables. */
export function SummaryStrip({ items, label = 'Summary' }: { items: SummaryItem[]; label?: string }) {
  return (
    <section aria-label={label}
             className={`mt-5 grid grid-cols-2 divide-gray-200 border-y border-gray-200 sm:divide-x ${COLS[items.length] ?? 'sm:grid-cols-4'}`}>
      {items.map(({ label: k, value, hint, tone }) => (
        <div key={k} className="px-4 py-3 first:pl-0">
          <p className="text-xs font-medium uppercase tracking-wide text-gray-400">{k}</p>
          <p className={`mt-1 font-mono text-lg font-semibold ${tone ?? 'text-gray-900'}`}>{value}</p>
          {hint && <p className="mt-0.5 text-xs text-gray-400">{hint}</p>}
        </div>
      ))}
    </section>
  )
}
