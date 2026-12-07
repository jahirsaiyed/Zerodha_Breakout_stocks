import { useState } from 'react'
import type { FormEvent } from 'react'
import { Link } from 'react-router-dom'
import { useMutation } from '@tanstack/react-query'
import api from '../lib/api'
import { apiError } from '../components/ui/NoticeBanner'
import { AuthShell, authButtonCls, authInputCls } from '../components/auth/AuthShell'

const BACK_TO_LOGIN = (
  <Link to="/login" className="font-medium text-accent-600 hover:text-accent-700">Back to sign in</Link>
)

export function ForgotPasswordPage() {
  const [email, setEmail] = useState('')
  const request = useMutation({
    mutationFn: (value: string) =>
      api.post('/auth/password/forgot', { email: value }).then(r => r.data.data as string),
  })

  const handleSubmit = (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault()
    request.mutate(email.trim())
  }

  if (request.isSuccess) {
    return (
      <AuthShell subtitle="Check your messages" footer={BACK_TO_LOGIN}>
        <div className="space-y-3 text-sm text-gray-700" role="status">
          <p>{request.data}</p>
          <p className="text-gray-500">
            The link works once and expires in 30 minutes. If nothing arrives in a few minutes, check
            your spam folder or ask your administrator to reset your password.
          </p>
        </div>
      </AuthShell>
    )
  }

  return (
    <AuthShell subtitle="Reset your password" footer={BACK_TO_LOGIN}>
      <form onSubmit={handleSubmit} className="space-y-4">
        <p className="text-sm text-gray-500">
          Enter the email you sign in with. We'll send a reset link to your Telegram bot, or by email if
          you haven't connected one.
        </p>
        <div>
          <label htmlFor="forgot-email" className="mb-1 block text-sm font-medium text-gray-700">Email</label>
          <input id="forgot-email" name="email" type="email" required autoFocus autoComplete="email"
            value={email} onChange={e => setEmail(e.target.value)} className={authInputCls} />
        </div>
        {request.isError && (
          <p className="text-sm text-red-600" role="alert">
            {apiError(request.error, 'Could not send the reset link. Please try again.')}
          </p>
        )}
        <button type="submit" disabled={request.isPending} className={authButtonCls}>
          {request.isPending ? 'Sending…' : 'Send reset link'}
        </button>
      </form>
    </AuthShell>
  )
}
