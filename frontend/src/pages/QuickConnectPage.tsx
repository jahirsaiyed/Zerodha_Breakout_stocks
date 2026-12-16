import { useEffect, useState } from 'react'
import { Link, useLocation, useSearchParams } from 'react-router-dom'
import { isAxiosError } from 'axios'
import { useQuery } from '@tanstack/react-query'
import api from '../lib/api'
import { AuthShell, authButtonCls } from '../components/auth/AuthShell'

const TOTP_STEP_SECONDS = 30
const linkCls = 'font-medium text-accent-600 hover:text-accent-700'

/** The link token: after '#' in reminder links (never sent to servers), or ?t= as a fallback. */
export function linkToken(hash: string, search: URLSearchParams): string {
  return new URLSearchParams(hash.replace(/^#/, '')).get('t') ?? search.get('t') ?? ''
}

/** Only the server's "bad link" answer means expired; network errors and 5xx/429 are retried. */
function isBadLink(error: unknown): boolean {
  return isAxiosError(error) && error.response?.status === 400
}

/** Seconds left in the current 30-second TOTP window. */
export function secondsLeftInStep(nowMs: number): number {
  return TOTP_STEP_SECONDS - (Math.floor(nowMs / 1000) % TOTP_STEP_SECONDS)
}

function ExpiredNotice() {
  return (
    <AuthShell subtitle="Connect Zerodha"
      footer={<Link to="/settings" className={linkCls}>Open Settings</Link>}>
      <p className="text-sm text-gray-700" role="alert">
        This link has expired. Use the newest reminder, or connect from Settings.
      </p>
    </AuthShell>
  )
}

/** Where the OAuth callback sends a quick-connect login back to (?zerodha=connected|error). */
function OutcomeNotice({ connected, reason }: { connected: boolean; reason: string | null }) {
  return (
    <AuthShell subtitle="Connect Zerodha"
      footer={connected ? undefined : <Link to="/settings" className={linkCls}>Open Settings</Link>}>
      {connected ? (
        <p className="text-sm text-gray-700" role="status">
          Zerodha is connected for today. Autopilot takes it from here. You can close this page.
        </p>
      ) : (
        <p className="text-sm text-gray-700" role="alert">
          {reason === 'account_mismatch'
            ? "That Zerodha account isn't the one connected to your app account (or it's connected to another user). " +
              'To switch accounts, open Settings, press Disconnect, then connect again.'
            : "Zerodha login didn't complete. Use the newest reminder link, or connect from Settings."}
        </p>
      )}
    </AuthShell>
  )
}

/**
 * Opened from the morning Telegram reminder, without signing in. Shows the current TOTP code
 * (refreshed every 30 s) and starts Kite login with a top-level form POST, so the OAuth cookie
 * is set on this site and the link is only used up when the button is pressed.
 */
export function QuickConnectPage() {
  const [searchParams] = useSearchParams()
  const { hash } = useLocation()
  const token = linkToken(hash, searchParams)
  const expired = searchParams.get('error') === 'expired'
  const outcome = searchParams.get('zerodha')
  const [now, setNow] = useState(() => Date.now())
  const [copied, setCopied] = useState(false)

  useEffect(() => {
    const id = window.setInterval(() => setNow(Date.now()), 1000)
    return () => window.clearInterval(id)
  }, [])

  const totp = useQuery({
    queryKey: ['quick-connect-totp', token],
    queryFn: async () => {
      const res = await api.post('/zerodha/quick-connect/totp', { token })
      const data = res.data?.data ?? {}
      return { code: (data.code as string | undefined) ?? null, account: (data.account as string | undefined) ?? null }
    },
    enabled: !!token && !expired && !outcome,
    retry: (count, error) => !isBadLink(error) && count < 2,
    refetchOnWindowFocus: true,
    // Refetch just after the next 30-second boundary, when the code changes.
    refetchInterval: () => (secondsLeftInStep(Date.now()) + 1) * 1000,
  })

  const code = totp.data?.code ?? null
  useEffect(() => setCopied(false), [code])

  if (outcome === 'connected' || outcome === 'error') {
    return <OutcomeNotice connected={outcome === 'connected'} reason={searchParams.get('reason')} />
  }
  if (!token || expired || isBadLink(totp.error)) return <ExpiredNotice />

  const copy = async () => {
    if (!code) return
    try {
      await navigator.clipboard.writeText(code)
      setCopied(true)
    } catch {
      setCopied(false)
    }
  }

  return (
    <AuthShell subtitle="Connect Zerodha"
      footer={<span className="text-gray-500">This link works once, within 30 minutes.</span>}>
      <div className="space-y-5 text-sm text-gray-700">
        {totp.data?.account && (
          <p className="rounded-md bg-gray-50 px-3 py-2 text-gray-600">
            Connecting Zerodha for app account <strong className="text-gray-900">{totp.data.account}</strong>.
            {' '}If that isn't you, close this page.
          </p>
        )}
        <section aria-labelledby="totp-heading" className="space-y-2">
          <h2 id="totp-heading" className="font-medium text-gray-900">1. Your TOTP code</h2>
          {totp.isPending ? (
            <p className="text-gray-400">Loading…</p>
          ) : totp.isError && totp.data === undefined ? (
            <p role="status">Couldn't load the code — check your connection. It retries automatically.</p>
          ) : code ? (
            <div className="flex items-center gap-3">
              <output aria-label="TOTP code" className="font-mono text-3xl tracking-[0.25em] text-gray-900">
                {code}
              </output>
              <button type="button" onClick={copy}
                className="rounded-md border border-gray-300 px-3 py-1.5 text-xs font-medium hover:bg-gray-50">
                {copied ? 'Copied' : 'Copy'}
              </button>
              <span className="text-xs text-gray-400" aria-live="off">{secondsLeftInStep(now)}s</span>
            </div>
          ) : (
            <p>No TOTP secret is saved for your account. Use the code from your authenticator app.</p>
          )}
        </section>

        <section aria-labelledby="login-heading" className="space-y-2">
          <h2 id="login-heading" className="font-medium text-gray-900">2. Log in to Kite</h2>
          <p className="text-gray-500">Enter your Zerodha password, then the code above. You'll come back here connected.</p>
          {/* Only once the code has loaded: that call sets the browser cookie /start requires. */}
          {totp.isSuccess && (
            <form method="POST" action="/api/zerodha/quick-connect/start" rel="noreferrer">
              <input type="hidden" name="token" value={token} />
              <button type="submit" className={authButtonCls}>Open Kite login</button>
            </form>
          )}
        </section>
      </div>
    </AuthShell>
  )
}
