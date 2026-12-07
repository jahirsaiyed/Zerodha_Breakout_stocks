import type { ReactNode } from 'react'

/** Shared input style for the signed-out pages (login, forgot and reset password). */
export const authInputCls =
  'w-full rounded-md border border-gray-200 px-3 py-2 text-sm ' +
  'focus:border-accent-400 focus:outline-none focus:ring-1 focus:ring-accent-400'

export const authButtonCls =
  'w-full rounded-md bg-accent-fill py-2.5 text-sm font-medium text-white ' +
  'transition-colors hover:bg-accent-fill-hover disabled:opacity-60'

interface AuthShellProps {
  subtitle: string
  children: ReactNode
  footer?: ReactNode
}

/** Centred brand header and card used by every signed-out page. */
export function AuthShell({ subtitle, children, footer }: AuthShellProps) {
  return (
    <div className="flex min-h-screen items-center justify-center bg-gray-50 px-4">
      <div className="w-full max-w-sm">
        <div className="mb-8 text-center">
          <h1 className="text-2xl font-semibold text-gray-950">
            Breakout<span className="text-accent-500">.</span>
          </h1>
          <p className="mt-1 text-sm text-gray-500">{subtitle}</p>
        </div>
        <div className="rounded-xl border border-gray-200 bg-surface p-8">{children}</div>
        {footer && <div className="mt-6 text-center text-sm text-gray-500">{footer}</div>}
      </div>
    </div>
  )
}
