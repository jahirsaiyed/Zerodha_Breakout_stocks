import { describe, it, expect } from 'vitest'
import type { Signal, SignalQuote } from '../lib/types'
import { NO_FILTERS, filterAndSortSignals, summarize } from '../lib/signals'

function sig(overrides: Partial<Signal>): Signal {
  return {
    id: 1, symbol: 'RELIANCE', entryPrice: 100, stopLoss: 90, target: 130, riskRewardRatio: 3,
    source: 'MANUAL', sourceRef: null, status: 'ACTIVE', closingBasis: 'DAILY', notes: null,
    addedAt: '2026-12-01T00:00:00', updatedAt: '2026-12-01T00:00:00',
    ...overrides,
  }
}

const SIGNALS = [
  sig({ id: 1, symbol: 'TCS', riskRewardRatio: 1.5, target: 115, addedAt: '2026-12-01T00:00:00' }),
  sig({ id: 2, symbol: 'INFY', riskRewardRatio: 4, target: 140, source: 'INSTAGRAM', closingBasis: 'WEEKLY',
        notes: 'cup and handle', addedAt: '2026-12-03T00:00:00' }),
  sig({ id: 3, symbol: 'ABB', status: 'CANCELLED', riskRewardRatio: 9, addedAt: '2026-12-04T00:00:00' }),
]

const QUOTES = new Map<number, SignalQuote>([
  [1, { signalId: 1, rank: 2, ltp: 101, diffFromEntryPct: 1 }],
  [2, { signalId: 2, rank: 1, ltp: 92, diffFromEntryPct: -8 }],
])

const ids = (rows: { sig: Signal }[]) => rows.map(r => r.sig.id)

describe('filterAndSortSignals', () => {
  it('ranks by the scoring rank, keeping inactive signals last', () => {
    expect(ids(filterAndSortSignals(SIGNALS, QUOTES, NO_FILTERS, 'rank'))).toEqual([2, 1, 3])
  })

  it('keeps inactive signals last even when they would sort first', () => {
    expect(ids(filterAndSortSignals(SIGNALS, QUOTES, NO_FILTERS, 'rr'))).toEqual([2, 1, 3])
    expect(ids(filterAndSortSignals(SIGNALS, QUOTES, NO_FILTERS, 'date'))).toEqual([2, 1, 3])
  })

  it('sorts by upside, closeness to entry and symbol', () => {
    expect(ids(filterAndSortSignals(SIGNALS, QUOTES, NO_FILTERS, 'upside'))).toEqual([2, 1, 3])
    expect(ids(filterAndSortSignals(SIGNALS, QUOTES, NO_FILTERS, 'nearEntry'))).toEqual([1, 2, 3])
    expect(ids(filterAndSortSignals(SIGNALS, QUOTES, NO_FILTERS, 'symbol'))).toEqual([2, 1, 3])
  })

  it('filters by status, source, SL basis and search text', () => {
    const f = (o: Partial<typeof NO_FILTERS>) => ids(filterAndSortSignals(SIGNALS, QUOTES, { ...NO_FILTERS, ...o }, 'rank'))
    expect(f({ status: 'ACTIVE' })).toEqual([2, 1])
    expect(f({ status: 'INACTIVE' })).toEqual([3])
    expect(f({ source: 'INSTAGRAM' })).toEqual([2])
    expect(f({ basis: 'WEEKLY' })).toEqual([2])
    expect(f({ query: 'handle' })).toEqual([2])
    expect(f({ query: 'tc' })).toEqual([1])
  })

  it('computes upside from entry and target', () => {
    const rows = filterAndSortSignals(SIGNALS, QUOTES, NO_FILTERS, 'rank')
    expect(rows[0].upside).toBeCloseTo(40)
  })
})

describe('summarize', () => {
  it('counts active, ordered and near-entry signals and the median R:R of active ones', () => {
    expect(summarize(SIGNALS, QUOTES, new Set([2, 3]))).toEqual({
      active: 2, ordered: 1, medianRiskReward: 4, nearEntry: 1,
    })
  })

  it('handles no signals', () => {
    expect(summarize([], new Map(), new Set())).toEqual({ active: 0, ordered: 0, medianRiskReward: null, nearEntry: 0 })
  })
})
