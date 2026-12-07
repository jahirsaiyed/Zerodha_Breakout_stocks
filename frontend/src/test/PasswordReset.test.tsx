import { describe, it, expect, beforeEach } from 'vitest'
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { Routes, Route } from 'react-router-dom'
import { ForgotPasswordPage } from '../pages/ForgotPasswordPage'
import { ResetPasswordPage } from '../pages/ResetPasswordPage'
import { LoginPage } from '../pages/LoginPage'
import { passwordProblem } from '../lib/password'
import { renderWithAuth } from './helpers'
import api from '../lib/api'

vi.mock('../lib/api', () => ({
  default: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() },
}))

const mockPost = () => api.post as ReturnType<typeof vi.fn>

function renderAt(path: string) {
  return renderWithAuth(
    <Routes>
      <Route path="/login" element={<LoginPage />} />
      <Route path="/forgot-password" element={<ForgotPasswordPage />} />
      <Route path="/reset-password" element={<ResetPasswordPage />} />
    </Routes>,
    { initialPath: path },
  )
}

beforeEach(() => {
  vi.clearAllMocks()
})

describe('passwordProblem', () => {
  it('requires 8 characters and a matching confirmation', () => {
    expect(passwordProblem('short', 'short')).toMatch(/at least 8/)
    expect(passwordProblem('longenough', 'different')).toMatch(/don't match/)
    expect(passwordProblem('longenough', 'longenough')).toBeNull()
  })
})

describe('Login page', () => {
  it('links to forgot password', async () => {
    renderAt('/login')

    await userEvent.click(screen.getByRole('link', { name: 'Forgot password?' }))

    expect(await screen.findByRole('button', { name: 'Send reset link' })).toBeInTheDocument()
  })
})

describe('ForgotPasswordPage', () => {
  it('sends the email and shows the server message', async () => {
    mockPost().mockResolvedValue({ data: { data: 'If that email belongs to an account, a reset link is on its way.' } })
    renderAt('/forgot-password')

    await userEvent.type(screen.getByLabelText('Email'), 'demo@example.com')
    await userEvent.click(screen.getByRole('button', { name: 'Send reset link' }))

    expect(mockPost()).toHaveBeenCalledWith('/auth/password/forgot', { email: 'demo@example.com' })
    expect(await screen.findByText(/a reset link is on its way/)).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Back to sign in' })).toHaveAttribute('href', '/login')
  })

  it('shows an error when the request fails', async () => {
    mockPost().mockRejectedValue({ response: { data: { error: 'Too many attempts — try again in a minute.' } } })
    renderAt('/forgot-password')

    await userEvent.type(screen.getByLabelText('Email'), 'demo@example.com')
    await userEvent.click(screen.getByRole('button', { name: 'Send reset link' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('Too many attempts')
  })
})

describe('ResetPasswordPage', () => {
  async function fill(password: string, confirm: string) {
    await userEvent.type(screen.getByLabelText('New password'), password)
    await userEvent.type(screen.getByLabelText('Confirm new password'), confirm)
    await userEvent.click(screen.getByRole('button', { name: 'Set new password' }))
  }

  it('explains when the link has no token', () => {
    renderAt('/reset-password')

    expect(screen.getByRole('alert')).toHaveTextContent('incomplete')
    expect(screen.queryByLabelText('New password')).not.toBeInTheDocument()
  })

  it('checks the passwords before calling the server', async () => {
    renderAt('/reset-password?token=abc')

    await fill('longenough1', 'longenough2')

    expect(screen.getByRole('alert')).toHaveTextContent("don't match")
    expect(mockPost()).not.toHaveBeenCalled()
  })

  it('sends the token and new password, then offers sign in', async () => {
    mockPost().mockResolvedValue({ data: { success: true } })
    renderAt('/reset-password?token=abc')

    await fill('longenough1', 'longenough1')

    expect(mockPost()).toHaveBeenCalledWith('/auth/password/reset', { token: 'abc', newPassword: 'longenough1' })
    expect(await screen.findByText(/password has been changed/)).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Go to sign in' })).toHaveAttribute('href', '/login')
  })

  it('shows the server error for an expired link and offers a new one', async () => {
    mockPost().mockRejectedValue({
      response: { data: { error: 'This reset link is invalid or has expired. Please request a new one.' } },
    })
    renderAt('/reset-password?token=old')

    await fill('longenough1', 'longenough1')

    await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('invalid or has expired'))
    expect(screen.getByRole('link', { name: 'Request a new link' })).toHaveAttribute('href', '/forgot-password')
  })
})
