export interface SummaryItem {
  label: string
  value: string
}

/** A row of headline numbers between two rules, used at the top of the trade tables. */
export function SummaryStrip({ items, label = 'Summary' }: { items: SummaryItem[]; label?: string }) {
  return (
    <section aria-label={label}
             className="mt-5 grid grid-cols-2 divide-gray-200 border-y border-gray-200 sm:grid-cols-4 sm:divide-x">
      {items.map(({ label: k, value }) => (
        <div key={k} className="px-4 py-3 first:pl-0">
          <p className="text-xs font-medium uppercase tracking-wide text-gray-400">{k}</p>
          <p className="mt-1 font-mono text-lg font-semibold text-gray-900">{value}</p>
        </div>
      ))}
    </section>
  )
}
