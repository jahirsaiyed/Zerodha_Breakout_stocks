import { useEffect, useRef, useState } from 'react'
import type { RefObject } from 'react'
import { NavLink, useLocation } from 'react-router-dom'
import { CHAPTERS, PARTS } from './chapters'

/** Chapter list grouped by part. Used in the desktop sidebar and the mobile drawer. */
export function ChapterNav({ onNavigate }: { onNavigate?: () => void }) {
  return (
    <nav aria-label="Guide chapters" className="space-y-7">
      <NavLink to="/guide" end onClick={onNavigate}
               className={({ isActive }) => `block rounded-md px-3 py-1.5 text-sm font-medium ${isActive ? 'bg-accent-50 text-accent-700' : 'text-gray-700 hover:bg-gray-100'}`}>
        Overview
      </NavLink>
      {PARTS.map(part => (
        <div key={part}>
          <p className="px-3 text-[0.7rem] font-semibold uppercase tracking-[0.14em] text-gray-400">{part}</p>
          <ul className="mt-2 space-y-0.5">
            {CHAPTERS.filter(c => c.part === part).map(c => {
              const num = CHAPTERS.indexOf(c) + 1
              return (
                <li key={c.slug}>
                  <NavLink to={`/guide/${c.slug}`} onClick={onNavigate}
                           className={({ isActive }) => `group flex items-baseline gap-3 rounded-md px-3 py-1.5 text-sm transition-colors ${
                             isActive ? 'bg-accent-50 font-medium text-accent-700' : 'text-gray-600 hover:bg-gray-100 hover:text-gray-900'}`}>
                    <span className="w-5 shrink-0 font-mono text-xs text-gray-400 group-[.active]:text-accent-500">{String(num).padStart(2, '0')}</span>
                    {c.title}
                  </NavLink>
                </li>
              )
            })}
          </ul>
        </div>
      ))}
    </nav>
  )
}

/** Slide-in contents panel for small screens. Closes on Escape, backdrop click or navigation. */
export function ContentsDrawer({ open, onClose }: { open: boolean; onClose: () => void }) {
  const panelRef = useRef<HTMLDivElement>(null)

  useEffect(() => {
    if (!open) return
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape') onClose() }
    document.addEventListener('keydown', onKey)
    panelRef.current?.focus()
    const prevOverflow = document.body.style.overflow
    document.body.style.overflow = 'hidden'
    return () => {
      document.removeEventListener('keydown', onKey)
      document.body.style.overflow = prevOverflow
    }
  }, [open, onClose])

  if (!open) return null
  return (
    <div className="fixed inset-0 z-50 lg:hidden">
      <div aria-hidden className="absolute inset-0 bg-gray-950/40 backdrop-blur-sm" onClick={onClose} />
      <div ref={panelRef} role="dialog" aria-modal="true" aria-label="Contents" tabIndex={-1}
           className="absolute inset-y-0 left-0 flex w-[85%] max-w-xs flex-col bg-surface shadow-2xl outline-none">
        <div className="flex items-center justify-between border-b border-gray-200 px-5 py-4">
          <p className="text-sm font-semibold text-gray-900">Contents</p>
          <button type="button" onClick={onClose} aria-label="Close contents"
                  className="rounded-md p-1.5 text-gray-500 hover:bg-gray-100 hover:text-gray-900">
            <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" aria-hidden><path d="M6 6l12 12M18 6L6 18" /></svg>
          </button>
        </div>
        <div className="flex-1 overflow-y-auto px-2 py-5"><ChapterNav onNavigate={onClose} /></div>
      </div>
    </div>
  )
}

interface Heading { id: string; title: string }

/** "On this page" list built from the chapter's section headings, highlighting the one in view. */
export function OnThisPage({ articleRef }: { articleRef: RefObject<HTMLElement | null> }) {
  const { pathname } = useLocation()
  const [headings, setHeadings] = useState<Heading[]>([])
  const [active, setActive] = useState<string | null>(null)

  useEffect(() => {
    const els = Array.from(articleRef.current?.querySelectorAll<HTMLElement>('[data-guide-section]') ?? [])
    setHeadings(els.map(el => ({ id: el.id, title: el.firstChild?.textContent ?? el.id })))
    setActive(els[0]?.id ?? null)
    if (typeof IntersectionObserver === 'undefined' || els.length === 0) return
    const observer = new IntersectionObserver(entries => {
      const visible = entries.filter(e => e.isIntersecting).sort((a, b) => a.boundingClientRect.top - b.boundingClientRect.top)
      if (visible[0]) setActive(visible[0].target.id)
    }, { rootMargin: '-80px 0px -65% 0px' })
    els.forEach(el => observer.observe(el))
    return () => observer.disconnect()
  }, [pathname, articleRef])

  if (headings.length < 2) return null
  return (
    <nav aria-label="On this page">
      <p className="text-[0.7rem] font-semibold uppercase tracking-[0.14em] text-gray-400">On this page</p>
      <ul className="mt-3 space-y-1 border-l border-gray-200">
        {headings.map(h => (
          <li key={h.id}>
            <a href={`#${h.id}`}
               className={`-ml-px block border-l-2 py-1 pl-3 text-sm leading-5 transition-colors ${
                 active === h.id ? 'border-accent-500 font-medium text-accent-700' : 'border-transparent text-gray-500 hover:text-gray-900'}`}>
              {h.title}
            </a>
          </li>
        ))}
      </ul>
    </nav>
  )
}
