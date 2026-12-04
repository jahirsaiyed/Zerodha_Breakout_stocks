// Rupee formatting and P&L colours, shared by every page that shows money.

const INR = { minimumFractionDigits: 2, maximumFractionDigits: 2 }

/** ₹1,23,456.70 (Indian digit grouping), or '—' when unknown. */
export function fmtInr(n: number | null | undefined): string {
  return n == null ? '—' : `₹${n.toLocaleString('en-IN', INR)}`
}

/** +₹1,234.50 / -₹80.00: P&L with its sign always shown. */
export function fmtSignedInr(n: number | null | undefined): string {
  if (n == null) return '—'
  return `${n >= 0 ? '+' : '-'}₹${Math.abs(n).toLocaleString('en-IN', INR)}`
}

/** Green for a gain, red for a loss, grey when unknown. */
export function pnlTone(n: number | null | undefined): string {
  if (n == null) return 'text-gray-400'
  return n >= 0 ? 'text-emerald-600' : 'text-red-600'
}

/** P&L as a % of the money put in, or null when the cost is unknown. */
export function returnPct(pnl: number | null | undefined, cost: number | null | undefined): number | null {
  return pnl == null || !cost ? null : (pnl / cost) * 100
}
