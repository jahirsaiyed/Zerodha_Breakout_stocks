// Closed-trade rows, filters and statistics for the History page.
import type { Position } from './types'
import { returnPct } from './money'

export type Outcome = 'CLOSED_TARGET' | 'CLOSED_SL' | 'CLOSED_MANUAL' | 'CANCELLED'
export type OutcomeFilter = Outcome | 'ALL'
export type HistorySort = 'newest' | 'oldest' | 'best' | 'worst'

export const OUTCOMES: readonly Outcome[] = ['CLOSED_TARGET', 'CLOSED_SL', 'CLOSED_MANUAL', 'CANCELLED']
const MS_PER_DAY = 86_400_000

export interface HistoryRow {
  pos: Position
  /** Realised P&L as a % of the money put in. */
  returnPct: number | null
  /** Whole days from open to close (0 for an intraday trade). */
  heldDays: number | null
}

export function toHistoryRow(pos: Position): HistoryRow {
  const cost = pos.avgEntryPrice == null ? null : pos.avgEntryPrice * pos.quantity
  const heldDays = pos.openedAt && pos.closedAt
    ? Math.max(0, Math.floor((Date.parse(pos.closedAt) - Date.parse(pos.openedAt)) / MS_PER_DAY))
    : null
  return { pos, returnPct: returnPct(pos.realisedPnl, cost), heldDays }
}

export function isOutcome(p: Position): boolean {
  return (OUTCOMES as readonly string[]).includes(p.status)
}

const COMPARE: Record<HistorySort, (a: HistoryRow, b: HistoryRow) => number> = {
  newest: (a, b) => (b.pos.closedAt ?? '').localeCompare(a.pos.closedAt ?? ''),
  oldest: (a, b) => (a.pos.closedAt ?? '').localeCompare(b.pos.closedAt ?? ''),
  best: (a, b) => (b.pos.realisedPnl ?? -Infinity) - (a.pos.realisedPnl ?? -Infinity),
  worst: (a, b) => (a.pos.realisedPnl ?? Infinity) - (b.pos.realisedPnl ?? Infinity),
}

export function buildHistoryRows(
  positions: Position[], outcome: OutcomeFilter, query: string, sort: HistorySort,
): HistoryRow[] {
  const q = query.trim().toUpperCase()
  return positions
    .filter(p => isOutcome(p) && (outcome === 'ALL' || p.status === outcome))
    .filter(p => !q || p.symbol.toUpperCase().includes(q))
    .map(toHistoryRow)
    .sort(COMPARE[sort])
}

export interface HistoryStats {
  realisedPnl: number
  wins: number
  losses: number
  /** Target hits out of trades that hit target or stop (manual exits are left out). */
  winRate: number | null
  avgWin: number | null
  avgLoss: number | null
  /** Total profit from winning trades divided by total loss from losing ones (by P&L sign). */
  profitFactor: number | null
}

export function historyStats(positions: Position[]): HistoryStats {
  const closed = positions.filter(p => isOutcome(p) && p.status !== 'CANCELLED')
  const pnls = closed.map(p => p.realisedPnl ?? 0)
  const gains = pnls.filter(n => n > 0)
  const lossesPnl = pnls.filter(n => n < 0)
  const wins = closed.filter(p => p.status === 'CLOSED_TARGET').length
  const losses = closed.filter(p => p.status === 'CLOSED_SL').length
  const total = (xs: number[]) => xs.reduce((s, n) => s + n, 0)
  const grossLoss = -total(lossesPnl)
  return {
    realisedPnl: total(pnls),
    wins,
    losses,
    winRate: wins + losses ? Math.round((wins / (wins + losses)) * 100) : null,
    avgWin: gains.length ? total(gains) / gains.length : null,
    avgLoss: lossesPnl.length ? total(lossesPnl) / lossesPnl.length : null,
    profitFactor: grossLoss > 0 ? total(gains) / grossLoss : null,
  }
}
