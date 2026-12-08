// Admin dialog: set a new password for another user, then hand it to them.
import { useEffect, useId, useState } from 'react'
import type { FormEvent } from 'react'
import { useMutation } from '@tanstack/react-query'
import api from '../../lib/api'
import type { AdminUser } from '../../lib/types'
import { MIN_PASSWORD_LENGTH as MIN_LENGTH, generatePassword } from '../../lib/password'
import { apiError } from '../ui/NoticeBanner'
import { BTN_PRIMARY, BTN_SECONDARY } from '../ui/styles'

const MAX_LENGTH = 128
const inputCls = 'w-full rounded-lg border border-gray-200 bg-surface px-3 py-2 font-mono text-sm focus:border-accent-400 focus:outline-none focus:ring-2 focus:ring-accent-100'

export function ResetPasswordModal({ target, onClose }: { target: AdminUser; onClose: () => void }) {
  const inputId = useId()
  const [password, setPassword] = useState('')
  const [visible, setVisible] = useState(false)
  const [copied, setCopied] = useState(false)

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape') onClose() }
    document.addEventListener('keydown', onKey)
    return () => document.removeEventListener('keydown', onKey)
  }, [onClose])

  const reset = useMutation({
    mutationFn: () => api.put(`/admin/users/${target.id}/password`, { newPassword: password }),
  })

  const valid = password.length >= MIN_LENGTH && password.length <= MAX_LENGTH
  const done = reset.isSuccess

  const handleSubmit = (e: FormEvent) => {
    e.preventDefault()
    if (valid && !reset.isPending) reset.mutate()
  }

  const handleGenerate = () => {
    setPassword(generatePassword())
    setVisible(true)
    setCopied(false)
  }

  const handleCopy = async () => {
    try {
      await navigator.clipboard.writeText(password)
      setCopied(true)
    } catch {
      setCopied(false)
    }
  }

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/40 p-4"
         onClick={e => { if (e.target === e.currentTarget) onClose() }}>
      <div role="dialog" aria-modal="true" aria-label={`Reset password for ${target.name}`}
           className="w-full max-w-md rounded-2xl border border-gray-200 bg-surface shadow-xl">
        <div className="flex items-start justify-between border-b border-gray-100 px-6 py-4">
          <div>
            <p className="text-xs font-medium uppercase tracking-wide text-gray-400">Reset password</p>
            <h2 className="text-lg font-semibold text-gray-900">{target.name}</h2>
            <p className="text-xs text-gray-500">{target.email}</p>
          </div>
          <button type="button" onClick={onClose} aria-label="Close"
                  className="rounded-lg p-1.5 text-gray-400 hover:bg-gray-100 hover:text-gray-600">✕</button>
        </div>

        <form onSubmit={handleSubmit} className="space-y-4 px-6 py-5">
          {done ? (
            <div className="rounded-lg border border-emerald-200 bg-emerald-50 px-4 py-3 text-sm text-emerald-800">
              <p className="font-semibold">Password changed.</p>
              <p className="mt-1">
                Give the new password to {target.name} through a channel you trust, and ask them to change it
                in Settings after signing in. They have been signed out of the mobile app.
              </p>
            </div>
          ) : (
            <p className="text-sm text-gray-600">
              Sets a new password straight away. Open reset links stop working and the user is signed out of
              the mobile app. If they have Telegram connected, they get a notice.
            </p>
          )}

          <div>
            <label htmlFor={inputId} className="mb-1 block text-xs font-medium text-gray-600">New password</label>
            <div className="flex gap-2">
              <input id={inputId} type={visible ? 'text' : 'password'} value={password} readOnly={done}
                     onChange={e => { setPassword(e.target.value); setCopied(false) }}
                     autoComplete="new-password" maxLength={MAX_LENGTH} placeholder={`At least ${MIN_LENGTH} characters`}
                     className={inputCls} />
              <button type="button" onClick={() => setVisible(v => !v)} className={BTN_SECONDARY}
                      aria-label={visible ? 'Hide password' : 'Show password'}>
                {visible ? 'Hide' : 'Show'}
              </button>
            </div>
            {password.length > 0 && password.length < MIN_LENGTH && (
              <p className="mt-1 text-xs text-amber-700">{MIN_LENGTH - password.length} more characters needed.</p>
            )}
          </div>

          {reset.isError && <p role="alert" className="text-sm text-red-600">{apiError(reset.error, 'Failed to reset password')}</p>}

          <div className="flex flex-wrap items-center justify-end gap-2 pt-1">
            {done ? (
              <>
                <button type="button" onClick={handleCopy} className={BTN_SECONDARY}>
                  {copied ? 'Copied' : 'Copy password'}
                </button>
                <button type="button" onClick={onClose} className={BTN_PRIMARY}>Done</button>
              </>
            ) : (
              <>
                <button type="button" onClick={handleGenerate} className={`${BTN_SECONDARY} mr-auto`}>Generate</button>
                <button type="button" onClick={onClose} className={BTN_SECONDARY}>Cancel</button>
                <button type="submit" disabled={!valid || reset.isPending} className={BTN_PRIMARY}>
                  {reset.isPending ? 'Saving…' : 'Set password'}
                </button>
              </>
            )}
          </div>
        </form>
      </div>
    </div>
  )
}
