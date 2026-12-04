import { describe, it, expect } from 'vitest'
import {
  diffFromEntryPct, diffTone, filterAndSort, medianRiskReward, metrics, parseExportFile, timeframes, unaddableReason,
} from '../lib/instagram'
import { igTrade } from './instagramFixtures'

describe('metrics', () => {
  it('uses the final target for R:R and upside', () => {
    expect(metrics(igTrade())).toEqual({ target: 130, rr: 3, upside: 30 })
  })

  it('prefers the chart’s printed move % for upside', () => {
    expect(metrics(igTrade({ potentialMovePct: 12.5 })).upside).toBe(12.5)
  })

  it('returns nulls when levels are missing', () => {
    expect(metrics(igTrade({ stopLoss: null, targets: [] }))).toEqual({ target: null, rr: null, upside: null })
  })
})

describe('unaddableReason', () => {
  it('is null for a complete long setup', () => {
    expect(unaddableReason(igTrade())).toBeNull()
  })

  it.each([
    [{ signalId: 4, signalStatus: 'ACTIVE' as const }, 'Already in signals'],
    [{ entryLevel: null }, 'No entry level'],
    [{ stopLoss: null }, 'No stop loss'],
    [{ targets: [] }, 'No target'],
    [{ stopLoss: 105 }, 'Stop is not below entry (long signals only)'],
    [{ targets: [95] }, 'Target is not above entry'],
  ])('explains %o', (overrides, reason) => {
    expect(unaddableReason(igTrade(overrides))).toBe(reason)
  })

  it('allows re-adding when the earlier signal was cancelled', () => {
    expect(unaddableReason(igTrade({ signalId: 4, signalStatus: 'CANCELLED' }))).toBeNull()
  })
})

describe('filterAndSort', () => {
  const trades = [
    igTrade({ id: 1, symbol: 'TCS', chartDate: '2026-12-01', timeframe: 'W', targets: [200] }),
    igTrade({ id: 2, symbol: 'INFY', chartDate: '2026-12-03', notes: 'cup and handle' }),
  ]

  it('sorts newest first by default', () => {
    expect(filterAndSort(trades, '', '', 'date').map(r => r.t.id)).toEqual([2, 1])
  })

  it('filters by symbol or note text and by timeframe', () => {
    expect(filterAndSort(trades, 'handle', '', 'date').map(r => r.t.id)).toEqual([2])
    expect(filterAndSort(trades, '', 'W', 'date').map(r => r.t.id)).toEqual([1])
  })

  it('sorts by best R:R and by symbol', () => {
    expect(filterAndSort(trades, '', '', 'rr').map(r => r.t.id)).toEqual([1, 2])
    expect(filterAndSort(trades, '', '', 'symbol').map(r => r.t.symbol)).toEqual(['INFY', 'TCS'])
  })
})

describe('summary helpers', () => {
  it('computes the median R:R and distinct timeframes', () => {
    const trades = [igTrade({ targets: [110] }), igTrade({ targets: [130] }), igTrade({ targets: [150], timeframe: 'W' })]
    expect(medianRiskReward(trades)).toBe(3)
    expect(medianRiskReward([])).toBeNull()
    expect(timeframes(trades)).toEqual(['D', 'W'])
  })
})

describe('diffFromEntryPct', () => {
  it('is the % above or below entry', () => {
    expect(diffFromEntryPct(110, 100)).toBeCloseTo(10)
    expect(diffFromEntryPct(95, 100)).toBeCloseTo(-5)
  })

  it('is null without a price or entry', () => {
    expect(diffFromEntryPct(undefined, 100)).toBeNull()
    expect(diffFromEntryPct(110, null)).toBeNull()
  })

  it('colours below entry red, near entry amber and past 5% green', () => {
    expect(diffTone(-1)).toContain('red')
    expect(diffTone(2)).toContain('amber')
    expect(diffTone(8)).toContain('emerald')
  })
})

describe('parseExportFile', () => {
  it('accepts a Breakout Desk export', () => {
    expect(parseExportFile('{"format":"breakout-desk-trades","version":1,"trades":[]}')).toMatchObject({ version: 1 })
  })

  it('rejects invalid JSON and other files with a readable message', () => {
    expect(() => parseExportFile('nope')).toThrow('not valid JSON')
    expect(() => parseExportFile('{"trades":[]}')).toThrow('Not a Breakout Desk export')
  })
})
