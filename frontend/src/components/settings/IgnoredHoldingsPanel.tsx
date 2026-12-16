import { useState } from 'react'
import type { FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import api from '../../lib/api'
import { apiError } from '../ui/NoticeBanner'

const QUERY_KEY = ['ignored-holdings']

/**
 * Holdings kept outside the app (long-term investments): the morning unmanaged-holdings
 * alert stays quiet about these. Same list as Telegram /ignore and /unignore.
 */
export function IgnoredHoldingsPanel() {
  const qc = useQueryClient()
  const [symbol, setSymbol] = useState('')
  const [error, setError] = useState<string | null>(null)

  const list = useQuery({
    queryKey: QUERY_KEY,
    queryFn: async () => (await api.get('/users/me/ignored-holdings')).data.data as string[],
  })

  const onDone = (data: string[]) => {
    qc.setQueryData(QUERY_KEY, data)
    setError(null)
  }

  const add = useMutation({
    mutationFn: async (s: string) => (await api.post('/users/me/ignored-holdings', { symbol: s })).data.data as string[],
    onSuccess: data => { onDone(data); setSymbol('') },
    onError: e => setError(apiError(e, 'Could not add the symbol.')),
  })

  const remove = useMutation({
    mutationFn: async (s: string) =>
      (await api.delete(`/users/me/ignored-holdings/${encodeURIComponent(s)}`)).data.data as string[],
    onSuccess: onDone,
    onError: e => setError(apiError(e, 'Could not remove the symbol.')),
  })

  const submit = (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault()
    const s = symbol.trim()
    if (s) add.mutate(s)
  }

  const symbols = list.data ?? []

  return (
    <section aria-labelledby="ignored-holdings-heading" className="rounded-xl border border-gray-200 bg-surface p-6">
      <h2 id="ignored-holdings-heading" className="mb-1 text-sm font-semibold text-gray-900">Ignored holdings</h2>
      <p className="mb-4 text-xs text-gray-400">
        Stocks you hold outside the app. The morning “unmanaged position” alert skips these.
        In Telegram: <code>/ignore INFY</code>.
      </p>

      {list.isPending ? (
        <p className="text-sm text-gray-400">Loading…</p>
      ) : list.isError ? (
        <p className="text-sm text-red-600" role="alert">Could not load the list.</p>
      ) : symbols.length === 0 ? (
        <p className="text-sm text-gray-500">None yet.</p>
      ) : (
        <ul className="mb-1 flex flex-wrap gap-2" aria-label="Ignored symbols">
          {symbols.map(s => (
            <li key={s} className="flex items-center gap-1 rounded-full border border-gray-200 py-1 pl-3 pr-1 text-xs font-medium text-gray-700">
              {s}
              <button type="button" aria-label={`Stop ignoring ${s}`} disabled={remove.isPending}
                onClick={() => remove.mutate(s)}
                className="rounded-full px-1.5 text-gray-400 hover:bg-gray-100 hover:text-gray-700 focus-visible:outline focus-visible:outline-2 focus-visible:outline-accent-500">
                ×
              </button>
            </li>
          ))}
        </ul>
      )}

      <form onSubmit={submit} className="mt-4 flex gap-2">
        <label htmlFor="ignore-symbol" className="sr-only">Symbol to ignore</label>
        <input id="ignore-symbol" value={symbol} onChange={e => setSymbol(e.target.value.toUpperCase())}
          placeholder="e.g. INFY" maxLength={40} autoComplete="off"
          className="w-40 rounded-md border border-gray-300 bg-surface px-3 py-1.5 text-sm uppercase focus:border-accent-500 focus:outline-none focus:ring-1 focus:ring-accent-500" />
        <button type="submit" disabled={add.isPending || !symbol.trim()}
          className="rounded-md bg-accent-fill px-3 py-1.5 text-sm font-medium text-white hover:bg-accent-fill-hover disabled:opacity-60">
          {add.isPending ? 'Adding…' : 'Ignore'}
        </button>
      </form>
      {error && <p className="mt-2 text-sm text-red-600" role="alert">{error}</p>}
    </section>
  )
}
