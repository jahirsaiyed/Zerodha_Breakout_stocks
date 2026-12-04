export interface Notice {
  kind: 'ok' | 'warn' | 'error'
  title: string
  lines?: string[]
}

const NOTICE_STYLE: Record<Notice['kind'], string> = {
  ok: 'border-emerald-200 bg-emerald-50 text-emerald-800',
  warn: 'border-amber-200 bg-amber-50 text-amber-800',
  error: 'border-red-200 bg-red-50 text-red-700',
}

/** One dismissible message for the result of the last action on a page. */
export function NoticeBanner({ notice, onDismiss }: { notice: Notice; onDismiss: () => void }) {
  return (
    <div role="status"
         className={`mt-4 flex items-start justify-between gap-4 rounded-lg border px-4 py-3 text-sm ${NOTICE_STYLE[notice.kind]}`}>
      <div>
        <p className="font-medium">{notice.title}</p>
        {notice.lines?.length ? (
          <ul className="mt-1 list-disc pl-5">{notice.lines.map(l => <li key={l}>{l}</li>)}</ul>
        ) : null}
      </div>
      <button onClick={onDismiss} aria-label="Dismiss" className="opacity-60 hover:opacity-100">✕</button>
    </div>
  )
}

/** Reads the backend's `{ error }` message from an axios error, else the Error's message. */
export function apiError(e: unknown, fallback: string): string {
  const msg = (e as { response?: { data?: { error?: string } } })?.response?.data?.error
  return msg || (e instanceof Error && e.message) || fallback
}
