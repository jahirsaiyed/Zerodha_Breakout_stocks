import { useMemo, useRef, useState } from 'react'
import type { ChangeEvent } from 'react'
import { useAuth } from '../contexts/AuthContext'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import api from '../lib/api'
import type { AddToSignalsResult, DeleteTradesResult, InstagramImportResult, InstagramQuote, InstagramTrade } from '../lib/types'
import {
  MAX_IMPORT_BYTES, diffFromEntryPct, diffTone, filterAndSort, fmtLevel, isInSignals, medianRiskReward, parseExportFile,
  timeframes, tradeDate, unaddableReason, type InstagramSort,
} from '../lib/instagram'
import { Badge } from '../components/Badge'
import { NoticeBanner, apiError, type Notice } from '../components/ui/NoticeBanner'
import { SummaryStrip } from '../components/ui/SummaryStrip'
import { RiskLadder } from '../components/ui/RiskLadder'
import { TradeDrawer } from '../components/instagram/TradeDrawer'
import { QUOTES_REFRESH_MS, quotesRefetchInterval } from '../lib/quotesPolling'


function PriceCell({ ltp, entry, loading }: { ltp: number | undefined; entry: number | null; loading: boolean }) {
  if (ltp == null) return <span className="text-gray-300">{loading ? '…' : '–'}</span>
  const diff = diffFromEntryPct(ltp, entry)
  return (
    <span className="inline-flex items-center gap-1.5">
      <span className="font-medium text-gray-800">{fmtLevel(ltp)}</span>
      {diff != null && (
        <span className={`rounded px-1.5 py-0.5 text-xs font-medium ${diffTone(diff)}`}
              title="Current price vs entry">
          {diff >= 0 ? '+' : ''}{diff.toFixed(1)}%
        </span>
      )}
    </span>
  )
}

function SignalCell({ t }: { t: InstagramTrade }) {
  if (isInSignals(t)) return <Badge label="In signals" variant="green" />
  if (t.signalId) return <Badge label={`Signal ${t.signalStatus?.toLowerCase()}`} variant="gray" />
  return <span className="text-gray-300">–</span>
}

export function InstagramPage() {
  const qc = useQueryClient()
  // Importing and adding to signals change shared signals: admins only.
  const isAdmin = useAuth().user?.role === 'ADMIN'
  const fileInput = useRef<HTMLInputElement>(null)
  const [query, setQuery] = useState('')
  const [tf, setTf] = useState('')
  const [sort, setSort] = useState<InstagramSort>('date')
  const [selected, setSelected] = useState<ReadonlySet<number>>(new Set())
  const [open, setOpen] = useState<InstagramTrade | null>(null)
  const [notice, setNotice] = useState<Notice | null>(null)

  const { data: trades = [], isLoading, isError } = useQuery<InstagramTrade[]>({
    queryKey: ['instagram-trades'],
    queryFn: () => api.get('/instagram/trades').then(r => r.data.data),
  })

  const symbolCount = useMemo(() => new Set(trades.map(t => t.symbol)).size, [trades])
  const { data: quotes = [], isLoading: quotesLoading } = useQuery<InstagramQuote[]>({
    queryKey: ['instagram-quotes'],
    queryFn: () => api.get('/instagram/quotes').then(r => r.data.data),
    enabled: trades.length > 0,
    staleTime: QUOTES_REFRESH_MS,
    refetchInterval: q => quotesRefetchInterval(
      (q.state.data?.length ?? 0) < symbolCount, q.state.dataUpdateCount),
  })
  const ltpBySymbol = useMemo(() => new Map(quotes.map(q => [q.symbol, q.ltp])), [quotes])

  const rows = useMemo(() => filterAndSort(trades, query, tf, sort), [trades, query, tf, sort])
  const addable = rows.filter(r => unaddableReason(r.t) === null)
  const allVisibleSelected = addable.length > 0 && addable.every(r => selected.has(r.t.id))

  const importFile = useMutation({
    mutationFn: async (file: File) => {
      if (file.size > MAX_IMPORT_BYTES) throw new Error('That file is larger than 10 MB.')
      const body = parseExportFile(await file.text())
      return api.post('/instagram/import', body).then(r => r.data.data as InstagramImportResult)
    },
    onSuccess: r => {
      qc.invalidateQueries({ queryKey: ['instagram-trades'] })
      qc.invalidateQueries({ queryKey: ['instagram-quotes'] })
      setNotice({
        kind: 'ok',
        title: `Imported: ${r.added} new, ${r.updated} updated, ${r.unchanged} unchanged`
          + (r.skipped ? `, ${r.skipped} skipped (no symbol or post)` : ''),
      })
    },
    onError: e => setNotice({ kind: 'error', title: apiError(e, 'Import failed.') }),
  })

  const addToSignals = useMutation({
    mutationFn: (ids: number[]) =>
      api.post('/instagram/trades/add-to-signals', { ids }).then(r => r.data.data as AddToSignalsResult),
    onSuccess: ({ results }) => {
      qc.invalidateQueries({ queryKey: ['instagram-trades'] })
      qc.invalidateQueries({ queryKey: ['signals'] })
      qc.invalidateQueries({ queryKey: ['signals-quotes'] })
      const added = results.filter(r => r.added)
      const failed = results.filter(r => !r.added)
      setSelected(new Set(failed.map(r => r.instagramTradeId)))
      setNotice({
        kind: failed.length ? (added.length ? 'warn' : 'error') : 'ok',
        title: `Added ${added.length} signal${added.length === 1 ? '' : 's'}`
          + (failed.length ? `, ${failed.length} failed` : ''),
        lines: failed.map(r => `${r.symbol ?? `#${r.instagramTradeId}`}: ${r.error}`),
      })
    },
    onError: e => setNotice({ kind: 'error', title: apiError(e, 'Could not add to signals.') }),
  })

  const deleteTrade = useMutation({
    mutationFn: (id: number) =>
      api.post('/instagram/trades/delete', { ids: [id] }).then(r => r.data.data as DeleteTradesResult),
    onSuccess: ({ results }) => {
      const failed = results.find(r => !r.deleted)
      if (failed) {
        setNotice({ kind: 'error', title: `Could not delete ${failed.symbol ?? 'the setup'}`,
                    lines: failed.error ? [failed.error] : [] })
        return
      }
      qc.invalidateQueries({ queryKey: ['instagram-trades'] })
      qc.invalidateQueries({ queryKey: ['instagram-quotes'] })
      qc.invalidateQueries({ queryKey: ['signals'] })
      qc.invalidateQueries({ queryKey: ['signals-quotes'] })
      setSelected(prev => {
        const next = new Set(prev)
        results.forEach(r => next.delete(r.instagramTradeId))
        return next
      })
      setOpen(null)
      setNotice({ kind: 'ok', title: `Deleted ${results[0]?.symbol ?? 'setup'}` })
    },
    onError: e => setNotice({ kind: 'error', title: apiError(e, 'Could not delete the setup.') }),
  })

  const toggle = (id: number) => setSelected(prev => {
    const next = new Set(prev)
    if (next.has(id)) next.delete(id)
    else next.add(id)
    return next
  })

  const toggleAllVisible = () => setSelected(prev => {
    const next = new Set(prev)
    addable.forEach(r => (allVisibleSelected ? next.delete(r.t.id) : next.add(r.t.id)))
    return next
  })

  const onFile = (e: ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0]
    e.target.value = ''
    if (file) importFile.mutate(file)
  }

  const lastImported = trades.reduce<string | null>((max, t) => (!max || t.updatedAt > max ? t.updatedAt : max), null)
  const median = medianRiskReward(trades)
  const selectedIds = [...selected].filter(id => trades.some(t => t.id === id && unaddableReason(t) === null))

  return (
    <div className="mx-auto max-w-7xl px-4 py-6 sm:px-6 lg:px-8">
      <header className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h1 className="text-xl font-semibold tracking-tight text-gray-950">Instagram signals</h1>
          <p className="mt-1 text-sm text-gray-500">
            Trade setups read from Instagram charts by Breakout Desk. Import its <b>Export JSON</b> file,
            then add the setups you want to Signals.
          </p>
        </div>
        {isAdmin && <div className="flex gap-2">
          <input ref={fileInput} type="file" accept="application/json,.json" className="hidden"
                 onChange={onFile} data-testid="import-file" />
          <button onClick={() => fileInput.current?.click()} disabled={importFile.isPending}
                  className="rounded-lg border border-gray-200 bg-surface px-3.5 py-2 text-sm font-medium text-gray-700
                             shadow-sm transition-colors hover:border-gray-300 hover:bg-gray-50 disabled:opacity-60">
            {importFile.isPending ? 'Importing…' : 'Import export file'}
          </button>
          <button onClick={() => addToSignals.mutate(selectedIds)}
                  disabled={!selectedIds.length || addToSignals.isPending}
                  className="rounded-lg bg-accent-fill px-3.5 py-2 text-sm font-semibold text-white shadow-sm
                             transition-colors hover:bg-accent-fill-hover active:translate-y-px
                             disabled:cursor-not-allowed disabled:bg-accent-300">
            {addToSignals.isPending ? 'Adding…' : selectedIds.length ? `Add ${selectedIds.length} to signals` : 'Add to signals'}
          </button>
        </div>}
      </header>

      {notice && <NoticeBanner notice={notice} onDismiss={() => setNotice(null)} />}

      <SummaryStrip items={[
        { label: 'Setups', value: String(trades.length) },
        { label: 'Symbols', value: String(new Set(trades.map(t => t.symbol)).size) },
        { label: 'Median R:R', value: median == null ? '–' : median.toFixed(1) },
        { label: 'Last imported', value: lastImported ? new Date(lastImported).toLocaleString() : 'never' },
      ]} />

      <section aria-label="Filters" className="mt-4 flex flex-wrap gap-2">
        <input type="search" value={query} onChange={e => setQuery(e.target.value)} aria-label="Search"
               placeholder="Search symbol or note…"
               className="w-64 rounded-lg border border-gray-200 px-3 py-1.5 text-sm focus:border-accent-400 focus:outline-none focus:ring-2 focus:ring-accent-100" />
        <select value={tf} onChange={e => setTf(e.target.value)} aria-label="Timeframe"
                className="rounded-lg border border-gray-200 px-3 py-1.5 text-sm">
          <option value="">All timeframes</option>
          {timeframes(trades).map(v => <option key={v} value={v}>Timeframe {v}</option>)}
        </select>
        <select value={sort} onChange={e => setSort(e.target.value as InstagramSort)} aria-label="Sort"
                className="rounded-lg border border-gray-200 px-3 py-1.5 text-sm">
          <option value="date">Newest first</option>
          <option value="rr">Best risk:reward</option>
          <option value="upside">Biggest upside %</option>
          <option value="symbol">Symbol A–Z</option>
        </select>
      </section>

      <div className="mt-4 overflow-x-auto rounded-xl border border-gray-200 bg-surface">
        <table className="min-w-full text-sm">
          <thead className="border-b border-gray-200 bg-gray-50 text-left text-xs font-medium uppercase tracking-wide text-gray-500">
            <tr>
              <th className="w-10 px-3 py-2.5">
                <input type="checkbox" aria-label="Select all addable" checked={allVisibleSelected}
                       disabled={!addable.length} onChange={toggleAllVisible} />
              </th>
              <th className="px-3 py-2.5">Date</th>
              <th className="px-3 py-2.5">Symbol</th>
              <th className="px-3 py-2.5">TF</th>
              <th className="px-3 py-2.5 text-right">Entry</th>
              <th className="px-3 py-2.5 text-right">Current</th>
              <th className="px-3 py-2.5 text-right">Stop</th>
              <th className="px-3 py-2.5 text-right">Target</th>
              <th className="px-3 py-2.5 text-right">Upside</th>
              <th className="px-3 py-2.5 text-right">R:R</th>
              <th className="px-3 py-2.5">Stop · Entry · Target</th>
              <th className="px-3 py-2.5">Signal</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-gray-100">
            {rows.map(({ t, m }) => {
              const reason = unaddableReason(t)
              return (
                <tr key={t.id} tabIndex={0} onClick={() => setOpen(t)}
                    onKeyDown={e => { if (e.key === 'Enter') setOpen(t) }}
                    className={`cursor-pointer transition-colors hover:bg-accent-50/40 focus:bg-accent-50/60 focus:outline-none ${
                      selected.has(t.id) ? 'bg-accent-50/60' : ''}`}>
                  <td className="px-3 py-2" onClick={e => e.stopPropagation()}>
                    <input type="checkbox" aria-label={`Select ${t.symbol}`} title={reason ?? 'Select to add to signals'}
                           checked={selected.has(t.id)} disabled={reason !== null} onChange={() => toggle(t.id)} />
                  </td>
                  <td className="whitespace-nowrap px-3 py-2 font-mono text-xs text-gray-500">{tradeDate(t)}</td>
                  <td className="px-3 py-2 font-semibold text-gray-900">{t.symbol}</td>
                  <td className="px-3 py-2">
                    {t.timeframe
                      ? <span className="rounded border border-gray-200 px-1.5 py-0.5 font-mono text-xs text-gray-600">{t.timeframe}</span>
                      : '–'}
                  </td>
                  <td className="px-3 py-2 text-right font-mono text-amber-600">{fmtLevel(t.entryLevel)}</td>
                  <td className="whitespace-nowrap px-3 py-2 text-right font-mono">
                    <PriceCell ltp={ltpBySymbol.get(t.symbol)} entry={t.entryLevel} loading={quotesLoading} />
                  </td>
                  <td className="px-3 py-2 text-right font-mono text-red-600">
                    {fmtLevel(t.stopLoss)}
                    {t.stopLossNote && <span className="ml-1 text-[10px] text-gray-400">{t.stopLossNote}</span>}
                  </td>
                  <td className="px-3 py-2 text-right font-mono text-emerald-600">
                    {t.targets.length ? t.targets.map(fmtLevel).join(' / ') : '–'}
                  </td>
                  <td className="px-3 py-2 text-right font-mono">{m.upside == null ? '–' : `${m.upside.toFixed(1)}%`}</td>
                  <td className={`px-3 py-2 text-right font-mono ${m.rr != null && m.rr >= 2 ? 'font-semibold text-emerald-600' : 'text-gray-500'}`}>
                    {m.rr == null ? '–' : m.rr.toFixed(1)}
                  </td>
                  <td className="px-3 py-2"><RiskLadder stop={t.stopLoss} entry={t.entryLevel} target={m.target} /></td>
                  <td className="px-3 py-2"><SignalCell t={t} /></td>
                </tr>
              )
            })}
          </tbody>
        </table>
        {isLoading && <p className="px-4 py-8 text-center text-sm text-gray-400">Loading…</p>}
        {isError && <p className="px-4 py-8 text-center text-sm text-red-600">Could not load Instagram setups.</p>}
        {!isLoading && !isError && !trades.length && (
          <p className="px-4 py-10 text-center text-sm text-gray-500">
            No Instagram setups yet. In Breakout Desk press <b>Export JSON</b>, then <b>Import export file</b> here.
          </p>
        )}
        {!!trades.length && !rows.length && (
          <p className="px-4 py-8 text-center text-sm text-gray-500">No setups match the filters.</p>
        )}
      </div>

      {open && (
        <TradeDrawer trade={open} onClose={() => setOpen(null)} canDelete={isAdmin}
                     deleting={deleteTrade.isPending} onDelete={() => deleteTrade.mutate(open.id)} />
      )}
    </div>
  )
}
