import { useCallback, useEffect, useRef, useState } from 'react'
import type { RefObject } from 'react'
import { Link, useLocation, useParams } from 'react-router-dom'
import { useAuth } from '../contexts/AuthContext'
import { ThemeModeSwitch } from '../components/theme/ThemeModeSwitch'
import { CHAPTERS, PARTS, PDF_URL, findChapter } from '../guide/chapters'
import type { Chapter } from '../guide/chapters'
import { ChapterNav, ContentsDrawer, OnThisPage } from '../guide/GuideNav'

const pad = (n: number) => String(n).padStart(2, '0')

/** Public, responsive user guide: /guide (overview) and /guide/:slug (one chapter per page). */
export function GuidePage() {
  const { slug } = useParams()
  const { pathname, hash } = useLocation()
  const [drawerOpen, setDrawerOpen] = useState(false)
  const closeDrawer = useCallback(() => setDrawerOpen(false), [])
  const articleRef = useRef<HTMLElement>(null)
  const chapter = findChapter(slug)

  useEffect(() => {
    if (!hash) window.scrollTo?.({ top: 0 })
  }, [pathname, hash])

  useEffect(() => {
    document.title = chapter ? `${chapter.title} · Breakout User Guide` : 'Breakout User Guide'
  }, [chapter])

  return (
    <div className="min-h-screen bg-gray-50">
      <a href="#guide-main" className="sr-only focus:not-sr-only focus:fixed focus:left-4 focus:top-4 focus:z-[60] focus:rounded-md focus:bg-surface focus:px-3 focus:py-2 focus:shadow">
        Skip to content
      </a>
      <TopBar onOpenContents={() => setDrawerOpen(true)} />
      <ContentsDrawer open={drawerOpen} onClose={closeDrawer} />

      <div className="mx-auto max-w-7xl px-4 sm:px-6 lg:grid lg:grid-cols-[15rem_minmax(0,1fr)] lg:gap-10 lg:px-8 xl:grid-cols-[15rem_minmax(0,1fr)_12rem]">
        <aside className="hidden lg:block">
          <div className="sticky top-16 max-h-[calc(100vh-4rem)] overflow-y-auto py-10 pr-2"><ChapterNav /></div>
        </aside>

        <main id="guide-main" className="min-w-0 py-8 sm:py-12">
          {slug === undefined ? <Overview />
            : chapter ? <ChapterView chapter={chapter} articleRef={articleRef} />
            : <NotFound />}
        </main>

        <aside className="hidden xl:block">
          {chapter && <div className="sticky top-16 py-10"><OnThisPage articleRef={articleRef} /></div>}
        </aside>
      </div>
    </div>
  )
}

function TopBar({ onOpenContents }: { onOpenContents: () => void }) {
  const { user } = useAuth()
  return (
    <header className="sticky top-0 z-40 border-b border-gray-200 bg-surface/85 backdrop-blur supports-[backdrop-filter]:bg-surface/70">
      <div className="mx-auto flex h-16 max-w-7xl items-center gap-3 px-4 sm:px-6 lg:px-8">
        <button type="button" onClick={onOpenContents}
                className="-ml-1 inline-flex items-center gap-2 rounded-md px-2 py-1.5 text-sm font-medium text-gray-700 hover:bg-gray-100 lg:hidden">
          <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" aria-hidden><path d="M4 7h16M4 12h16M4 17h10" /></svg>
          Contents
        </button>
        <Link to="/guide" className="flex items-baseline gap-2">
          <span className="text-lg font-semibold tracking-tight text-gray-950">Breakout<span className="text-accent-500">.</span></span>
          <span className="hidden text-sm text-gray-500 sm:inline">User Guide</span>
        </Link>
        <div className="ml-auto flex items-center gap-2 sm:gap-3">
          <a href={PDF_URL} download
             className="hidden items-center gap-1.5 rounded-md px-2.5 py-1.5 text-sm font-medium text-gray-600 hover:bg-gray-100 hover:text-gray-900 md:inline-flex">
            <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" aria-hidden><path d="M12 4v11m0 0l-4-4m4 4l4-4M5 20h14" /></svg>
            PDF
          </a>
          <div className="hidden w-28 sm:block"><ThemeModeSwitch compact /></div>
          {user
            ? <Link to="/" className="rounded-md bg-accent-fill px-3 py-1.5 text-sm font-medium text-white hover:bg-accent-fill-hover">Open the app</Link>
            : <Link to="/login" className="rounded-md bg-accent-fill px-3 py-1.5 text-sm font-medium text-white hover:bg-accent-fill-hover">Sign in</Link>}
        </div>
      </div>
    </header>
  )
}

const START_PATHS = [
  { slug: 'ways-to-use', kicker: 'New here?', title: 'See what Breakout can do for you',
    text: 'Use it as a watch list, a trading journal or a fully automated trader — with or without Zerodha.' },
  { slug: 'daily-login', kicker: 'Trading with Zerodha?', title: 'Learn the morning routine',
    text: 'Zerodha needs you to log in every trading day before 9:15 AM. Here is why, and what happens if you forget.' },
  { slug: 'privacy-security', kicker: 'Care about your data?', title: 'Privacy, residency & security',
    text: 'What is stored, where it lives, how it is protected, and what you should do to stay safe.' },
]

function Overview() {
  const { user } = useAuth()
  const totalMinutes = CHAPTERS.reduce((sum, c) => sum + c.minutes, 0)
  return (
    <div>
      <header className="relative overflow-hidden rounded-2xl border border-gray-200 bg-surface px-6 py-10 sm:px-10 sm:py-14">
        <div aria-hidden className="pointer-events-none absolute -right-24 -top-24 h-72 w-72 rounded-full bg-accent-100 blur-3xl" />
        <div aria-hidden className="pointer-events-none absolute inset-0 bg-[linear-gradient(to_right,rgb(var(--gray-200)/0.5)_1px,transparent_1px),linear-gradient(to_bottom,rgb(var(--gray-200)/0.5)_1px,transparent_1px)] bg-[size:32px_32px] [mask-image:linear-gradient(to_bottom_left,black,transparent_60%)]" />
        <p className="relative text-xs font-semibold uppercase tracking-[0.18em] text-accent-600">Documentation</p>
        <h1 className="relative mt-3 max-w-2xl text-4xl font-semibold tracking-tight text-gray-950 sm:text-5xl">
          Breakout User Guide
        </h1>
        <p className="relative mt-4 max-w-2xl text-lg leading-8 text-gray-600">
          Everything you need to track breakout ideas, trade them through Zerodha — or not — and keep your
          account and data safe.
        </p>
        <div className="relative mt-7 flex flex-wrap items-center gap-3">
          <Link to={`/guide/${CHAPTERS[0].slug}`}
                className="rounded-lg bg-accent-fill px-4 py-2.5 text-sm font-semibold text-white shadow-sm hover:bg-accent-fill-hover">
            Start reading →
          </Link>
          <a href={PDF_URL} download
             className="rounded-lg border border-gray-300 bg-surface px-4 py-2.5 text-sm font-semibold text-gray-800 hover:border-gray-400">
            Download PDF
          </a>
          <span className="text-sm text-gray-500">{CHAPTERS.length} chapters · about {totalMinutes} minutes</span>
        </div>
      </header>

      <section aria-label="Where to start" className="mt-10 grid gap-4 md:grid-cols-3">
        {START_PATHS.map((p, i) => (
          <Link key={p.slug} to={`/guide/${p.slug}`}
                className={`group relative flex flex-col rounded-xl border p-6 transition-all hover:-translate-y-0.5 hover:shadow-lg focus:outline-none focus-visible:ring-2 focus-visible:ring-accent-500 ${
                  i === 1 ? 'border-amber-300 bg-amber-50 hover:shadow-amber-500/10' : 'border-gray-200 bg-surface hover:shadow-gray-900/5'}`}>
            <span className={`text-xs font-semibold uppercase tracking-wider ${i === 1 ? 'text-amber-700' : 'text-accent-600'}`}>{p.kicker}</span>
            <span className="mt-2 text-lg font-semibold leading-snug text-gray-950">{p.title}</span>
            <span className="mt-2 flex-1 text-sm leading-6 text-gray-600">{p.text}</span>
            <span aria-hidden className="mt-4 text-sm font-medium text-gray-900 transition-transform group-hover:translate-x-1">Read →</span>
          </Link>
        ))}
      </section>

      <div className="mt-14 space-y-12">
        {PARTS.map((part, pi) => (
          <section key={part} aria-labelledby={`part-${pi}`} className="grid gap-6 md:grid-cols-[11rem_minmax(0,1fr)]">
            <div>
              <p className="font-mono text-xs text-gray-400">Part {pi + 1}</p>
              <h2 id={`part-${pi}`} className="mt-1 text-xl font-semibold tracking-tight text-gray-950">{part}</h2>
            </div>
            <ol className="divide-y divide-gray-200 overflow-hidden rounded-xl border border-gray-200 bg-surface">
              {CHAPTERS.filter(c => c.part === part).map(c => (
                <li key={c.slug}>
                  <Link to={`/guide/${c.slug}`}
                        className="group flex items-start gap-4 px-5 py-4 transition-colors hover:bg-gray-50 focus:outline-none focus-visible:bg-accent-50">
                    <span className="mt-0.5 font-mono text-sm text-accent-500">{pad(CHAPTERS.indexOf(c) + 1)}</span>
                    <span className="min-w-0 flex-1">
                      <span className="block font-semibold text-gray-950 group-hover:text-accent-700">{c.title}</span>
                      <span className="mt-0.5 block text-sm leading-6 text-gray-600">{c.summary}</span>
                    </span>
                    <span className="hidden shrink-0 pt-0.5 text-xs text-gray-400 sm:block">{c.minutes} min</span>
                  </Link>
                </li>
              ))}
            </ol>
          </section>
        ))}
      </div>

      <p className="mt-14 border-t border-gray-200 pt-6 text-sm text-gray-500">
        Not investment advice. Trading in equities involves risk of loss.{' '}
        {user ? <Link to="/" className="font-medium text-accent-700 hover:underline">Back to the app</Link>
              : <Link to="/login" className="font-medium text-accent-700 hover:underline">Sign in to Breakout</Link>}
      </p>
    </div>
  )
}

function ChapterView({ chapter, articleRef }: { chapter: Chapter; articleRef: RefObject<HTMLElement | null> }) {
  const index = CHAPTERS.indexOf(chapter)
  const prev = CHAPTERS[index - 1]
  const next = CHAPTERS[index + 1]
  const { Body } = chapter
  return (
    <article ref={articleRef} className="mx-auto max-w-3xl">
      <nav aria-label="Breadcrumb" className="flex items-center gap-2 text-sm text-gray-500">
        <Link to="/guide" className="hover:text-gray-900">Guide</Link>
        <span aria-hidden>/</span>
        <span>{chapter.part}</span>
      </nav>
      <header className="mt-4 border-b border-gray-200 pb-8">
        <p className="font-mono text-sm text-accent-600">Chapter {pad(index + 1)} of {CHAPTERS.length} · {chapter.minutes} min read</p>
        <h1 className="mt-2 text-3xl font-semibold tracking-tight text-gray-950 sm:text-4xl">{chapter.title}</h1>
        <p className="mt-3 text-lg leading-8 text-gray-600">{chapter.summary}</p>
        <div aria-hidden className="mt-6 flex gap-1">
          {CHAPTERS.map((c, i) => (
            <span key={c.slug} className={`h-1 flex-1 rounded-full ${i <= index ? 'bg-accent-500' : 'bg-gray-200'}`} />
          ))}
        </div>
      </header>

      <div className="pt-10 text-[1.02rem]"><Body /></div>

      <nav aria-label="Chapter navigation" className="mt-16 grid gap-4 border-t border-gray-200 pt-8 sm:grid-cols-2">
        {prev ? <PagerLink chapter={prev} dir="Previous" /> : <span className="hidden sm:block" />}
        {next ? <PagerLink chapter={next} dir="Next" />
              : <Link to="/guide" className="rounded-xl border border-gray-200 bg-surface p-5 text-right hover:border-accent-400 sm:col-start-2">
                  <span className="block text-xs font-medium uppercase tracking-wider text-gray-500">Finished</span>
                  <span className="mt-1 block font-semibold text-gray-950">Back to all chapters</span>
                </Link>}
      </nav>
    </article>
  )
}

function PagerLink({ chapter, dir }: { chapter: Chapter; dir: 'Previous' | 'Next' }) {
  const isNext = dir === 'Next'
  return (
    <Link to={`/guide/${chapter.slug}`}
          className={`group rounded-xl border border-gray-200 bg-surface p-5 transition-colors hover:border-accent-400 focus:outline-none focus-visible:ring-2 focus-visible:ring-accent-500 ${isNext ? 'text-right sm:col-start-2' : ''}`}>
      <span className="block text-xs font-medium uppercase tracking-wider text-gray-500">
        {isNext ? 'Next →' : '← Previous'}
      </span>
      <span className="mt-1 block font-semibold text-gray-950 group-hover:text-accent-700">{chapter.title}</span>
    </Link>
  )
}

function NotFound() {
  return (
    <div className="mx-auto max-w-xl py-16 text-center">
      <p className="font-mono text-sm text-accent-600">404</p>
      <h1 className="mt-2 text-2xl font-semibold text-gray-950">We couldn't find that page</h1>
      <p className="mt-3 text-gray-600">The chapter may have moved. Pick one from the list.</p>
      <Link to="/guide" className="mt-6 inline-block rounded-lg bg-accent-fill px-4 py-2.5 text-sm font-semibold text-white hover:bg-accent-fill-hover">
        All chapters
      </Link>
    </div>
  )
}
