import { useState } from 'react'
import type { ReactNode } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link } from 'react-router-dom'
import api from '../lib/api'
import type { LivePosition, Order, Position, UserConfig } from '../lib/types'
import { winRateOf } from '../lib/history'
import { attentionItems } from '../lib/attention'
import { AttentionPanel } from '../components/dashboard/AttentionPanel'
import { Badge, statusVariant, statusLabel } from '../components/Badge'
import { CustomizePanel } from '../components/CustomizePanel'
import { useAuth } from '../contexts/AuthContext'
import { PageHeader } from '../components/ui/PageHeader'
import { SummaryStrip } from '../components/ui/SummaryStrip'
import { RiskLadder } from '../components/ui/RiskLadder'
import { EMPTY, LEVEL_TONE, PAGE, TD, TH, THEAD } from '../components/ui/styles'
import { fmtInr, fmtSignedInr, pnlTone, returnPct } from '../lib/money'
import { fmtLevel, fmtSignedPct } from '../lib/levels'
import {
  DEFAULT_POSITION_COLUMNS,
  DEFAULT_STAT_CARDS,
  POSITION_COLUMNS_STORAGE_KEY,
  POSITION_COLUMN_LABELS,
  STAT_CARDS_STORAGE_KEY,
  STAT_CARD_LABELS,
  loadVisibleKeys,
  saveVisibleKeys,
  type PositionColumnKey,
  type StatCardKey,
} from '../lib/dashboardPrefs'

/** Rows shown on the dashboard; the Positions page lists the rest. */
const MAX_ROWS = 8
const NUMERIC_COLUMNS = new Set<PositionColumnKey>(['qty', 'avgEntry', 'ltp', 'invested', 'unrealisedPnl', 'sl', 'target'])

const STAT_CARD_OPTIONS = DEFAULT_STAT_CARDS.map(key => ({ key, label: STAT_CARD_LABELS[key] }))
const POSITION_COLUMN_OPTIONS = DEFAULT_POSITION_COLUMNS.map(key => ({ key, label: POSITION_COLUMN_LABELS[key] }))

export function DashboardPage() {
  const { user } = useAuth()

  const [visibleStatCards, setVisibleStatCards] = useState<StatCardKey[]>(() =>
    loadVisibleKeys(STAT_CARDS_STORAGE_KEY, DEFAULT_STAT_CARDS, DEFAULT_STAT_CARDS))
  const [visibleColumns, setVisibleColumns] = useState<PositionColumnKey[]>(() =>
    loadVisibleKeys(POSITION_COLUMNS_STORAGE_KEY, DEFAULT_POSITION_COLUMNS, DEFAULT_POSITION_COLUMNS))

  const handleStatCardsChange = (keys: string[]) => {
    const next = keys as StatCardKey[]
    setVisibleStatCards(next)
    saveVisibleKeys(STAT_CARDS_STORAGE_KEY, next)
  }
  const handleColumnsChange = (keys: string[]) => {
    const next = keys as PositionColumnKey[]
    setVisibleColumns(next)
    saveVisibleKeys(POSITION_COLUMNS_STORAGE_KEY, next)
  }

  const { data: positions = [] } = useQuery<Position[]>({
    queryKey: ['positions'],
    queryFn: () => api.get('/portfolio/positions').then(r => r.data),
  })

  const { data: live = [] } = useQuery<LivePosition[]>({
    queryKey: ['positions-live'],
    queryFn: () => api.get('/portfolio/positions/live').then(r => r.data),
    refetchInterval: 30_000,
  })

  const { data: config } = useQuery<UserConfig>({
    queryKey: ['config'],
    queryFn: () => api.get('/users/me/config').then(r => r.data.data),
  })

  const { data: orders = [] } = useQuery<Order[]>({
    queryKey: ['orders'],
    queryFn: () => api.get('/portfolio/orders').then(r => r.data),
    refetchInterval: 60_000,
  })

  const liveMap = new Map(live.map(p => [p.id, p]))
  const attention = attentionItems({ positions, live, orders, config })

  const active  = positions.filter(p => p.status === 'ACTIVE')
  const pending = positions.filter(p => p.status === 'PENDING_ENTRY')
  const closed  = positions.filter(p => ['CLOSED_TARGET','CLOSED_SL','CLOSED_MANUAL'].includes(p.status))
  const totalPnl = closed.reduce((sum, p) => sum + (p.realisedPnl ?? 0), 0)
  const { wins, trades, winRate } = winRateOf(positions)

  const totalUnrealised = live.reduce((sum, p) => sum + (p.unrealisedPnl ?? 0), 0)

  const statCardContent: Record<StatCardKey, { value: string; hint?: string; tone?: string }> = {
    active: { value: String(active.length), hint: 'in market' },
    pending: { value: String(pending.length), hint: 'awaiting fill' },
    realisedPnl: { value: fmtSignedInr(totalPnl), tone: pnlTone(totalPnl), hint: `${closed.length} closed trades` },
    winRate: { value: winRate == null ? '–' : `${winRate}%`, hint: `${wins} of ${trades} trades profitable` },
    unrealisedPnl: {
      value: fmtSignedInr(totalUnrealised), tone: pnlTone(totalUnrealised),
      hint: `${live.length} live position${live.length === 1 ? '' : 's'}`,
    },
  }

  const dash = <span className="text-gray-300">—</span>
  const level = (v: number | null | undefined, tone: string) =>
    v == null ? dash : <span className={`font-mono ${tone}`}>{fmtLevel(v)}</span>
  const invested = (pos: Position) => pos.avgEntryPrice != null ? pos.avgEntryPrice * pos.quantity : null

  const positionColumnCells: Record<PositionColumnKey, (pos: Position, livePos: LivePosition | undefined) => ReactNode> = {
    qty: pos => <span className="font-mono">{pos.quantity}</span>,
    avgEntry: pos => level(pos.avgEntryPrice, LEVEL_TONE.entry),
    ltp: (_pos, livePos) => livePos?.ltp != null
      ? <span className="font-mono font-medium text-gray-900">{fmtInr(livePos.ltp)}</span>
      : dash,
    invested: pos => <span className="font-mono">{fmtInr(invested(pos))}</span>,
    unrealisedPnl: (pos, livePos) => {
      const pnl = livePos?.unrealisedPnl ?? null
      const pct = returnPct(pnl, invested(pos))
      return (
        <span className={`font-mono font-medium ${pnlTone(pnl)}`}>
          {fmtSignedInr(pnl)}{pct != null && <span className="ml-1 text-xs opacity-80">({fmtSignedPct(pct)})</span>}
        </span>
      )
    },
    sl: pos => level(pos.breakevenSl ?? pos.signalStopLoss, pos.breakevenSl != null ? 'text-amber-600' : LEVEL_TONE.stop),
    target: pos => level(pos.signalTarget, LEVEL_TONE.target),
    status: pos => <Badge label={statusLabel(pos.status)} variant={statusVariant(pos.status)} />,
  }

  return (
    <div className={PAGE}>
      <PageHeader
        title="Dashboard"
        subtitle={`Welcome back, ${user?.name ?? ''}`}
        actions={
          <>
            <span className="text-xs text-gray-500">Zerodha</span>
            <Badge
              label={config?.zerodhaConnected ? 'Connected' : 'Not connected'}
              variant={config?.zerodhaConnected ? 'green' : 'gray'}
            />
            {!config?.zerodhaConnected && (
              <a href="/api/zerodha/login" className="text-xs font-medium text-accent-600 hover:text-accent-700">
                Reconnect →
              </a>
            )}
          </>
        }
      />

      <div className="mt-4 flex justify-end">
        <CustomizePanel
          label="Customize stat cards"
          options={STAT_CARD_OPTIONS}
          visibleKeys={visibleStatCards}
          onChange={handleStatCardsChange}
          defaultKeys={DEFAULT_STAT_CARDS}
        />
      </div>
      {visibleStatCards.length === 0 ? (
        <div className="mt-2 rounded-xl border border-dashed border-gray-200 p-5 text-center text-sm text-gray-400">
          No stat cards selected. Use Customize to show some.
        </div>
      ) : (
        <SummaryStrip items={visibleStatCards.map(key => ({ label: STAT_CARD_LABELS[key], ...statCardContent[key] }))} />
      )}

      <AttentionPanel items={attention} />

      <section aria-label="Active positions" className="mt-8">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <h2 className="text-sm font-semibold text-gray-950">Active Positions</h2>
          <div className="flex items-center gap-4">
            <CustomizePanel
              label="Customize columns"
              options={POSITION_COLUMN_OPTIONS}
              visibleKeys={visibleColumns}
              onChange={handleColumnsChange}
              defaultKeys={DEFAULT_POSITION_COLUMNS}
            />
            <Link to="/positions" className="text-xs font-medium text-accent-600 hover:text-accent-700">View all →</Link>
          </div>
        </div>

        <div className="mt-3 overflow-auto rounded-xl border border-gray-200 bg-surface">
          {active.length === 0 ? (
            <p className={EMPTY}>
              No active positions. <Link to="/signals" className="text-accent-600 hover:underline">Add a signal</Link> to get started.
            </p>
          ) : (
            <table className="min-w-full text-sm">
              <thead className={THEAD}>
                <tr>
                  <th className={TH}>Symbol</th>
                  {visibleColumns.map(key => (
                    <th key={key} className={`${TH} ${NUMERIC_COLUMNS.has(key) ? 'text-right' : ''}`}>
                      {POSITION_COLUMN_LABELS[key]}
                    </th>
                  ))}
                </tr>
              </thead>
              <tbody className="divide-y divide-gray-100">
                {active.slice(0, MAX_ROWS).map(pos => {
                  const livePos = liveMap.get(pos.id)
                  return (
                    <tr key={pos.id} className="hover:bg-gray-50/60">
                      <td className={TD}>
                        <span className="font-semibold text-gray-900">{pos.symbol}</span>
                        <div className="mt-1">
                          <RiskLadder stop={pos.breakevenSl ?? pos.signalStopLoss} entry={pos.avgEntryPrice}
                                      target={pos.signalTarget} mark={livePos?.ltp ?? null} />
                        </div>
                      </td>
                      {visibleColumns.map(key => (
                        <td key={key} className={`${TD} ${NUMERIC_COLUMNS.has(key) ? 'text-right' : ''}`}>
                          {positionColumnCells[key](pos, livePos)}
                        </td>
                      ))}
                    </tr>
                  )
                })}
              </tbody>
            </table>
          )}
        </div>
        {active.length > MAX_ROWS && (
          <p className="mt-2 text-xs text-gray-400">
            Showing {MAX_ROWS} of {active.length}.{' '}
            <Link to="/positions" className="text-accent-600 hover:underline">See all positions</Link>
          </p>
        )}
      </section>
    </div>
  )
}
