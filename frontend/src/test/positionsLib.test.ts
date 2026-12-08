import { describe, it, expect } from 'vitest'
import type { LivePosition, Position } from '../lib/types'
import { buildRows, summarizeActive, toRow, toStopTone } from '../lib/positions'
import { riskReward } from '../lib/levels'

function pos(overrides: Partial<Position>): Position {
  return {
    id: 1, symbol: 'RELIANCE', quantity: 10, avgEntryPrice: 100, entryOrderId: null, gttOrderId: null,
    status: 'ACTIVE', entrySource: 'AUTO', openedAt: '2026-12-01T04:00:00Z', closedAt: null, realisedPnl: null,
    signalId: 1, signalEntryPrice: 100, signalStopLoss: 90, signalTarget: 130, breakevenSl: null,
    ...overrides,
  }
}

function live(id: number, ltp: number | null, unrealisedPnl: number | null): LivePosition {
  return {
    id, symbol: 'X', quantity: 10, avgEntryPrice: 100, signalStopLoss: 90, signalTarget: 130,
    status: 'ACTIVE', ltp, unrealisedPnl, breakevenSl: null,
  }
}

describe('toRow', () => {
  it('derives invested, return, distance to stop and target, and money at risk', () => {
    const row = toRow(pos({}), live(1, 110, 100))
    expect(row.invested).toBe(1000)
    expect(row.unrealisedPct).toBeCloseTo(10)
    expect(row.toStopPct).toBeCloseTo(18.18, 1)   // 110 → 90
    expect(row.toTargetPct).toBeCloseTo(18.18, 1) // 110 → 130
    expect(row.riskToStop).toBe(100)              // (100 - 90) × 10
  })

  it('uses the breakeven stop once set, so no money is at risk', () => {
    const row = toRow(pos({ breakevenSl: 100 }), live(1, 110, 100))
    expect(row.stop).toBe(100)
    expect(row.riskToStop).toBe(0)
  })

  it('shows a negative distance once the price is below the stop', () => {
    expect(toRow(pos({}), live(1, 85, -150)).toStopPct).toBeLessThan(0)
  })

  it('leaves live numbers empty without a live price', () => {
    const row = toRow(pos({}), undefined)
    expect(row.ltp).toBeNull()
    expect(row.toStopPct).toBeNull()
    expect(row.unrealisedPct).toBeNull()
  })
})

describe('buildRows', () => {
  const positions = [
    pos({ id: 1, symbol: 'TCS', openedAt: '2026-12-01T00:00:00Z' }),
    pos({ id: 2, symbol: 'INFY', openedAt: '2026-12-03T00:00:00Z' }),
    pos({ id: 3, symbol: 'ABB', openedAt: '2026-12-02T00:00:00Z' }),
  ]
  const lives = new Map([
    [1, live(1, 120, 200)],
    [2, live(2, 91, -90)],
  ])
  const ids = (sort: Parameters<typeof buildRows>[3], query = '') =>
    buildRows(positions, lives, query, sort).map(r => r.pos.id)

  it('sorts by P&L, closeness to stop, newest and symbol, with unknown values last', () => {
    expect(ids('pnl')).toEqual([1, 2, 3])
    expect(ids('nearStop')).toEqual([2, 1, 3])
    expect(ids('newest')).toEqual([2, 3, 1])
    expect(ids('symbol')).toEqual([3, 2, 1])
  })

  it('filters by symbol text', () => {
    expect(ids('pnl', 'inf')).toEqual([2])
  })
})

describe('summarizeActive', () => {
  it('adds up invested, P&L and risk, and counts positions near their stop', () => {
    const rows = [toRow(pos({ id: 1 }), live(1, 120, 200)), toRow(pos({ id: 2 }), live(2, 91, -90))]
    expect(summarizeActive(rows)).toEqual({
      count: 2, invested: 2000, unrealisedPnl: 110, unrealisedPct: 5.5, riskToStop: 200, nearStop: 1,
    })
  })
})

describe('toStopTone', () => {
  it('is red at or below the stop, amber within 2%, plain otherwise', () => {
    expect(toStopTone(-1)).toContain('red')
    expect(toStopTone(1.5)).toContain('amber')
    expect(toStopTone(10)).toBe('text-gray-600')
  })
})

describe('riskReward', () => {
  it('divides the reward to target by the risk to stop', () => {
    expect(riskReward(100, 90, 130)).toBeCloseTo(3)
  })

  it('is null once the stop is at or above entry, or a level is missing', () => {
    expect(riskReward(100, 100, 130)).toBeNull()
    expect(riskReward(100, 105, 130)).toBeNull()
    expect(riskReward(100, null, 130)).toBeNull()
  })
})
