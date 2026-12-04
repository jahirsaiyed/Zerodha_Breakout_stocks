// Filtering, sorting and summary numbers for the Signals table.
import type { Signal, SignalQuote, SignalSource, StopLossBasis } from './types'
import { median, upsidePct } from './levels'

export type SignalSort = 'rank' | 'date' | 'rr' | 'upside' | 'nearEntry' | 'symbol'
export type StatusFilter = 'ALL' | 'ACTIVE' | 'INACTIVE'

export interface SignalFilters {
  query: string
  status: StatusFilter
  source: SignalSource | ''
  basis: StopLossBasis | ''
}

export const NO_FILTERS: SignalFilters = { query: '', status: 'ALL', source: '', basis: '' }

/** Within this % of entry (either side) counts as "near entry" in the summary. */
export const NEAR_ENTRY_PCT = 5

export interface SignalRow {
  sig: Signal
  quote: SignalQuote | undefined
  upside: number | null
}

const isActive = (s: Signal) => s.status === 'ACTIVE'

function sortKey(sort: Exclude<SignalSort, 'symbol'>): (r: SignalRow) => number | string {
  switch (sort) {
    // Lower rank is better, so negate to share the descending comparator below.
    case 'rank': return r => (r.quote?.rank != null ? -r.quote.rank : -Infinity)
    case 'date': return r => r.sig.addedAt
    case 'rr': return r => Number(r.sig.riskRewardRatio)
    case 'upside': return r => r.upside ?? -Infinity
    case 'nearEntry': return r => (r.quote?.diffFromEntryPct != null ? -Math.abs(r.quote.diffFromEntryPct) : -Infinity)
  }
}

/**
 * Applies the filter bar and sort. Active signals always come before cancelled/expired ones,
 * as before; the chosen sort orders rows within each group.
 */
export function filterAndSortSignals(
  signals: Signal[],
  quotes: Map<number, SignalQuote>,
  filters: SignalFilters,
  sort: SignalSort,
): SignalRow[] {
  const q = filters.query.trim().toLowerCase()
  const rows = signals
    .filter(s => (filters.status === 'ALL' || (filters.status === 'ACTIVE') === isActive(s))
      && (!filters.source || s.source === filters.source)
      && (!filters.basis || s.closingBasis === filters.basis)
      && (!q || `${s.symbol} ${s.notes ?? ''}`.toLowerCase().includes(q)))
    .map(sig => ({ sig, quote: quotes.get(sig.id), upside: upsidePct(Number(sig.entryPrice), Number(sig.target)) }))

  const within = sort === 'symbol'
    ? (a: SignalRow, b: SignalRow) => a.sig.symbol.localeCompare(b.sig.symbol)
    : (a: SignalRow, b: SignalRow) => {
      const key = sortKey(sort)
      const ka = key(a), kb = key(b)
      return ka < kb ? 1 : ka > kb ? -1 : 0
    }
  return rows.sort((a, b) => Number(isActive(b.sig)) - Number(isActive(a.sig)) || within(a, b))
}

export interface SignalSummary {
  active: number
  ordered: number
  medianRiskReward: number | null
  nearEntry: number
}

export function summarize(
  signals: Signal[],
  quotes: Map<number, SignalQuote>,
  orderedSignalIds: ReadonlySet<number>,
): SignalSummary {
  const active = signals.filter(isActive)
  return {
    active: active.length,
    ordered: active.filter(s => orderedSignalIds.has(s.id)).length,
    medianRiskReward: median(active.map(s => Number(s.riskRewardRatio))),
    nearEntry: active.filter(s => {
      const d = quotes.get(s.id)?.diffFromEntryPct
      return d != null && Math.abs(d) <= NEAR_ENTRY_PCT
    }).length,
  }
}
