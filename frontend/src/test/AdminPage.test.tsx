import { describe, it, expect, beforeEach } from 'vitest'
import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { Route, Routes } from 'react-router-dom'
import { AdminPage } from '../pages/AdminPage'
import { renderWithAuth, ADMIN_USER, REGULAR_USER } from './helpers'
import api from '../lib/api'
import type { AdminUser, HealthResponse } from '../lib/types'

vi.mock('../lib/api', () => ({ default: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn(), patch: vi.fn() } }))

const USERS: AdminUser[] = [
  { id: 1, name: 'Admin', email: 'admin@test.com', role: 'ADMIN', active: true, createdAt: '2026-01-01T00:00:00Z', lastLoginAt: '2026-12-08T03:30:00Z' },
  { id: 2, name: 'Alice', email: 'alice@test.com', role: 'USER', active: false, createdAt: '2026-02-01T00:00:00Z', lastLoginAt: null },
]

const HEALTH: HealthResponse = {
  instrumentCacheSize: 2500, instrumentCacheLoaded: true,
  lastSyncAt: '2026-12-04T03:30:00Z', lastSyncAdded: 3, lastSyncModified: 1,
  zerodhaStatuses: [
    { userId: 1, email: 'admin@test.com', connected: true },
    { userId: 2, email: 'alice@test.com', connected: false },
  ],
}

beforeEach(() => {
  vi.clearAllMocks()
  localStorage.clear()
  ;(api.get as ReturnType<typeof vi.fn>).mockImplementation((url: string) => {
    if (url === '/admin/users') return Promise.resolve({ data: { data: USERS } })
    if (url === '/admin/health') return Promise.resolve({ data: { data: HEALTH } })
    return Promise.reject(new Error(`Unexpected GET ${url}`))
  })
})

describe('AdminPage', () => {
  it('shows system health as a summary and each user’s Zerodha connection', async () => {
    renderWithAuth(<AdminPage />, { user: ADMIN_USER })
    await screen.findByText('Alice')

    const strip = await screen.findByRole('region', { name: 'System health' })
    expect(strip).toHaveTextContent('Zerodha connected1 / 2')
    expect(strip).toHaveTextContent('3 added · 1 modified')
    expect(strip).toHaveTextContent('Users21 disabled')

    const headers = Array.from(document.querySelectorAll('table thead th')).map(th => th.textContent)
    expect(headers).toEqual(['Name', 'Email', 'Role', 'Status', 'Zerodha', 'Last login', 'Joined', 'Actions'])
    expect(screen.getByText('Not connected')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Enable' })).toBeInTheDocument()
  })

  it('shows when each user last signed in, or Never', async () => {
    renderWithAuth(<AdminPage />, { user: ADMIN_USER })
    await screen.findByText('Alice')

    const adminRow = screen.getByText('admin@test.com').closest('tr')!
    const when = adminRow.querySelector('time')
    expect(when).toHaveAttribute('dateTime', '2026-12-08T03:30:00Z')
    expect(when?.textContent).toMatch(/\d/)

    const aliceRow = screen.getByText('alice@test.com').closest('tr')!
    expect(aliceRow).toHaveTextContent('Never')
  })

  it('redirects non-admins without calling the admin APIs', async () => {
    renderWithAuth(
      <Routes>
        <Route path="/" element={<p>Home</p>} />
        <Route path="*" element={<AdminPage />} />
      </Routes>,
      { user: REGULAR_USER, initialPath: '/admin' },
    )
    expect(await screen.findByText('Home')).toBeInTheDocument()
    expect(api.get).not.toHaveBeenCalled()
  })

  it('lets an admin set a new password for another user', async () => {
    ;(api.put as ReturnType<typeof vi.fn>).mockResolvedValue({ data: { success: true } })
    renderWithAuth(<AdminPage />, { user: ADMIN_USER })
    await screen.findByText('Alice')

    // Only other users get the button — admins change their own password in Settings.
    const buttons = screen.getAllByRole('button', { name: /reset password/i })
    expect(buttons).toHaveLength(1)
    await userEvent.click(buttons[0])

    const dialog = screen.getByRole('dialog', { name: /reset password for alice/i })
    await userEvent.type(within(dialog).getByLabelText(/new password/i), 'Temp-pass-123')
    await userEvent.click(within(dialog).getByRole('button', { name: /set password/i }))

    expect(api.put).toHaveBeenCalledWith('/admin/users/2/password', { newPassword: 'Temp-pass-123' })
    expect(await within(dialog).findByText(/password changed/i)).toBeInTheDocument()
  })

  it('generates a strong password and blocks one that is too short', async () => {
    renderWithAuth(<AdminPage />, { user: ADMIN_USER })
    await screen.findByText('Alice')
    await userEvent.click(screen.getByRole('button', { name: /reset password/i }))
    const dialog = screen.getByRole('dialog')
    const input = within(dialog).getByLabelText(/new password/i) as HTMLInputElement

    await userEvent.type(input, 'short')
    expect(within(dialog).getByRole('button', { name: /set password/i })).toBeDisabled()

    await userEvent.click(within(dialog).getByRole('button', { name: /generate/i }))
    expect(input.value.length).toBeGreaterThanOrEqual(16)
    expect(within(dialog).getByRole('button', { name: /set password/i })).toBeEnabled()
  })

  it('shows the server error when the reset fails', async () => {
    ;(api.put as ReturnType<typeof vi.fn>).mockRejectedValue({ response: { data: { error: 'User not found: 2' } } })
    renderWithAuth(<AdminPage />, { user: ADMIN_USER })
    await screen.findByText('Alice')
    await userEvent.click(screen.getByRole('button', { name: /reset password/i }))
    const dialog = screen.getByRole('dialog')

    await userEvent.type(within(dialog).getByLabelText(/new password/i), 'Temp-pass-123')
    await userEvent.click(within(dialog).getByRole('button', { name: /set password/i }))

    expect(await within(dialog).findByText('User not found: 2')).toBeInTheDocument()
  })
})
