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
  /** Result in units of planned risk; see {@link rMultiple}. */
  rMultiple: number | null
}

export function toHistoryRow(pos: Position): HistoryRow {
  const cost = pos.avgEntryPrice == null ? null : pos.avgEntryPrice * pos.quantity
  const heldDays = pos.openedAt && pos.closedAt
    ? Math.max(0, Math.floor((Date.parse(pos.closedAt) - Date.parse(pos.openedAt)) / MS_PER_DAY))
    : null
  return { pos, returnPct: returnPct(pos.realisedPnl, cost), heldDays, rMultiple: rMultiple(pos) }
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
  /** Trades that made money. */
  wins: number
  /** Trades that lost money. */
  losses: number
  /** Profitable trades as a % of closed trades with a known P&L — see {@link winRateOf}. */
  winRate: number | null
  avgWin: number | null
  avgLoss: number | null
  /** Total profit from winning trades divided by total loss from losing ones (by P&L sign). */
  profitFactor: number | null
}

const CLOSED_STATUSES: readonly Position['status'][] = ['CLOSED_TARGET', 'CLOSED_SL', 'CLOSED_MANUAL']

/** Positions that were bought and then sold (target, stop or manual exit), with a known P&L. */
export function closedWithPnl(positions: Position[]): (Position & { realisedPnl: number })[] {
  return positions.filter((p): p is Position & { realisedPnl: number } =>
    CLOSED_STATUSES.includes(p.status) && p.realisedPnl != null)
}

/**
 * The one win-rate definition the app uses (Dashboard and History): profitable trades out of
 * closed trades with a known P&L. Manual exits count by their P&L; never-filled orders don't count.
 */
export function winRateOf(positions: Position[]): { wins: number; trades: number; winRate: number | null } {
  const trades = closedWithPnl(positions)
  const wins = trades.filter(p => p.realisedPnl > 0).length
  return { wins, trades: trades.length, winRate: trades.length ? Math.round((wins / trades.length) * 100) : null }
}

export function historyStats(positions: Position[]): HistoryStats {
  const pnls = closedWithPnl(positions).map(p => p.realisedPnl)
  const gains = pnls.filter(n => n > 0)
  const lossesPnl = pnls.filter(n => n < 0)
  const total = (xs: number[]) => xs.reduce((s, n) => s + n, 0)
  const grossLoss = -total(lossesPnl)
  return {
    realisedPnl: total(pnls),
    wins: gains.length,
    losses: lossesPnl.length,
    winRate: winRateOf(positions).winRate,
    avgWin: gains.length ? total(gains) / gains.length : null,
    avgLoss: lossesPnl.length ? total(lossesPnl) / lossesPnl.length : null,
    profitFactor: grossLoss > 0 ? total(gains) / grossLoss : null,
  }
}

export type SourceKey = 'GOOGLE_SHEET' | 'INSTAGRAM' | 'MANUAL'
export const SOURCE_KEYS: readonly SourceKey[] = ['GOOGLE_SHEET', 'INSTAGRAM', 'MANUAL']

export interface SourceStats {
  source: SourceKey
  trades: number
  realisedPnl: number
  winRate: number | null
}

/** Trade count, realised P&L and win rate per signal source, for sources with closed trades. */
export function statsBySource(positions: Position[]): SourceStats[] {
  return SOURCE_KEYS
    .map(source => {
      const own = positions.filter(p => (p.signalSource ?? 'MANUAL') === source)
      const closed = closedWithPnl(own)
      return {
        source,
        trades: closed.length,
        realisedPnl: closed.reduce((s, p) => s + p.realisedPnl, 0),
        winRate: winRateOf(own).winRate,
      }
    })
    .filter(s => s.trades > 0)
}

/**
 * How many units of the planned risk the trade made or lost:
 * (exit − avg entry) ÷ (avg entry − signal stop). Null without an exit price or a positive risk.
 */
export function rMultiple(pos: Position): number | null {
  const { exitPrice, avgEntryPrice, signalStopLoss } = pos
  if (exitPrice == null || avgEntryPrice == null || signalStopLoss == null) return null
  const risk = avgEntryPrice - signalStopLoss
  return risk > 0 ? (exitPrice - avgEntryPrice) / risk : null
}

/** An R multiple for display, e.g. +1.50R. */
export const fmtR = (r: number): string => `${r >= 0 ? '+' : ''}${r.toFixed(2)}R`

const CSV_HEADER = ['Symbol', 'Source', 'Outcome', 'Qty', 'Avg entry', 'Exit', 'Realised P&L', 'Return %', 'R', 'Held days', 'Opened', 'Closed']

function csvCell(v: string | number | null | undefined): string {
  if (v == null) return ''
  const s = String(v)
  // Quote anything with separators, and neutralise leading formula characters for spreadsheets.
  const safe = /^[=+\-@]/.test(s) && typeof v === 'string' ? `'${s}` : s
  return /[",\n]/.test(safe) ? `"${safe.replace(/"/g, '""')}"` : safe
}

/** The given rows as CSV text, one line per trade. */
export function historyCsv(rows: HistoryRow[]): string {
  const round = (n: number | null, d: number) => n == null ? null : Number(n.toFixed(d))
  const lines = rows.map(r => [
    r.pos.symbol, r.pos.signalSource ?? '', r.pos.status, r.pos.quantity,
    r.pos.avgEntryPrice, r.pos.exitPrice, r.pos.realisedPnl,
    round(r.returnPct, 2), round(r.rMultiple, 2), r.heldDays,
    r.pos.openedAt, r.pos.closedAt,
  ].map(csvCell).join(','))
  return [CSV_HEADER.join(','), ...lines].join('\n')
}
