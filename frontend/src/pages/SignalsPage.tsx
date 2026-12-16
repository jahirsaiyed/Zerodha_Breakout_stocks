import { useEffect, useMemo, useState } from 'react'
import type { ChangeEvent, FormEvent } from 'react'
import { useAuth } from '../contexts/AuthContext'
import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query'
import api from '../lib/api'
import type { Position, Signal, SignalQuote, SignalSource, StopLossBasis } from '../lib/types'
import { CustomizePanel } from '../components/CustomizePanel'
import { loadColumnOrder, saveVisibleKeys } from '../lib/columnPrefs'
import {
  DEFAULT_SIGNAL_COLUMNS,
  SIGNAL_COLUMNS_STORAGE_KEY,
  SIGNAL_COLUMN_LABELS,
  type SignalColumnKey,
} from '../lib/signalsColumns'
import {
  NO_FILTERS, filterAndSortSignals, summarize, type SignalFilters, type SignalSort, type StatusFilter,
} from '../lib/signals'
import { PlaceOrderModal, RecordManualOrderModal } from '../components/signals/OrderModals'
import { SignalDrawer } from '../components/signals/SignalDrawer'
import {
  BASIS_OPTIONS, NUMERIC_COLUMNS, SIGNAL_CELLS, inputCls, type CellCtx, type EditState,
} from '../components/signals/signalCells'
import { NoticeBanner, apiError, type Notice } from '../components/ui/NoticeBanner'
import { SummaryStrip } from '../components/ui/SummaryStrip'
import { quotesRefetchInterval } from '../lib/quotesPolling'
import { useIsPhone } from '../hooks/useMediaQuery'
import { SignalCards } from '../components/signals/SignalCards'
import { BulkActionBar } from '../components/signals/BulkActionBar'
import { CLOSED_POSITION_STATUSES, actionableRows, unselectableReason } from '../lib/signalBulk'
import { useSignalBulkActions } from '../hooks/useSignalBulkActions'

const SIGNAL_COLUMN_OPTIONS = DEFAULT_SIGNAL_COLUMNS.map(key => ({ key, label: SIGNAL_COLUMN_LABELS[key] }))
const EMPTY = { symbol: '', entryPrice: '', stopLoss: '', target: '', closingBasis: 'DAILY' as StopLossBasis, notes: '' }
const NOTICE_TIMEOUT_MS = 8000

const SOURCE_OPTIONS: { value: SignalSource | ''; label: string }[] = [
  { value: '', label: 'All sources' },
  { value: 'GOOGLE_SHEET', label: 'Sheet' },
  { value: 'INSTAGRAM', label: 'Instagram' },
  { value: 'MANUAL', label: 'Manual' },
]
const STATUS_OPTIONS: { value: StatusFilter; label: string }[] = [
  { value: 'ALL', label: 'Active + closed' },
  { value: 'ACTIVE', label: 'Active only' },
  { value: 'INACTIVE', label: 'Cancelled / expired' },
]
const SORT_OPTIONS: { value: SignalSort; label: string }[] = [
  { value: 'rank', label: 'Best rank' },
  { value: 'nearEntry', label: 'Closest to entry' },
  { value: 'rr', label: 'Best risk:reward' },
  { value: 'upside', label: 'Biggest upside %' },
  { value: 'date', label: 'Newest first' },
  { value: 'symbol', label: 'Symbol A–Z' },
]

const selectCls = 'rounded-lg border border-gray-200 bg-surface px-3 py-1.5 text-sm'
const thCls = 'whitespace-nowrap px-3 py-2.5'

export function SignalsPage() {
  const qc = useQueryClient()
  // Signals are shared and auto-traded for everyone: only admins add, edit, cancel or sync them.
  const isAdmin = useAuth().user?.role === 'ADMIN'
  const [showForm, setShowForm] = useState(false)
  const [form, setForm] = useState(EMPTY)
  const [formError, setFormError] = useState('')
  const [editState, setEditState] = useState<EditState | null>(null)
  const [editError, setEditError] = useState('')
  const [tradeSignal, setTradeSignal] = useState<Signal | null>(null)
  const [manualSignal, setManualSignal] = useState<Signal | null>(null)
  const [openId, setOpenId] = useState<number | null>(null)
  const isPhone = useIsPhone()
  const [notice, setNotice] = useState<Notice | null>(null)
  const [selected, setSelected] = useState<ReadonlySet<number>>(new Set())
  const [filters, setFilters] = useState<SignalFilters>(NO_FILTERS)
  const [sort, setSort] = useState<SignalSort>('rank')
  const [columns, setColumnsState] = useState<SignalColumnKey[]>(() =>
    loadColumnOrder(SIGNAL_COLUMNS_STORAGE_KEY, DEFAULT_SIGNAL_COLUMNS, DEFAULT_SIGNAL_COLUMNS))

  // Success messages clear themselves; errors stay until dismissed.
  useEffect(() => {
    if (notice?.kind !== 'ok') return
    const timer = setTimeout(() => setNotice(null), NOTICE_TIMEOUT_MS)
    return () => clearTimeout(timer)
  }, [notice])

  const handleColumnsChange = (keys: string[]) => {
    const next = keys as SignalColumnKey[]
    setColumnsState(next)
    saveVisibleKeys(SIGNAL_COLUMNS_STORAGE_KEY, next)
  }

  const { data: signals = [], isLoading } = useQuery<Signal[]>({
    queryKey: ['signals'],
    queryFn: () => api.get('/signals').then(r => r.data.data),
  })

  const { data: quotes = [] } = useQuery<SignalQuote[]>({
    queryKey: ['signals-quotes'],
    queryFn: () => api.get('/signals/quotes').then(r => r.data.data),
    refetchInterval: q => quotesRefetchInterval(
      q.state.data?.some(x => x.ltp == null) ?? false, q.state.dataUpdateCount),
  })

  // Signals that already have an open position get "Ordered" instead of Trade/Record Manual.
  const { data: positions = [] } = useQuery<Position[]>({
    queryKey: ['positions'],
    queryFn: () => api.get('/portfolio/positions').then(r => r.data),
    staleTime: 30_000,
  })

  // Signals this user told autopilot not to trade (per user; manual Trade still works).
  const { data: skippedIds = [] } = useQuery<number[]>({
    queryKey: ['signal-skips'],
    queryFn: () => api.get('/signals/skips').then(r => r.data.data),
    staleTime: 30_000,
  })
  const skippedSignalIds = useMemo(() => new Set(skippedIds), [skippedIds])

  const occupiedSignalIds = useMemo(() => new Set(
    positions
      .filter(p => p.status === 'PENDING_ENTRY' || p.status === 'ACTIVE')
      .map(p => p.signalId)
      .filter((id): id is number => id != null),
  ), [positions])

  // Signals this user already traded and fully exited are "Closed" for them and never traded again
  // (the backend enforces the same rule). A CANCELLED position never filled, so it doesn't count.
  const closedSignalIds = useMemo(() => new Set(
    positions
      .filter(p => CLOSED_POSITION_STATUSES.has(p.status))
      .map(p => p.signalId)
      .filter((id): id is number => id != null),
  ), [positions])

  const quotesMap = useMemo(() => new Map<number, SignalQuote>(quotes.map(q => [q.signalId, q])), [quotes])
  const rows = useMemo(() => filterAndSortSignals(signals, quotesMap, filters, sort), [signals, quotesMap, filters, sort])
  const summary = summarize(signals, quotesMap, occupiedSignalIds)
  const bulkRows = actionableRows(rows, selected, occupiedSignalIds, closedSignalIds)
  const selectableIds = rows
    .filter(r => unselectableReason(r.sig, occupiedSignalIds.has(r.sig.id), closedSignalIds.has(r.sig.id)) === null)
    .map(r => r.sig.id)
  const allVisibleSelected = selectableIds.length > 0 && selectableIds.every(id => selected.has(id))
  const bulk = useSignalBulkActions({
    onNotice: setNotice,
    onDone: failedIds => setSelected(new Set(failedIds)),
  })

  const toggleSelected = (id: number) => setSelected(prev => {
    const next = new Set(prev)
    if (next.has(id)) next.delete(id)
    else next.add(id)
    return next
  })
  const toggleAllVisible = () => setSelected(prev => {
    const next = new Set(prev)
    selectableIds.forEach(id => (allVisibleSelected ? next.delete(id) : next.add(id)))
    return next
  })

  const openSignal = openId == null ? null : signals.find(s => s.id === openId) ?? null

  const refreshSignals = () => {
    qc.invalidateQueries({ queryKey: ['signals'] })
    qc.invalidateQueries({ queryKey: ['signals-quotes'] })
  }

  const create = useMutation({
    mutationFn: (body: typeof EMPTY) => api.post('/signals', {
      symbol: body.symbol.toUpperCase().trim(),
      entryPrice: Number(body.entryPrice),
      stopLoss: Number(body.stopLoss),
      target: Number(body.target),
      closingBasis: body.closingBasis,
      notes: body.notes || null,
    }),
    onSuccess: () => {
      refreshSignals()
      setShowForm(false)
      setForm(EMPTY)
      setFormError('')
    },
    onError: e => setFormError(apiError(e, 'Failed to create signal')),
  })

  const update = useMutation({
    mutationFn: (state: EditState) => api.put(`/signals/${state.id}`, {
      entryPrice: Number(state.entryPrice),
      stopLoss: Number(state.stopLoss),
      target: Number(state.target),
      closingBasis: state.closingBasis,
      notes: state.notes || null,
    }),
    onSuccess: () => {
      refreshSignals()
      setEditState(null)
      setEditError('')
    },
    onError: e => setEditError(apiError(e, 'Update failed')),
  })

  const cancelSignal = useMutation({
    mutationFn: (id: number) => api.delete(`/signals/${id}`),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['signals'] })
      setNotice(null)
    },
    onError: e => setNotice({ kind: 'error', title: apiError(e, 'Failed to cancel signal') }),
  })

  const toggleSkip = useMutation({
    mutationFn: ({ id, skip }: { id: number; skip: boolean }) =>
      skip ? api.post(`/signals/${id}/skip`) : api.delete(`/signals/${id}/skip`),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['signal-skips'] }),
    onError: e => setNotice({ kind: 'error', title: apiError(e, 'Could not change auto-trade for this signal') }),
  })

  const syncNow = useMutation({
    mutationFn: () => api.post('/signals/sync'),
    onSuccess: res => {
      refreshSignals()
      const d = res.data.data
      setNotice({
        kind: 'ok',
        title: `Sync complete — ${d.signalsAdded} added, ${d.signalsModified} modified, ${d.signalsRemoved} removed`,
      })
    },
    onError: e => setNotice({ kind: 'error', title: apiError(e, 'Sync failed') }),
  })

  const handleSubmit = (e: FormEvent) => {
    e.preventDefault()
    setFormError('')
    create.mutate(form)
  }

  const startEdit = (sig: Signal) => {
    setOpenId(null)
    setEditState({
      id: sig.id,
      entryPrice: String(sig.entryPrice),
      stopLoss: String(sig.stopLoss),
      target: String(sig.target),
      closingBasis: sig.closingBasis,
      notes: sig.notes ?? '',
    })
    setEditError('')
  }

  const setEdit = (k: keyof EditState) => (e: ChangeEvent<HTMLInputElement>) =>
    setEditState(prev => prev ? { ...prev, [k]: e.target.value } : prev)

  const handleSuccess = (msg: string) => setNotice({ kind: 'ok', title: msg })
  const setFilter = <K extends keyof SignalFilters>(key: K, value: SignalFilters[K]) =>
    setFilters(prev => ({ ...prev, [key]: value }))

  return (
    <div className="px-4 py-6 sm:px-6 lg:px-8">
      {tradeSignal && (
        <PlaceOrderModal signal={tradeSignal} onClose={() => setTradeSignal(null)} onSuccess={handleSuccess} />
      )}
      {manualSignal && (
        <RecordManualOrderModal signal={manualSignal} onClose={() => setManualSignal(null)} onSuccess={handleSuccess} />
      )}

      <header className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h1 className="text-xl font-semibold tracking-tight text-gray-950">Signals</h1>
          <p className="mt-1 text-sm text-gray-500">
            Breakout signals from the Google Sheet, Instagram and manual entry. Click a row for details.
          </p>
        </div>
        {isAdmin && <div className="flex gap-2">
          <button onClick={() => syncNow.mutate()} disabled={syncNow.isPending}
                  className="rounded-lg border border-gray-200 bg-surface px-3.5 py-2 text-sm font-medium text-gray-700
                             shadow-sm transition-colors hover:border-gray-300 hover:bg-gray-50 disabled:opacity-60">
            {syncNow.isPending ? 'Syncing…' : 'Sync Now'}
          </button>
          <button onClick={() => setShowForm(v => !v)}
                  className="rounded-lg bg-accent-fill px-3.5 py-2 text-sm font-semibold text-white shadow-sm
                             transition-colors hover:bg-accent-fill-hover active:translate-y-px">
            {showForm ? 'Cancel' : '+ Add Signal'}
          </button>
        </div>}
      </header>

      {notice && <NoticeBanner notice={notice} onDismiss={() => setNotice(null)} />}

      {isAdmin && showForm && (
        <section aria-label="New signal" className="mt-4 rounded-xl border border-accent-100 bg-accent-50/40 p-5">
          <h2 className="mb-4 text-sm font-semibold text-gray-900">New Signal</h2>
          <form onSubmit={handleSubmit} className="grid grid-cols-2 gap-4 lg:grid-cols-6">
            {[
              { name: 'symbol',     label: 'Symbol',      placeholder: 'RELIANCE' },
              { name: 'entryPrice', label: 'Entry Price', placeholder: '2400' },
              { name: 'stopLoss',   label: 'Stop Loss',   placeholder: '2300' },
              { name: 'target',     label: 'Target',      placeholder: '2600' },
              { name: 'notes',      label: 'Notes',       placeholder: 'Optional' },
            ].map(({ name, label, placeholder }) => (
              <div key={name}>
                <label className="mb-1 block text-xs font-medium text-gray-600">{label}</label>
                <input
                  value={form[name as keyof typeof EMPTY] as string}
                  onChange={e => setForm(f => ({ ...f, [name]: e.target.value }))}
                  placeholder={placeholder}
                  required={name !== 'notes'}
                  className="w-full rounded-lg border border-gray-200 bg-surface px-3 py-2 text-sm
                             focus:border-accent-400 focus:outline-none focus:ring-2 focus:ring-accent-100" />
              </div>
            ))}
            <div>
              <label className="mb-1 block text-xs font-medium text-gray-600">SL Basis</label>
              <select value={form.closingBasis} required
                onChange={e => setForm(f => ({ ...f, closingBasis: e.target.value as StopLossBasis }))}
                className="w-full rounded-lg border border-gray-200 bg-surface px-3 py-2 text-sm
                           focus:border-accent-400 focus:outline-none focus:ring-2 focus:ring-accent-100">
                {BASIS_OPTIONS.map(b => <option key={b} value={b}>{b}</option>)}
              </select>
            </div>
            <div className="col-span-2 flex items-end gap-2 lg:col-span-6">
              {formError && <p className="text-xs text-red-600">{formError}</p>}
              <button type="submit" disabled={create.isPending}
                className="rounded-lg bg-accent-fill px-3.5 py-2 text-sm font-semibold text-white hover:bg-accent-fill-hover disabled:opacity-60">
                {create.isPending ? 'Adding…' : 'Add Signal'}
              </button>
            </div>
          </form>
        </section>
      )}

      <SummaryStrip items={[
        { label: 'Active signals', value: String(summary.active) },
        { label: 'Ordered', value: String(summary.ordered) },
        { label: 'Median R:R', value: summary.medianRiskReward == null ? '–' : summary.medianRiskReward.toFixed(1) },
        { label: 'Within ±5% of entry', value: String(summary.nearEntry) },
      ]} />

      <section aria-label="Filters" className="mt-4 flex flex-wrap items-center gap-2">
        <input type="search" value={filters.query} onChange={e => setFilter('query', e.target.value)}
               aria-label="Search" placeholder="Search symbol or note…"
               className="w-64 rounded-lg border border-gray-200 px-3 py-1.5 text-sm focus:border-accent-400 focus:outline-none focus:ring-2 focus:ring-accent-100" />
        <select aria-label="Status" value={filters.status} className={selectCls}
                onChange={e => setFilter('status', e.target.value as StatusFilter)}>
          {STATUS_OPTIONS.map(o => <option key={o.value} value={o.value}>{o.label}</option>)}
        </select>
        <select aria-label="Source" value={filters.source} className={selectCls}
                onChange={e => setFilter('source', e.target.value as SignalSource | '')}>
          {SOURCE_OPTIONS.map(o => <option key={o.value} value={o.value}>{o.label}</option>)}
        </select>
        <select aria-label="SL basis filter" value={filters.basis} className={selectCls}
                onChange={e => setFilter('basis', e.target.value as StopLossBasis | '')}>
          <option value="">All SL bases</option>
          {BASIS_OPTIONS.map(b => <option key={b} value={b}>SL basis {b}</option>)}
        </select>
        <select aria-label="Sort" value={sort} className={selectCls}
                onChange={e => setSort(e.target.value as SignalSort)}>
          {SORT_OPTIONS.map(o => <option key={o.value} value={o.value}>{o.label}</option>)}
        </select>
        <div className="ml-auto">
          <CustomizePanel label="Customize columns" options={SIGNAL_COLUMN_OPTIONS} visibleKeys={columns}
                          onChange={handleColumnsChange} defaultKeys={DEFAULT_SIGNAL_COLUMNS} reorderOnly />
        </div>
      </section>

      {!isPhone && bulkRows.length > 0 && (
        <BulkActionBar selected={bulkRows} isPending={bulk.isPending} canManage={isAdmin}
                       onRun={(action, ids) => bulk.mutate({ action, ids })}
                       onClear={() => setSelected(new Set())} />
      )}

      <div className="mt-4 max-h-[70vh] overflow-auto rounded-xl border border-gray-200 bg-surface">
        {isPhone ? <SignalCards rows={rows} onOpen={setOpenId} /> : (
        <table className="min-w-full text-sm">
          <thead className="sticky top-0 z-10 border-b border-gray-200 bg-gray-50 text-left text-xs font-medium uppercase tracking-wide text-gray-500">
            <tr>
              <th className="w-10 px-3 py-2.5">
                <input type="checkbox" aria-label="Select all active signals" checked={allVisibleSelected}
                       disabled={!selectableIds.length || bulk.isPending} onChange={toggleAllVisible} />
              </th>
              <th className={thCls}>#</th>
              <th className={thCls}>Symbol</th>
              {columns.map(key => (
                <th key={key} className={`${thCls} ${NUMERIC_COLUMNS.has(key) ? 'text-right' : ''}`}>
                  {SIGNAL_COLUMN_LABELS[key]}
                </th>
              ))}
              <th className={thCls}></th>
            </tr>
          </thead>
          <tbody className="divide-y divide-gray-100">
            {rows.map(({ sig, quote, upside }) => {
              const isEditing = editState?.id === sig.id
              const hasPosition = occupiedSignalIds.has(sig.id)
              const isClosed = !hasPosition && closedSignalIds.has(sig.id)
              const ctx: CellCtx = { isEditing, editState, setEditState, setEdit, quote, upside }
              const cells = columns.map(key => (
                <td key={key} className={`whitespace-nowrap px-3 ${isEditing ? 'py-2' : 'py-2.5'} ${NUMERIC_COLUMNS.has(key) ? 'text-right' : ''}`}>
                  {SIGNAL_CELLS[key](sig, ctx)}
                </td>
              ))

              if (isEditing && editState) {
                return (
                  <tr key={sig.id} className="bg-accent-50/40">
                    <td className="px-3 py-2" />
                    <td className="px-3 py-2 text-gray-300">—</td>
                    <td className="px-3 py-2 font-semibold text-gray-900">{sig.symbol}</td>
                    {cells}
                    <td className="px-3 py-2">
                      <div className="flex flex-col gap-1">
                        <input value={editState.notes} onChange={setEdit('notes')} placeholder="Notes" className={inputCls} />
                        {editError && <p className="text-xs text-red-600">{editError}</p>}
                        <div className="flex gap-2">
                          <button onClick={() => update.mutate(editState)} disabled={update.isPending}
                                  className="rounded-md bg-accent-fill px-3 py-1 text-xs font-medium text-white hover:bg-accent-fill-hover disabled:opacity-60">
                            {update.isPending ? 'Saving…' : 'Save'}
                          </button>
                          <button onClick={() => setEditState(null)}
                                  className="rounded-md border border-gray-200 px-3 py-1 text-xs text-gray-500 hover:bg-gray-50">
                            Cancel
                          </button>
                        </div>
                      </div>
                    </td>
                  </tr>
                )
              }

              const active = sig.status === 'ACTIVE'
              const blockReason = unselectableReason(sig, hasPosition, isClosed)
              const isSelected = selected.has(sig.id) && blockReason === null
              return (
                <tr key={sig.id} tabIndex={0} onClick={() => setOpenId(sig.id)}
                    onKeyDown={e => { if (e.key === 'Enter' && e.target === e.currentTarget) setOpenId(sig.id) }}
                    className={`cursor-pointer transition-colors hover:bg-accent-50/40 focus:bg-accent-50/60 focus:outline-none ${
                      active ? '' : 'opacity-60'} ${isSelected ? 'bg-accent-50/60' : ''}`}>
                  <td className="px-3 py-2.5" onClick={e => e.stopPropagation()}>
                    <input type="checkbox" aria-label={`Select ${sig.symbol}`} title={blockReason ?? 'Select for a bulk action'}
                           checked={isSelected} disabled={blockReason !== null || bulk.isPending}
                           onChange={() => toggleSelected(sig.id)} />
                  </td>
                  <td className="px-3 py-2.5">
                    {active && quote?.rank != null
                      ? <span className="inline-flex h-5 w-5 items-center justify-center rounded-full bg-accent-100 text-xs font-semibold text-accent-600">{quote.rank}</span>
                      : <span className="text-gray-300">—</span>}
                  </td>
                  <td className="px-3 py-2.5">
                    <span className="font-semibold text-gray-900">{sig.symbol}</span>
                    {sig.personal && (
                      <span title="Your own recorded Kite trade — only you see it and it is never auto-traded"
                            className="ml-1.5 rounded bg-gray-100 px-1.5 py-0.5 text-[10px] font-medium text-gray-600">
                        Personal
                      </span>
                    )}
                    {active && !hasPosition && !isClosed && skippedSignalIds.has(sig.id) && (
                      <span title="Autopilot won't trade this signal for you"
                            className="ml-1.5 rounded bg-amber-50 px-1.5 py-0.5 text-[10px] font-medium text-amber-700">
                        Skipped
                      </span>
                    )}
                    <span className="mt-0.5 block font-mono text-xs text-gray-400">
                      {new Date(sig.addedAt).toLocaleDateString('en-IN')}
                    </span>
                  </td>
                  {cells}
                  <td className="px-3 py-2.5" onClick={e => e.stopPropagation()}>
                    {active && (
                      <div className="flex gap-1.5">
                        {isClosed ? (
                          <span title="You already traded and closed this signal — it won't be traded again"
                                className="rounded-md border border-gray-200 bg-gray-50 px-2.5 py-1 text-xs font-medium text-gray-500">
                            Closed
                          </span>
                        ) : !hasPosition ? (
                          <>
                            <button onClick={() => setTradeSignal(sig)}
                                    className="rounded-md border border-emerald-200 bg-emerald-50 px-2.5 py-1 text-xs font-medium text-emerald-700 hover:border-emerald-300 hover:bg-emerald-100">
                              Trade
                            </button>
                            <button onClick={() => setManualSignal(sig)}
                                    title="Record a trade you already placed manually in Zerodha"
                                    className="rounded-md border border-amber-200 bg-surface px-2.5 py-1 text-xs font-medium text-amber-700 hover:border-amber-300 hover:bg-amber-50">
                              Record Manual
                            </button>
                          </>
                        ) : (
                          <span className="rounded-md border border-accent-100 bg-accent-50 px-2.5 py-1 text-xs font-medium text-accent-600">
                            Ordered
                          </span>
                        )}
                        {isAdmin && !sig.personal && (
                          <>
                            <button onClick={() => startEdit(sig)}
                                    className="rounded-md border border-gray-200 px-2.5 py-1 text-xs text-gray-500 hover:border-accent-200 hover:bg-accent-50 hover:text-accent-600">
                              Edit
                            </button>
                            <button onClick={() => cancelSignal.mutate(sig.id)}
                                    className="rounded-md border border-gray-200 px-2.5 py-1 text-xs text-gray-500 hover:border-red-200 hover:bg-red-50 hover:text-red-600">
                              Cancel
                            </button>
                          </>
                        )}
                      </div>
                    )}
                  </td>
                </tr>
              )
            })}
          </tbody>
        </table>
        )}
        {isLoading && <p className="px-4 py-8 text-center text-sm text-gray-400">Loading…</p>}
        {!isLoading && !signals.length && (
          <p className="px-4 py-10 text-center text-sm text-gray-500">No signals yet. Add one above, or sync the sheet.</p>
        )}
        {!!signals.length && !rows.length && (
          <p className="px-4 py-8 text-center text-sm text-gray-500">No signals match the filters.</p>
        )}
      </div>

      {openSignal && (
        <SignalDrawer
          signal={openSignal}
          quote={quotesMap.get(openSignal.id)}
          hasPosition={occupiedSignalIds.has(openSignal.id)}
          isClosed={!occupiedSignalIds.has(openSignal.id) && closedSignalIds.has(openSignal.id)}
          isSkipped={skippedSignalIds.has(openSignal.id)}
          canManage={isAdmin && !openSignal.personal}
          onToggleSkip={() => toggleSkip.mutate({ id: openSignal.id, skip: !skippedSignalIds.has(openSignal.id) })}
          onClose={() => setOpenId(null)}
          onTrade={() => { setOpenId(null); setTradeSignal(openSignal) }}
          onRecordManual={() => { setOpenId(null); setManualSignal(openSignal) }}
          onEdit={() => startEdit(openSignal)}
          onCancel={() => { setOpenId(null); cancelSignal.mutate(openSignal.id) }}
        />
      )}
    </div>
  )
}
