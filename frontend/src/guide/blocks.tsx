import type { ReactNode } from 'react'
import { Link } from 'react-router-dom'

/** A titled part of a chapter. Its `id` becomes an anchor and an "On this page" entry. */
export function Section({ id, title, children }: { id: string; title: string; children: ReactNode }) {
  return (
    <section aria-labelledby={id} className="mt-12 first:mt-0">
      <h2 id={id} data-guide-section
          className="group scroll-mt-24 text-xl font-semibold tracking-tight text-gray-950 sm:text-2xl">
        {title}
        <a href={`#${id}`} aria-label={`Link to ${title}`}
           className="ml-2 text-accent-400 opacity-0 transition-opacity group-hover:opacity-100 focus:opacity-100">#</a>
      </h2>
      <div className="mt-4 space-y-4">{children}</div>
    </section>
  )
}

export function H3({ children }: { children: ReactNode }) {
  return <h3 className="pt-2 text-base font-semibold text-gray-900">{children}</h3>
}

export function P({ children }: { children: ReactNode }) {
  return <p className="leading-7 text-gray-700">{children}</p>
}

export function B({ children }: { children: ReactNode }) {
  return <strong className="font-semibold text-gray-900">{children}</strong>
}

/** Inline reference to a button or menu path in the app, e.g. Settings → Trading. */
export function Ui({ children }: { children: ReactNode }) {
  return (
    <span className="whitespace-nowrap rounded border border-gray-200 bg-gray-50 px-1.5 py-0.5 text-[0.9em] font-medium text-gray-900">
      {children}
    </span>
  )
}

export function Bullets({ items }: { items: ReactNode[] }) {
  return (
    <ul className="space-y-2 text-gray-700">
      {items.map((item, i) => (
        <li key={i} className="flex gap-3 leading-7">
          <span aria-hidden className="mt-[0.7rem] h-1.5 w-1.5 shrink-0 rounded-full bg-accent-500" />
          <span>{item}</span>
        </li>
      ))}
    </ul>
  )
}

/** Numbered how-to steps joined by a vertical rail. */
export function Steps({ items }: { items: ReactNode[] }) {
  return (
    <ol className="relative space-y-5">
      {items.map((item, i) => (
        <li key={i} className="relative flex gap-4">
          {i < items.length - 1 && (
            <span aria-hidden className="absolute left-[0.9rem] top-8 h-[calc(100%-0.75rem)] w-px bg-gray-200" />
          )}
          <span aria-hidden
                className="relative flex h-7 w-7 shrink-0 items-center justify-center rounded-full bg-accent-fill text-xs font-semibold text-white">
            {i + 1}
          </span>
          <div className="pt-0.5 leading-7 text-gray-700">{item}</div>
        </li>
      ))}
    </ol>
  )
}

type Tone = 'info' | 'warn' | 'danger'

const TONES: Record<Tone, { box: string; label: string }> = {
  info:   { box: 'border-accent-500 bg-accent-50',  label: 'text-accent-700' },
  warn:   { box: 'border-amber-500 bg-amber-50',    label: 'text-amber-700' },
  danger: { box: 'border-red-500 bg-red-50',        label: 'text-red-700' },
}

export function Callout({ title, tone = 'info', children }: { title: string; tone?: Tone; children: ReactNode }) {
  const t = TONES[tone]
  return (
    <aside className={`rounded-r-lg border-l-4 px-5 py-4 ${t.box}`}>
      <p className={`text-xs font-semibold uppercase tracking-wider ${t.label}`}>{title}</p>
      <div className="mt-1.5 leading-7 text-gray-800">{children}</div>
    </aside>
  )
}

/** Responsive table: scrolls sideways on narrow screens instead of squashing columns. */
export function DataTable({ head, rows }: { head: string[]; rows: ReactNode[][] }) {
  return (
    <div className="overflow-x-auto rounded-lg border border-gray-200 bg-surface">
      <table className="w-full min-w-[34rem] text-left text-sm">
        <thead className="bg-gray-50 text-xs uppercase tracking-wide text-gray-500">
          <tr>{head.map(h => <th key={h} scope="col" className="px-4 py-3 font-semibold">{h}</th>)}</tr>
        </thead>
        <tbody className="divide-y divide-gray-100">
          {rows.map((row, r) => (
            <tr key={r} className="align-top">
              {row.map((c, i) => (
                <td key={i} className={`px-4 py-3 leading-6 ${i === 0 ? 'font-medium text-gray-900' : 'text-gray-700'}`}>{c}</td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}

/** Screenshot in a browser-style frame. Click opens the full-size image. */
export function Shot({ name, alt, caption, width, height }:
  { name: string; alt: string; caption: string; width: number; height: number }) {
  const src = `/guide-assets/img/${name}.webp`
  return (
    <figure className="my-2">
      <a href={src} target="_blank" rel="noreferrer" aria-label={`${alt} (open full size)`}
         className="block overflow-hidden rounded-xl border border-gray-200 bg-gray-900 shadow-lg shadow-gray-900/10 transition-transform hover:-translate-y-0.5 focus:outline-none focus-visible:ring-2 focus-visible:ring-accent-500">
        <div aria-hidden className="flex gap-1.5 border-b border-white/10 px-3 py-2">
          <span className="h-2.5 w-2.5 rounded-full bg-white/20" />
          <span className="h-2.5 w-2.5 rounded-full bg-white/20" />
          <span className="h-2.5 w-2.5 rounded-full bg-white/20" />
        </div>
        <img src={src} alt={alt} width={width} height={height} loading="lazy" decoding="async"
             className="block h-auto w-full" />
      </a>
      <figcaption className="mt-2 text-center text-sm text-gray-500">{caption}</figcaption>
    </figure>
  )
}

export function GuideLink({ to, children }: { to: string; children: ReactNode }) {
  return <Link to={`/guide/${to}`} className="font-medium text-accent-700 underline decoration-accent-300 underline-offset-2 hover:decoration-accent-600">{children}</Link>
}
