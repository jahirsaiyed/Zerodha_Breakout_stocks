import { describe, it, expect, beforeEach } from 'vitest'
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { Routes, Route } from 'react-router-dom'
import { QuickConnectPage, linkToken, secondsLeftInStep } from '../pages/QuickConnectPage'
import { renderWithAuth } from './helpers'
import api from '../lib/api'
import { isSignedOutPath } from '../lib/api'

vi.mock('../lib/api', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../lib/api')>()
  return {
    ...actual,
    default: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() },
  }
})

const mockPost = () => api.post as ReturnType<typeof vi.fn>

/** What axios rejects with for an HTTP error status. */
const httpError = (status: number) =>
  Object.assign(new Error(`HTTP ${status}`), { isAxiosError: true, response: { status } })

function renderAt(path: string) {
  return renderWithAuth(
    <Routes>
      <Route path="/zerodha/quick-connect" element={<QuickConnectPage />} />
    </Routes>,
    { initialPath: path },
  )
}

beforeEach(() => {
  vi.clearAllMocks()
})

describe('linkToken', () => {
  it('reads the token after # (reminder links) and falls back to ?t=', () => {
    expect(linkToken('#t=abc', new URLSearchParams())).toBe('abc')
    expect(linkToken('', new URLSearchParams('t=xyz'))).toBe('xyz')
    expect(linkToken('#t=abc', new URLSearchParams('t=xyz'))).toBe('abc')
    expect(linkToken('', new URLSearchParams())).toBe('')
  })
})

describe('secondsLeftInStep', () => {
  it('counts down within each 30-second TOTP window', () => {
    expect(secondsLeftInStep(0)).toBe(30)
    expect(secondsLeftInStep(29_000)).toBe(1)
    expect(secondsLeftInStep(30_000)).toBe(30)
    expect(secondsLeftInStep(45_500)).toBe(15)
  })
})

describe('Quick connect page', () => {
  it('is a signed-out page, so a 401 never bounces it to /login', () => {
    expect(isSignedOutPath('/zerodha/quick-connect')).toBe(true)
  })

  it('shows the TOTP code for the link and a form that posts the token to start', async () => {
    mockPost().mockResolvedValue({ data: { success: true, data: { code: '123456', account: 'Ja***' } } })

    renderAt('/zerodha/quick-connect#t=abc')

    expect(await screen.findByLabelText('TOTP code')).toHaveTextContent('123456')
    expect(screen.getByText('Ja***')).toBeInTheDocument()
    expect(mockPost()).toHaveBeenCalledWith('/zerodha/quick-connect/totp', { token: 'abc' })
    const button = screen.getByRole('button', { name: 'Open Kite login' })
    const form = button.closest('form')!
    expect(form).toHaveAttribute('method', 'POST')
    expect(form).toHaveAttribute('action', '/api/zerodha/quick-connect/start')
    expect(form).toHaveAttribute('rel', 'noreferrer')
    expect(form.querySelector('input[name="token"]')).toHaveValue('abc')
  })

  it('copies the code', async () => {
    const user = userEvent.setup()
    const writeText = vi.spyOn(navigator.clipboard, 'writeText').mockResolvedValue()
    mockPost().mockResolvedValue({ data: { success: true, data: { code: '654321' } } })

    renderAt('/zerodha/quick-connect?t=abc')
    await user.click(await screen.findByRole('button', { name: 'Copy' }))

    expect(writeText).toHaveBeenCalledWith('654321')
    expect(await screen.findByRole('button', { name: 'Copied' })).toBeInTheDocument()
  })

  it('without a stored TOTP secret, points to the authenticator app and still offers login', async () => {
    mockPost().mockResolvedValue({ data: { success: true, data: {} } })

    renderAt('/zerodha/quick-connect?t=abc')

    expect(await screen.findByText(/authenticator app/)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Open Kite login' })).toBeInTheDocument()
  })

  it('a rejected link shows the expired notice', async () => {
    mockPost().mockRejectedValue(httpError(400))

    renderAt('/zerodha/quick-connect#t=old')

    expect(await screen.findByRole('alert')).toHaveTextContent('This link has expired')
    expect(screen.queryByRole('button', { name: 'Open Kite login' })).not.toBeInTheDocument()
    expect(mockPost()).toHaveBeenCalledTimes(1) // a bad link isn't retried
  })

  it('a network error or busy server is not "expired"; login waits until the code loads', async () => {
    mockPost().mockRejectedValue(httpError(429))

    renderAt('/zerodha/quick-connect#t=abc')

    expect(await screen.findByText(/Couldn't load the code/, {}, { timeout: 6000 })).toBeInTheDocument()
    expect(screen.queryByText('This link has expired')).not.toBeInTheDocument()
    // the code call sets the cookie /start needs, so the button only appears once it succeeds
    expect(screen.queryByRole('button', { name: 'Open Kite login' })).not.toBeInTheDocument()
  }, 10_000)

  it('wrong Zerodha account: tells the user to Disconnect first', async () => {
    renderAt('/zerodha/quick-connect?zerodha=error&reason=account_mismatch')

    expect(await screen.findByRole('alert')).toHaveTextContent('press Disconnect')
  })

  it('?error=expired (bounced back from start) and a missing token show the notice without calling the API', async () => {
    renderAt('/zerodha/quick-connect?error=expired')
    expect(await screen.findByRole('alert')).toHaveTextContent('This link has expired')

    await waitFor(() => expect(mockPost()).not.toHaveBeenCalled())
  })

  it('after Kite login: connected confirmation, no API call', async () => {
    renderAt('/zerodha/quick-connect?zerodha=connected')

    expect(await screen.findByRole('status')).toHaveTextContent('Zerodha is connected for today')
    expect(mockPost()).not.toHaveBeenCalled()
  })

  it('after a failed Kite login: says so and points to Settings', async () => {
    renderAt('/zerodha/quick-connect?zerodha=error&reason=token_exchange_failed')

    expect(await screen.findByRole('alert')).toHaveTextContent("didn't complete")
    expect(screen.getByRole('link', { name: 'Open Settings' })).toBeInTheDocument()
  })
})
