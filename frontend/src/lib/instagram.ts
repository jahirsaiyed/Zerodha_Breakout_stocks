// Helpers for the Instagram tab. Metrics match Breakout Desk's table (final target, R:R, upside %).
import type { InstagramTrade } from './types'

export const EXPORT_FORMAT = 'breakout-desk-trades'
export const MAX_IMPORT_BYTES = 10 * 1024 * 1024

export type InstagramSort = 'date' | 'rr' | 'upside' | 'symbol'

export interface TradeMetrics {
  target: number | null
  rr: number | null
  upside: number | null
}

export function metrics(t: InstagramTrade): TradeMetrics {
  const target = t.targets.length ? Math.max(...t.targets) : null
  const e = t.entryLevel
  const s = t.stopLoss
  const risk = e != null && s != null ? Math.abs(e - s) : null
  const reward = e != null && target != null ? Math.abs(target - e) : null
  const rr = risk && reward != null ? reward / risk : null
  const upside = t.potentialMovePct ?? (e && target != null ? ((target - e) / e) * 100 : null)
  return { target, rr, upside }
}

/** Already an ACTIVE signal: selecting it again would only produce an error. */
export function isInSignals(t: InstagramTrade): boolean {
  return t.signalId != null && t.signalStatus === 'ACTIVE'
}

/** Why a setup cannot become a signal, or null when it can. */
export function unaddableReason(t: InstagramTrade): string | null {
  if (isInSignals(t)) return 'Already in signals'
  if (t.entryLevel == null) return 'No entry level'
  if (t.stopLoss == null) return 'No stop loss'
  if (!t.targets.length) return 'No target'
  if (t.stopLoss >= t.entryLevel) return 'Stop is not below entry (long signals only)'
  if (Math.max(...t.targets) <= t.entryLevel) return 'Target is not above entry'
  return null
}

export function tradeDate(t: InstagramTrade): string {
  return t.chartDate || (t.postDateUtc || '').slice(0, 10)
}

export interface Row {
  t: InstagramTrade
  m: TradeMetrics
}

export function filterAndSort(
  trades: InstagramTrade[],
  query: string,
  timeframe: string,
  sort: InstagramSort,
): Row[] {
  const q = query.trim().toLowerCase()
  const rows = trades
    .map(t => ({ t, m: metrics(t) }))
    .filter(({ t }) => (!timeframe || t.timeframe === timeframe)
      && (!q || `${t.symbol} ${t.notes ?? ''}`.toLowerCase().includes(q)))
  if (sort === 'symbol') return rows.sort((a, b) => a.t.symbol.localeCompare(b.t.symbol))
  const key: (r: Row) => string | number = {
    date: (r: Row) => tradeDate(r.t),
    rr: (r: Row) => r.m.rr ?? -1,
    upside: (r: Row) => r.m.upside ?? -1e9,
  }[sort]
  return rows.sort((a, b) => (key(a) < key(b) ? 1 : key(a) > key(b) ? -1 : 0))
}

export function medianRiskReward(trades: InstagramTrade[]): number | null {
  const rrs = trades.map(t => metrics(t).rr).filter((v): v is number => v != null).sort((a, b) => a - b)
  return rrs.length ? rrs[Math.floor(rrs.length / 2)] : null
}

export function timeframes(trades: InstagramTrade[]): string[] {
  return [...new Set(trades.map(t => t.timeframe).filter((v): v is string => !!v))].sort()
}

/** Parses a Breakout Desk export, throwing a user-facing message for anything else. */
export function parseExportFile(text: string): unknown {
  let data: unknown
  try {
    data = JSON.parse(text)
  } catch {
    throw new Error('That file is not valid JSON.')
  }
  const obj = data as { format?: unknown; trades?: unknown } | null
  if (!obj || typeof obj !== 'object' || obj.format !== EXPORT_FORMAT || !Array.isArray(obj.trades)) {
    throw new Error('Not a Breakout Desk export. Use "Export JSON" in Breakout Desk.')
  }
  return data
}

/** % the current price is above (+) or below (-) the entry level. */
export function diffFromEntryPct(ltp: number | null | undefined, entry: number | null): number | null {
  if (ltp == null || entry == null || entry <= 0) return null
  return ((ltp - entry) / entry) * 100
}

/** Same colours as the Signals page's "vs Entry": below entry red, within 5% amber, beyond green. */
export function diffTone(diff: number | null): string {
  if (diff === null) return 'text-gray-400'
  if (diff < 0) return 'bg-red-50 text-red-600'
  if (diff < 5) return 'bg-amber-50 text-amber-700'
  return 'bg-emerald-50 text-emerald-700'
}

export function fmtLevel(n: number | null): string {
  return n == null ? '–' : n.toLocaleString('en-IN', { maximumFractionDigits: 2 })
}
