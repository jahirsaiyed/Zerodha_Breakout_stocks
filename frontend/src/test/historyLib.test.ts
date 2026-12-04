import { describe, it, expect } from 'vitest'
import type { Position } from '../lib/types'
import { buildHistoryRows, historyCsv, historyStats, rMultiple, statsBySource, toHistoryRow, winRateOf } from '../lib/history'
import { fmtInr, fmtSignedInr, pnlTone, returnPct } from '../lib/money'

function closed(overrides: Partial<Position>): Position {
  return {
    id: 1, symbol: 'RELIANCE', quantity: 10, avgEntryPrice: 100, entryOrderId: null, gttOrderId: null,
    status: 'CLOSED_TARGET', entrySource: 'AUTO', openedAt: '2026-11-01T04:00:00Z', closedAt: '2026-11-04T09:00:00Z',
    realisedPnl: 200, signalId: 1, signalEntryPrice: 100, signalStopLoss: 90, signalTarget: 120, breakevenSl: null,
    ...overrides,
  }
}

const TRADES = [
  closed({ id: 1, symbol: 'TCS', realisedPnl: 300, closedAt: '2026-11-04T09:00:00Z' }),
  closed({ id: 2, symbol: 'INFY', status: 'CLOSED_SL', realisedPnl: -100, closedAt: '2026-11-06T09:00:00Z' }),
  closed({ id: 3, symbol: 'ABB', status: 'CLOSED_MANUAL', realisedPnl: -50, closedAt: '2026-11-05T09:00:00Z' }),
  closed({ id: 4, symbol: 'HAL', status: 'CANCELLED', realisedPnl: null, closedAt: '2026-11-07T09:00:00Z' }),
  closed({ id: 5, symbol: 'BEL', status: 'ACTIVE', closedAt: null }),
]

describe('toHistoryRow', () => {
  it('computes the return on money invested and whole days held', () => {
    const row = toHistoryRow(closed({}))
    expect(row.returnPct).toBeCloseTo(20)
    expect(row.heldDays).toBe(3)
  })
})

describe('buildHistoryRows', () => {
  const ids = (...args: Parameters<typeof buildHistoryRows> extends [unknown, ...infer R] ? R : never) =>
    buildHistoryRows(TRADES, ...args).map(r => r.pos.id)

  it('lists only finished trades, newest first by default', () => {
    expect(ids('ALL', '', 'newest')).toEqual([4, 2, 3, 1])
  })

  it('filters by outcome and symbol, and sorts by P&L', () => {
    expect(ids('CLOSED_SL', '', 'newest')).toEqual([2])
    expect(ids('ALL', 'tc', 'newest')).toEqual([1])
    expect(ids('ALL', '', 'best')).toEqual([1, 3, 2, 4])
    expect(ids('ALL', '', 'worst')).toEqual([2, 3, 1, 4])
  })
})

describe('historyStats', () => {
  it('summarises realised P&L, win rate, average win/loss and profit factor', () => {
    expect(historyStats(TRADES)).toEqual({
      realisedPnl: 150, wins: 1, losses: 2, winRate: 33, avgWin: 300, avgLoss: -75, profitFactor: 2,
    })
  })

  it('counts a win by P&L, includes manual exits, and skips trades with no known P&L', () => {
    const trades = [
      closed({ id: 1, status: 'CLOSED_MANUAL', realisedPnl: 40 }),
      closed({ id: 2, status: 'CLOSED_SL', realisedPnl: -10 }),
      closed({ id: 3, status: 'CLOSED_MANUAL', realisedPnl: null }),
      closed({ id: 4, status: 'CANCELLED', realisedPnl: null }),
    ]
    expect(winRateOf(trades)).toEqual({ wins: 1, trades: 2, winRate: 50 })
    expect(winRateOf([]).winRate).toBeNull()
  })

  it('handles no closed trades', () => {
    expect(historyStats([])).toEqual({
      realisedPnl: 0, wins: 0, losses: 0, winRate: null, avgWin: null, avgLoss: null, profitFactor: null,
    })
  })
})

describe('rMultiple', () => {
  it('measures the result in units of the planned risk', () => {
    expect(rMultiple(closed({ exitPrice: 120 }))).toBe(2)   // (120-100)/(100-90)
    expect(rMultiple(closed({ exitPrice: 95 }))).toBe(-0.5)
    expect(rMultiple(closed({ exitPrice: null }))).toBeNull()
    expect(rMultiple(closed({ exitPrice: 120, signalStopLoss: 100 }))).toBeNull()
  })
})

describe('statsBySource', () => {
  it('groups closed trades by signal source, treating unknown as manual', () => {
    const trades = [
      closed({ id: 1, signalSource: 'GOOGLE_SHEET', realisedPnl: 300 }),
      closed({ id: 2, signalSource: 'GOOGLE_SHEET', realisedPnl: -100 }),
      closed({ id: 3, signalSource: 'INSTAGRAM', realisedPnl: 50 }),
      closed({ id: 4, signalSource: null, realisedPnl: -20 }),
      closed({ id: 5, signalSource: 'INSTAGRAM', status: 'CANCELLED', realisedPnl: null }),
    ]
    expect(statsBySource(trades)).toEqual([
      { source: 'GOOGLE_SHEET', trades: 2, realisedPnl: 200, winRate: 50 },
      { source: 'INSTAGRAM', trades: 1, realisedPnl: 50, winRate: 100 },
      { source: 'MANUAL', trades: 1, realisedPnl: -20, winRate: 0 },
    ])
  })
})

describe('historyCsv', () => {
  it('writes a header and one line per trade, quoting and defusing risky text', () => {
    const csv = historyCsv([toHistoryRow(closed({ symbol: '=CMD', exitPrice: 120, signalSource: 'INSTAGRAM' }))])
    const [header, line] = csv.split('\n')
    expect(header).toBe('Symbol,Source,Outcome,Qty,Avg entry,Exit,Realised P&L,Return %,R,Held days,Opened,Closed')
    expect(line).toBe("'=CMD,INSTAGRAM,CLOSED_TARGET,10,100,120,200,20,2,3,2026-11-01T04:00:00Z,2026-11-04T09:00:00Z")
  })
})

describe('money helpers', () => {
  it('formats rupees with Indian grouping and signs P&L', () => {
    expect(fmtInr(123456.7)).toBe('₹1,23,456.70')
    expect(fmtInr(null)).toBe('—')
    expect(fmtSignedInr(500)).toBe('+₹500.00')
    expect(fmtSignedInr(-80)).toBe('-₹80.00')
  })

  it('colours gains and losses and computes returns', () => {
    expect(pnlTone(1)).toBe('text-emerald-600')
    expect(pnlTone(-1)).toBe('text-red-600')
    expect(pnlTone(null)).toBe('text-gray-400')
    expect(returnPct(50, 1000)).toBe(5)
    expect(returnPct(50, 0)).toBeNull()
  })
})
