// Derived numbers, filtering and sorting for the Positions page.
import type { LivePosition, Position } from './types'
import { returnPct } from './money'

export type PositionSort = 'pnl' | 'pnlPct' | 'nearStop' | 'symbol' | 'newest'

/** A position joined with its live price and the numbers the table and drawer show. */
export interface PositionRow {
  pos: Position
  live: LivePosition | undefined
  ltp: number | null
  /** Money in the position at the average entry price. */
  invested: number | null
  unrealisedPnl: number | null
  unrealisedPct: number | null
  /** The stop in force: the breakeven stop once moved, else the signal's stop. */
  stop: number | null
  /** % the price can fall before hitting the stop (negative once below it). */
  toStopPct: number | null
  /** % the price still has to rise to reach the target. */
  toTargetPct: number | null
  /** Money lost if the stop is hit from the entry price; 0 once the stop is at or above entry. */
  riskToStop: number | null
}

export function effectiveStop(pos: Position): number | null {
  return pos.breakevenSl ?? pos.signalStopLoss
}

function pctFrom(from: number | null, to: number | null): number | null {
  return from == null || to == null || from <= 0 ? null : ((to - from) / from) * 100
}

export function toRow(pos: Position, live: LivePosition | undefined): PositionRow {
  const ltp = live?.ltp ?? null
  const invested = pos.avgEntryPrice == null ? null : pos.avgEntryPrice * pos.quantity
  const unrealisedPnl = live?.unrealisedPnl ?? null
  const stop = effectiveStop(pos)
  const toStop = pctFrom(ltp, stop)
  return {
    pos, live, ltp, invested, unrealisedPnl,
    unrealisedPct: returnPct(unrealisedPnl, invested),
    stop,
    toStopPct: toStop == null ? null : -toStop,
    toTargetPct: pctFrom(ltp, pos.signalTarget),
    riskToStop: pos.avgEntryPrice == null || stop == null
      ? null
      : Math.max(0, (pos.avgEntryPrice - stop) * pos.quantity),
  }
}

/** Unknown values sort last, whichever way the sort runs. */
function byNumber(a: number | null, b: number | null, desc: boolean): number {
  if (a == null && b == null) return 0
  if (a == null) return 1
  if (b == null) return -1
  return desc ? b - a : a - b
}

const COMPARE: Record<PositionSort, (a: PositionRow, b: PositionRow) => number> = {
  pnl: (a, b) => byNumber(a.unrealisedPnl, b.unrealisedPnl, true),
  pnlPct: (a, b) => byNumber(a.unrealisedPct, b.unrealisedPct, true),
  nearStop: (a, b) => byNumber(a.toStopPct, b.toStopPct, false),
  symbol: (a, b) => a.pos.symbol.localeCompare(b.pos.symbol),
  newest: (a, b) => (b.pos.openedAt ?? '').localeCompare(a.pos.openedAt ?? ''),
}

export function buildRows(
  positions: Position[], live: Map<number, LivePosition>, query: string, sort: PositionSort,
): PositionRow[] {
  const q = query.trim().toUpperCase()
  return positions
    .filter(p => !q || p.symbol.toUpperCase().includes(q))
    .map(p => toRow(p, live.get(p.id)))
    .sort(COMPARE[sort])
}

export interface ActiveSummary {
  count: number
  invested: number
  unrealisedPnl: number
  unrealisedPct: number | null
  riskToStop: number
  /** Positions whose price is within NEAR_STOP_PCT of the stop (or already below it). */
  nearStop: number
}

export const NEAR_STOP_PCT = 2

export function summarizeActive(rows: PositionRow[]): ActiveSummary {
  const sum = (pick: (r: PositionRow) => number | null) => rows.reduce((s, r) => s + (pick(r) ?? 0), 0)
  const invested = sum(r => r.invested)
  const unrealisedPnl = sum(r => r.unrealisedPnl)
  return {
    count: rows.length,
    invested,
    unrealisedPnl,
    unrealisedPct: returnPct(unrealisedPnl, invested),
    riskToStop: sum(r => r.riskToStop),
    nearStop: rows.filter(r => r.toStopPct != null && r.toStopPct <= NEAR_STOP_PCT).length,
  }
}

/** Red once at or below the stop, amber when close to it. */
export function toStopTone(pct: number | null): string {
  if (pct == null) return 'text-gray-400'
  if (pct <= 0) return 'bg-red-50 text-red-600'
  if (pct <= NEAR_STOP_PCT) return 'bg-amber-50 text-amber-700'
  return 'text-gray-600'
}
