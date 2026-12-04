import type { ReactNode } from 'react'

interface Option<T extends string> { value: T; label: string }

const FIELD = 'rounded-lg border border-gray-200 bg-surface px-3 py-1.5 text-sm focus:border-accent-400 focus:outline-none focus:ring-2 focus:ring-accent-100'

/** Search box at the start of a filter bar. */
export function SearchInput({ value, onChange, placeholder = 'Search symbol…' }: {
  value: string
  onChange: (value: string) => void
  placeholder?: string
}) {
  return (
    <input type="search" value={value} onChange={e => onChange(e.target.value)} aria-label="Search"
           placeholder={placeholder} className={`w-64 ${FIELD}`} />
  )
}

/** A labelled drop-down in a filter bar. */
export function FilterSelect<T extends string>({ label, value, options, onChange }: {
  label: string
  value: T
  options: Option<T>[]
  onChange: (value: T) => void
}) {
  return (
    <select aria-label={label} value={value} onChange={e => onChange(e.target.value as T)} className={FIELD}>
      {options.map(o => <option key={o.value} value={o.value}>{o.label}</option>)}
    </select>
  )
}

/** The row of filters, with anything passed as `end` pushed to the right (e.g. Customize columns). */
export function FilterBar({ children, end }: { children: ReactNode; end?: ReactNode }) {
  return (
    <section aria-label="Filters" className="mt-4 flex flex-wrap items-center gap-2">
      {children}
      {end && <div className="ml-auto">{end}</div>}
    </section>
  )
}
