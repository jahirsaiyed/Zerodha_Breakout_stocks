import { useState } from 'react'
import type { FormEvent } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { useMutation } from '@tanstack/react-query'
import api from '../lib/api'
import { apiError } from '../components/ui/NoticeBanner'
import { AuthShell, authButtonCls, authInputCls } from '../components/auth/AuthShell'
import { MIN_PASSWORD_LENGTH, passwordProblem } from '../lib/password'

const linkCls = 'font-medium text-accent-600 hover:text-accent-700'

export function ResetPasswordPage() {
  const [searchParams] = useSearchParams()
  const token = searchParams.get('token') ?? ''
  const [password, setPassword] = useState('')
  const [confirm, setConfirm] = useState('')
  const [problem, setProblem] = useState<string | null>(null)

  const reset = useMutation({
    mutationFn: () => api.post('/auth/password/reset', { token, newPassword: password }),
  })

  if (!token) {
    return (
      <AuthShell subtitle="Reset your password"
        footer={<Link to="/forgot-password" className={linkCls}>Request a new link</Link>}>
        <p className="text-sm text-gray-700" role="alert">
          This reset link is incomplete. Open the full link from your message, or request a new one.
        </p>
      </AuthShell>
    )
  }

  if (reset.isSuccess) {
    return (
      <AuthShell subtitle="Password changed">
        <div className="space-y-4 text-sm text-gray-700" role="status">
          <p>Your password has been changed. Sign in with your new password.</p>
          <Link to="/login" className={`${authButtonCls} block text-center`}>Go to sign in</Link>
        </div>
      </AuthShell>
    )
  }

  const handleSubmit = (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault()
    const found = passwordProblem(password, confirm)
    setProblem(found)
    if (!found) reset.mutate()
  }

  const error = problem ?? (reset.isError ? apiError(reset.error, 'Could not reset the password.') : null)

  return (
    <AuthShell subtitle="Choose a new password"
      footer={<Link to="/login" className={linkCls}>Back to sign in</Link>}>
      <form onSubmit={handleSubmit} className="space-y-4">
        <div>
          <label htmlFor="new-password" className="mb-1 block text-sm font-medium text-gray-700">New password</label>
          <input id="new-password" type="password" required autoFocus autoComplete="new-password"
            minLength={MIN_PASSWORD_LENGTH} maxLength={128}
            value={password} onChange={e => setPassword(e.target.value)} className={authInputCls} />
          <p className="mt-1 text-xs text-gray-400">At least {MIN_PASSWORD_LENGTH} characters.</p>
        </div>
        <div>
          <label htmlFor="confirm-password" className="mb-1 block text-sm font-medium text-gray-700">
            Confirm new password
          </label>
          <input id="confirm-password" type="password" required autoComplete="new-password" maxLength={128}
            value={confirm} onChange={e => setConfirm(e.target.value)} className={authInputCls} />
        </div>
        {error && <p className="text-sm text-red-600" role="alert">{error}</p>}
        {reset.isError && (
          <p className="text-sm">
            <Link to="/forgot-password" className={linkCls}>Request a new link</Link>
          </p>
        )}
        <button type="submit" disabled={reset.isPending} className={authButtonCls}>
          {reset.isPending ? 'Saving…' : 'Set new password'}
        </button>
      </form>
    </AuthShell>
  )
}
