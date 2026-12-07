import { useState } from 'react'
import type { FormEvent } from 'react'
import { Link, Navigate, useNavigate } from 'react-router-dom'
import { useQueryClient } from '@tanstack/react-query'
import { useAuth } from '../contexts/AuthContext'
import api from '../lib/api'
import { AuthShell, authButtonCls, authInputCls } from '../components/auth/AuthShell'

export function LoginPage() {
  const { user } = useAuth()
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const [error, setError] = useState('')
  const [loading, setLoading] = useState(false)

  if (user) return <Navigate to="/" replace />

  const handleSubmit = async (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault()
    setError('')
    setLoading(true)
    const form = new FormData(e.currentTarget)
    try {
      await api.post('/auth/login', {
        email: form.get('email') as string,
        password: form.get('password') as string,
      })
      await queryClient.invalidateQueries({ queryKey: ['me'] })
      navigate('/')
    } catch {
      setError('Invalid email or password')
    } finally {
      setLoading(false)
    }
  }

  return (
    <AuthShell subtitle="Sign in to your account" footer={
      <Link to="/guide" className="inline-flex items-center gap-1.5 font-medium text-accent-600 hover:text-accent-700">
        <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" aria-hidden>
          <path d="M4 5a2 2 0 0 1 2-2h13v16H6a2 2 0 0 0-2 2V5z M8 7h7" />
        </svg>
        New to Breakout? Read the user guide
      </Link>
    }>
      <form onSubmit={handleSubmit} className="space-y-4">
        <div>
          <label htmlFor="login-email" className="mb-1 block text-sm font-medium text-gray-700">Email</label>
          <input id="login-email" name="email" type="email" required autoFocus autoComplete="email"
            className={authInputCls} />
        </div>
        <div>
          <div className="mb-1 flex items-baseline justify-between">
            <label htmlFor="login-password" className="block text-sm font-medium text-gray-700">Password</label>
            <Link to="/forgot-password" className="text-xs font-medium text-accent-600 hover:text-accent-700">
              Forgot password?
            </Link>
          </div>
          <input id="login-password" name="password" type="password" required autoComplete="current-password"
            className={authInputCls} />
        </div>
        {error && <p className="text-sm text-red-600">{error}</p>}
        <button type="submit" disabled={loading} className={authButtonCls}>
          {loading ? 'Signing in…' : 'Sign In'}
        </button>
      </form>
    </AuthShell>
  )
}
