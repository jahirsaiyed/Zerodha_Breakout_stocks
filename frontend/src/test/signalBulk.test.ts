import { describe, it, expect } from 'vitest'
import { actionableRows, bulkNotice, unselectableReason } from '../lib/signalBulk'
import type { Signal } from '../lib/types'
import type { SignalRow } from '../lib/signals'

const sig = (id: number, status: Signal['status'] = 'ACTIVE'): Signal => ({
  id, symbol: `S${id}`, entryPrice: 100, stopLoss: 90, target: 120, riskRewardRatio: 2,
  source: 'MANUAL', sourceRef: null, status, closingBasis: 'DAILY', notes: null,
  addedAt: '2026-12-01T00:00:00Z', updatedAt: '2026-12-01T00:00:00Z',
})
const row = (s: Signal) => ({ sig: s, quote: undefined, upside: null }) as unknown as SignalRow

describe('unselectableReason', () => {
  it('allows an active signal with no position', () => {
    expect(unselectableReason(sig(1), false)).toBeNull()
  })
  it('blocks inactive signals and ones already ordered', () => {
    expect(unselectableReason(sig(1, 'CANCELLED'), false)).toMatch(/active/)
    expect(unselectableReason(sig(1), true)).toMatch(/ordered/i)
  })
  it('blocks a signal the user already traded and closed', () => {
    expect(unselectableReason(sig(1), false, true)).toMatch(/closed/i)
  })
})

describe('actionableRows', () => {
  it('keeps selected, selectable rows in screen order', () => {
    const rows = [row(sig(3)), row(sig(1)), row(sig(2, 'EXPIRED')), row(sig(4))]
    const result = actionableRows(rows, new Set([1, 2, 3, 4]), new Set([4]))
    expect(result.map(r => r.sig.id)).toEqual([3, 1])
  })
  it('drops rows the user already traded and closed', () => {
    const rows = [row(sig(1)), row(sig(2))]
    expect(actionableRows(rows, new Set([1, 2]), new Set(), new Set([2])).map(r => r.sig.id)).toEqual([1])
  })
})

describe('bulkNotice', () => {
  const ok = { signalId: 1, symbol: 'TCS', ok: true, error: null }
  const bad = { signalId: 2, symbol: null, ok: false, error: 'nope' }

  it('is a success when everything worked', () => {
    expect(bulkNotice({ kind: 'trade' }, [ok])).toEqual({ kind: 'ok', title: 'Placed 1 order', lines: [] })
  })
  it('warns on partial failure and names a symbol-less failure by id', () => {
    const n = bulkNotice({ kind: 'cancel' }, [ok, bad])
    expect(n.kind).toBe('warn')
    expect(n.title).toBe('Cancelled 1 signal, 1 failed')
    expect(n.lines).toEqual(['#2: nope'])
  })
  it('is an error when nothing worked and mentions the basis', () => {
    const n = bulkNotice({ kind: 'basis', basis: 'HOURLY' }, [bad])
    expect(n.kind).toBe('error')
    expect(n.title).toBe('Updated 0 signals to HOURLY SL basis, 1 failed')
  })
})
