// Formatting and colour helpers for trade levels, shared by the Signals and Instagram tables.

export function fmtLevel(n: number | null | undefined): string {
  return n == null ? '–' : Number(n).toLocaleString('en-IN', { maximumFractionDigits: 2 })
}

/** % the current price is above (+) or below (-) the entry level. */
export function diffFromEntryPct(ltp: number | null | undefined, entry: number | null): number | null {
  if (ltp == null || entry == null || entry <= 0) return null
  return ((ltp - entry) / entry) * 100
}

/** Below entry red, within 5% above amber, beyond green (the Signals page's "vs Entry" colours). */
export function diffTone(diff: number | null): string {
  if (diff === null) return 'text-gray-400'
  if (diff < 0) return 'bg-red-50 text-red-600'
  if (diff < 5) return 'bg-amber-50 text-amber-700'
  return 'bg-emerald-50 text-emerald-700'
}

/** % move from entry to target. */
export function upsidePct(entry: number | null, target: number | null): number | null {
  if (entry == null || target == null || entry <= 0) return null
  return ((target - entry) / entry) * 100
}

/** R:R of 2 or better stands out; the rest is muted. */
export function rrTone(rr: number | null): string {
  return rr != null && rr >= 2 ? 'font-semibold text-emerald-600' : 'text-gray-500'
}

export function median(values: number[]): number | null {
  const sorted = [...values].sort((a, b) => a - b)
  return sorted.length ? sorted[Math.floor(sorted.length / 2)] : null
}

export function fmtSignedPct(n: number): string {
  return `${n >= 0 ? '+' : ''}${n.toFixed(1)}%`
}

/** Reward per unit of risk for a long trade: (target − entry) / (entry − stop). Null when the stop is at or above entry. */
export function riskReward(entry: number | null, stop: number | null, target: number | null): number | null {
  if (entry == null || stop == null || target == null) return null
  const risk = entry - stop
  return risk > 0 ? (target - entry) / risk : null
}
