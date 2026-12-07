import { describe, it, expect, beforeEach } from 'vitest'
import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { Routes, Route } from 'react-router-dom'
import { GuidePage } from '../pages/GuidePage'
import { LoginPage } from '../pages/LoginPage'
import { CHAPTERS } from '../guide/chapters'
import { renderWithAuth } from './helpers'

vi.mock('../lib/api', () => ({
  default: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() },
}))

interface TestUser { id: number; name: string; email: string; role: string; active: boolean }

function renderAt(path: string, user: TestUser | null = null) {
  return renderWithAuth(
    <Routes>
      <Route path="/login" element={<LoginPage />} />
      <Route path="/guide" element={<GuidePage />} />
      <Route path="/guide/:slug" element={<GuidePage />} />
    </Routes>,
    { initialPath: path, user },
  )
}

beforeEach(() => {
  window.scrollTo = vi.fn() as unknown as typeof window.scrollTo
})

describe('User guide', () => {
  it('is linked from the login page', async () => {
    renderAt('/login')

    await userEvent.click(screen.getByRole('link', { name: /user guide/i }))

    expect(await screen.findByRole('heading', { level: 1, name: /user guide/i })).toBeInTheDocument()
  })

  it('lists every chapter on the landing page without signing in', () => {
    renderAt('/guide')

    const main = screen.getByRole('main')
    for (const ch of CHAPTERS) {
      expect(within(main).getByRole('link', { name: new RegExp(ch.title) })).toBeInTheDocument()
    }
  })

  it('opens a chapter and moves to the next one', async () => {
    renderAt(`/guide/${CHAPTERS[0].slug}`)

    expect(screen.getByRole('heading', { level: 1, name: CHAPTERS[0].title })).toBeInTheDocument()

    await userEvent.click(screen.getByRole('link', { name: new RegExp(`Next.*${CHAPTERS[1].title}`) }))

    expect(screen.getByRole('heading', { level: 1, name: CHAPTERS[1].title })).toBeInTheDocument()
  })

  it('covers the daily login, privacy and the ways to use the app', () => {
    const slugs = CHAPTERS.map(c => c.slug)
    expect(slugs).toEqual(expect.arrayContaining(['ways-to-use', 'daily-login', 'instagram', 'privacy-security']))
  })

  it('shows a not-found message with a way back for an unknown chapter', () => {
    renderAt('/guide/does-not-exist')

    expect(screen.getByText(/couldn't find that page/i)).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /all chapters/i })).toBeInTheDocument()
  })

  it('opens the contents drawer on small screens', async () => {
    renderAt(`/guide/${CHAPTERS[2].slug}`)

    await userEvent.click(screen.getByRole('button', { name: /contents/i }))

    const dialog = screen.getByRole('dialog', { name: /contents/i })
    expect(within(dialog).getAllByRole('link').length).toBeGreaterThanOrEqual(CHAPTERS.length)
  })

  it('offers sign in when signed out and the app when signed in', () => {
    const { unmount } = renderAt('/guide')
    expect(screen.getAllByRole('link', { name: /sign in/i }).length).toBeGreaterThan(0)
    unmount()

    renderAt('/guide', { id: 1, name: 'T', email: 't@example.com', role: 'USER', active: true })
    expect(screen.getAllByRole('link', { name: /open the app/i }).length).toBeGreaterThan(0)
  })

  it('offers the PDF download', () => {
    renderAt('/guide')

    expect(screen.getAllByRole('link', { name: /pdf/i })[0]).toHaveAttribute('href', '/guide-assets/Breakout_User_Guide.pdf')
  })
})
