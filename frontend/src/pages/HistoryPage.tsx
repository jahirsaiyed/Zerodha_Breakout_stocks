import { useMemo, useState } from 'react'
import type { ReactNode } from 'react'
import { useQuery } from '@tanstack/react-query'
import {
  AreaChart, Area, XAxis, YAxis, CartesianGrid, Tooltip,
  ResponsiveContainer, ReferenceLine,
} from 'recharts'
import api from '../lib/api'
import type { Position } from '../lib/types'
import { Badge, statusVariant, statusLabel } from '../components/Badge'
import { CustomizePanel } from '../components/CustomizePanel'
import { loadColumnOrder, saveVisibleKeys } from '../lib/columnPrefs'
import {
  DEFAULT_HISTORY_COLUMNS,
  HISTORY_COLUMNS_STORAGE_KEY,
  HISTORY_COLUMN_LABELS,
  type HistoryColumnKey,
} from '../lib/historyColumns'
import {
  buildHistoryRows, fmtR, historyCsv, historyStats, statsBySource,
  type HistoryRow, type HistorySort, type OutcomeFilter,
} from '../lib/history'
import { fmtLevel, fmtSignedPct } from '../lib/levels'
import { fmtInr, fmtSignedInr, pnlTone } from '../lib/money'
import { useChartColors } from '../hooks/useThemeColors'
import { HistoryDrawer } from '../components/history/HistoryDrawer'
import { PageHeader } from '../components/ui/PageHeader'
import { SummaryStrip } from '../components/ui/SummaryStrip'
import { FilterBar, FilterSelect, SearchInput } from '../components/ui/Filters'
import { SOURCE_BADGE } from '../components/signals/sourceBadge'
import { BTN_SECONDARY, EMPTY, LEVEL_TONE, PAGE, ROW_CLICKABLE, TABLE_WRAP, TD, TH, THEAD } from '../components/ui/styles'

const HISTORY_COLUMN_OPTIONS = DEFAULT_HISTORY_COLUMNS.map(key => ({ key, label: HISTORY_COLUMN_LABELS[key] }))
const NUMERIC = new Set<HistoryColumnKey>(['qty', 'avgEntry', 'exit', 'pnl', 'returnPct', 'rMultiple', 'held'])

const OUTCOME_OPTIONS: { value: OutcomeFilter; label: string }[] = [
  { value: 'ALL', label: 'All outcomes' },
  { value: 'CLOSED_TARGET', label: 'Target Hit' },
  { value: 'CLOSED_SL', label: 'Stop Loss' },
  { value: 'CLOSED_MANUAL', label: 'Manual Exit' },
  { value: 'CANCELLED', label: 'Cancelled (never filled)' },
]
const SORT_OPTIONS: { value: HistorySort; label: string }[] = [
  { value: 'newest', label: 'Newest first' },
  { value: 'oldest', label: 'Oldest first' },
  { value: 'best', label: 'Best P&L' },
  { value: 'worst', label: 'Worst P&L' },
]

const dash = <span className="text-gray-300">—</span>

/** Saves the given text as a file through a temporary download link. */
function downloadText(filename: string, text: string, type: string) {
  const url = URL.createObjectURL(new Blob([text], { type }))
  const a = document.createElement('a')
  a.href = url
  a.download = filename
  a.click()
  URL.revokeObjectURL(url)
}

const COLUMN_CELLS: Record<HistoryColumnKey, (r: HistoryRow) => ReactNode> = {
  qty: r => <span className="font-mono">{r.pos.quantity}</span>,
  avgEntry: r => r.pos.avgEntryPrice == null ? dash
    : <span className={`font-mono ${LEVEL_TONE.entry}`}>{fmtLevel(r.pos.avgEntryPrice)}</span>,
  exit: r => r.pos.exitPrice == null ? dash
    : <span className="font-mono text-gray-700" title={r.pos.exitPriceEstimated ? 'Estimated — open to correct' : undefined}>
        {r.pos.exitPriceEstimated && '≈ '}{fmtLevel(r.pos.exitPrice)}
      </span>,
  rMultiple: r => r.rMultiple == null ? dash
    : <span className={`font-mono text-xs ${pnlTone(r.rMultiple)}`}>{fmtR(r.rMultiple)}</span>,
  source: r => r.pos.signalSource
    ? <Badge label={SOURCE_BADGE[r.pos.signalSource].label} variant={SOURCE_BADGE[r.pos.signalSource].variant} />
    : dash,
  pnl: r => r.pos.realisedPnl == null ? dash
    : <span className={`font-mono font-medium ${pnlTone(r.pos.realisedPnl)}`}>{fmtSignedInr(r.pos.realisedPnl)}</span>,
  returnPct: r => r.returnPct == null ? dash
    : <span className={`font-mono text-xs ${pnlTone(r.returnPct)}`}>{fmtSignedPct(r.returnPct)}</span>,
  held: r => r.heldDays == null ? dash : <span className="font-mono text-gray-600">{r.heldDays}d</span>,
  outcome: r => <Badge label={statusLabel(r.pos.status)} variant={statusVariant(r.pos.status)} />,
  closed: r => (
    <span className="font-mono text-xs text-gray-500">
      {r.pos.closedAt ? new Date(r.pos.closedAt).toLocaleDateString('en-IN') : '—'}
    </span>
  ),
}

/** Running total of realised P&L, one point per closed trade in closing order. */
function cumulativePnl(positions: Position[]) {
  const closed = positions
    .filter(p => ['CLOSED_TARGET', 'CLOSED_SL', 'CLOSED_MANUAL'].includes(p.status) && p.closedAt)
    .sort((a, b) => Date.parse(a.closedAt!) - Date.parse(b.closedAt!))
  let running = 0
  return closed.map(p => {
    running += p.realisedPnl ?? 0
    return {
      date: new Date(p.closedAt!).toLocaleDateString('en-IN', { day: '2-digit', month: 'short' }),
      cumPnl: parseFloat(running.toFixed(2)),
      symbol: p.symbol,
    }
  })
}

export function HistoryPage() {
  const [outcome, setOutcome] = useState<OutcomeFilter>('ALL')
  const [query, setQuery] = useState('')
  const [sort, setSort] = useState<HistorySort>('newest')
  const [openId, setOpenId] = useState<number | null>(null)
  const [columns, setColumnsState] = useState<HistoryColumnKey[]>(() =>
    loadColumnOrder(HISTORY_COLUMNS_STORAGE_KEY, DEFAULT_HISTORY_COLUMNS, DEFAULT_HISTORY_COLUMNS))

  const handleColumnsChange = (keys: string[]) => {
    const next = keys as HistoryColumnKey[]
    setColumnsState(next)
    saveVisibleKeys(HISTORY_COLUMNS_STORAGE_KEY, next)
  }

  const { data: positions = [], isLoading } = useQuery<Position[]>({
    queryKey: ['positions'],
    queryFn: () => api.get('/portfolio/positions').then(r => r.data),
  })

  const rows = useMemo(() => buildHistoryRows(positions, outcome, query, sort), [positions, outcome, query, sort])
  const stats = useMemo(() => historyStats(positions), [positions])
  const bySource = useMemo(() => statsBySource(positions), [positions])
  const chartData = useMemo(() => cumulativePnl(positions), [positions])
  const chart = useChartColors()
  const hasHistory = useMemo(() => buildHistoryRows(positions, 'ALL', '', 'newest').length > 0, [positions])
  const openRow = openId == null ? null : rows.find(r => r.pos.id === openId) ?? null

  return (
    <div className={PAGE}>
      <PageHeader title="History" subtitle="Closed positions and how each trade ended. Click a row for details." />

      <SummaryStrip items={[
        { label: 'Realised P&L', value: fmtSignedInr(stats.realisedPnl), tone: pnlTone(stats.realisedPnl) },
        {
          label: 'Win rate', value: stats.winRate == null ? '–' : `${stats.winRate}%`,
          hint: `${stats.wins} profitable · ${stats.losses} losing`,
        },
        {
          label: 'Avg win / loss',
          value: `${fmtInr(stats.avgWin)} / ${fmtInr(stats.avgLoss == null ? null : Math.abs(stats.avgLoss))}`,
        },
        {
          label: 'Profit factor', value: stats.profitFactor == null ? '–' : stats.profitFactor.toFixed(2),
          hint: 'gross profit ÷ gross loss',
          tone: stats.profitFactor == null ? undefined : stats.profitFactor >= 1 ? 'text-emerald-600' : 'text-red-600',
        },
      ]} />

      {bySource.length > 1 && (
        <section aria-label="Performance by source" className="mt-6 rounded-xl border border-gray-200 bg-surface p-5">
          <h2 className="mb-3 text-sm font-semibold text-gray-950">Performance by source</h2>
          <div className="grid gap-3 sm:grid-cols-3">
            {bySource.map(s => (
              <div key={s.source} className="rounded-lg bg-gray-50 px-3 py-2.5">
                <Badge label={SOURCE_BADGE[s.source].label} variant={SOURCE_BADGE[s.source].variant} />
                <p className={`mt-2 font-mono text-lg font-semibold ${pnlTone(s.realisedPnl)}`}>{fmtSignedInr(s.realisedPnl)}</p>
                <p className="text-xs text-gray-500">
                  {s.trades} trade{s.trades === 1 ? '' : 's'} · {s.winRate == null ? '–' : `${s.winRate}%`} win rate
                </p>
              </div>
            ))}
          </div>
        </section>
      )}

      {chartData.length > 1 && (
        <section aria-label="Cumulative P&L" className="mt-6 rounded-xl border border-gray-200 bg-surface p-5">
          <h2 className="mb-4 text-sm font-semibold text-gray-950">Cumulative P&L</h2>
          <ResponsiveContainer width="100%" height={200}>
            <AreaChart data={chartData} margin={{ top: 4, right: 4, bottom: 0, left: 0 }}>
              <defs>
                <linearGradient id="pnlGrad" x1="0" y1="0" x2="0" y2="1">
                  <stop offset="5%" stopColor={chart.accent} stopOpacity={0.2} />
                  <stop offset="95%" stopColor={chart.accent} stopOpacity={0} />
                </linearGradient>
              </defs>
              <CartesianGrid strokeDasharray="3 3" stroke={chart.grid} />
              <XAxis dataKey="date" tick={{ fontSize: 11, fill: chart.axis }} />
              <YAxis tickFormatter={v => `₹${v}`} tick={{ fontSize: 11, fill: chart.axis }} width={70} />
              <ReferenceLine y={0} stroke={chart.zeroLine} />
              <Tooltip
                formatter={(value) => [fmtSignedInr(Number(value)), 'Cumulative P&L']}
                contentStyle={{ fontSize: 12, borderRadius: 8, border: `1px solid ${chart.tooltipBorder}`, background: chart.tooltipBg }}
              />
              <Area type="monotone" dataKey="cumPnl" stroke={chart.accent} strokeWidth={2}
                fill="url(#pnlGrad)" dot={false} activeDot={{ r: 4 }} />
            </AreaChart>
          </ResponsiveContainer>
        </section>
      )}

      <FilterBar end={<div className="flex items-center gap-2">
        <button type="button" className={BTN_SECONDARY} disabled={rows.length === 0}
                onClick={() => downloadText(`trade-history-${new Date().toISOString().slice(0, 10)}.csv`,
                  historyCsv(rows), 'text/csv;charset=utf-8')}>
          Export CSV
        </button>
        <CustomizePanel label="Customize columns" options={HISTORY_COLUMN_OPTIONS} visibleKeys={columns}
                        onChange={handleColumnsChange} defaultKeys={DEFAULT_HISTORY_COLUMNS} reorderOnly />
      </div>}>
        <SearchInput value={query} onChange={setQuery} />
        <FilterSelect label="Outcome" value={outcome} options={OUTCOME_OPTIONS} onChange={setOutcome} />
        <FilterSelect label="Sort" value={sort} options={SORT_OPTIONS} onChange={setSort} />
      </FilterBar>

      <div className={TABLE_WRAP}>
        {isLoading ? (
          <p className={EMPTY}>Loading…</p>
        ) : !hasHistory ? (
          <p className={EMPTY}>No closed trades yet</p>
        ) : rows.length === 0 ? (
          <p className={EMPTY}>No trades match the filters.</p>
        ) : (
          <table className="min-w-full text-sm">
            <thead className={THEAD}>
              <tr>
                <th className={TH}>Symbol</th>
                {columns.map(key => (
                  <th key={key} className={`${TH} ${NUMERIC.has(key) ? 'text-right' : ''}`}>{HISTORY_COLUMN_LABELS[key]}</th>
                ))}
              </tr>
            </thead>
            <tbody className="divide-y divide-gray-100">
              {rows.map(r => (
                <tr key={r.pos.id} tabIndex={0}
                    className={`${ROW_CLICKABLE} ${r.pos.status === 'CANCELLED' ? 'opacity-60' : ''}`}
                    onClick={() => setOpenId(r.pos.id)}
                    onKeyDown={e => { if (e.key === 'Enter') setOpenId(r.pos.id) }}>
                  <td className={`${TD} font-semibold text-gray-900`}>{r.pos.symbol}</td>
                  {columns.map(key => (
                    <td key={key} className={`${TD} ${NUMERIC.has(key) ? 'text-right' : ''}`}>{COLUMN_CELLS[key](r)}</td>
                  ))}
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>

      {openRow && <HistoryDrawer row={openRow} onClose={() => setOpenId(null)} />}
    </div>
  )
}
