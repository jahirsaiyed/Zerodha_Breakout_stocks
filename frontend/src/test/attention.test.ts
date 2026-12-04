import { describe, it, expect } from 'vitest'
import { attentionItems } from '../lib/attention'
import type { LivePosition, Order, Position, UserConfig } from '../lib/types'

const NOW = new Date(2026, 11, 4, 11, 0) // local time

function pos(overrides: Partial<Position>): Position {
  return {
    id: 1, symbol: 'TCS', quantity: 10, avgEntryPrice: 100, entryOrderId: null, gttOrderId: null,
    status: 'ACTIVE', entrySource: 'AUTO', openedAt: new Date(2026, 11, 1).toISOString(), closedAt: null,
    realisedPnl: null, signalId: 1, signalEntryPrice: 100, signalStopLoss: 90, signalTarget: 130, breakevenSl: null,
    ...overrides,
  }
}

const live = (id: number, ltp: number): LivePosition => ({
  id, symbol: 'X', quantity: 10, avgEntryPrice: 100, signalStopLoss: 90, signalTarget: 130,
  status: 'ACTIVE', ltp, unrealisedPnl: 0, breakevenSl: null,
})

const CONFIG = { zerodhaConnected: true, orderExpiryDays: 3 } as UserConfig

function order(overrides: Partial<Order>): Order {
  return {
    id: 1, symbol: 'INFY', type: 'ENTRY', orderKind: 'LIMIT', quantity: 1, price: 1, status: 'REJECTED',
    zerodhaOrderId: null, positionId: null, placedAt: NOW.toISOString(), updatedAt: NOW.toISOString(), ...overrides,
  }
}

const keys = (input: Parameters<typeof attentionItems>[0]) => attentionItems({ now: NOW, ...input }).map(i => i.key)

describe('attentionItems', () => {
  it('is empty when nothing needs a look', () => {
    expect(keys({ positions: [pos({})], live: [live(1, 120)], orders: [], config: CONFIG })).toEqual([])
  })

  it('flags a lost Zerodha session first', () => {
    expect(keys({ positions: [], live: [], orders: [], config: { ...CONFIG, zerodhaConnected: false } }))
      .toEqual(['session'])
  })

  it('flags positions near or below their stop, closest first', () => {
    const items = attentionItems({
      now: NOW, config: CONFIG, orders: [],
      positions: [pos({ id: 1 }), pos({ id: 2, symbol: 'ABB' })],
      live: [live(1, 91), live(2, 89)],
    })
    expect(items.map(i => [i.key, i.tone])).toEqual([['stop-2', 'red'], ['stop-1', 'amber']])
    expect(items[0].title).toBe('ABB is below its stop')
  })

  it('counts today’s rejections and cancellations with a broker reason, not older ones', () => {
    const items = attentionItems({
      now: NOW, config: CONFIG, positions: [], live: [],
      orders: [
        order({ id: 1 }),
        order({ id: 2, status: 'CANCELLED', statusMessage: 'Margin exceeds', symbol: 'HAL' }),
        order({ id: 3, status: 'CANCELLED' }),
        order({ id: 4, updatedAt: new Date(2026, 11, 2).toISOString() }),
      ],
    })
    expect(items).toHaveLength(1)
    expect(items[0].title).toBe('2 orders rejected today')
    expect(items[0].detail).toBe('INFY, HAL')
  })

  it('warns about pending entries that lapse today or tomorrow', () => {
    const pending = (id: number, day: number) =>
      pos({ id, status: 'PENDING_ENTRY', openedAt: new Date(2026, 11, day, 10).toISOString() })
    const items = attentionItems({
      now: NOW, config: CONFIG, live: [], orders: [],
      positions: [pending(1, 1), pending(2, 2), pending(3, 4)],
    })
    expect(items.map(i => i.title)).toEqual([
      'TCS entry order expires today', 'TCS entry order expires tomorrow',
    ])
  })
})
