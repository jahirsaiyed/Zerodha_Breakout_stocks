import type { InstagramTrade } from '../lib/types'

export function igTrade(overrides: Partial<InstagramTrade> = {}): InstagramTrade {
  return {
    id: 1, symbol: 'FORTIS', timeframe: 'D', chartDate: '2026-12-03', direction: 'long',
    entryLevel: 100, stopLoss: 90, stopLossNote: 'DCB', targets: [110, 130], potentialMovePct: null,
    notes: null, postShortcode: 'ABC', postUrl: 'https://www.instagram.com/p/ABC/',
    postDateUtc: '2026-12-03T04:00:00+00:00', imageIndex: 0, caption: null,
    signalId: null, signalStatus: null, importedAt: '2026-12-04T10:00:00', updatedAt: '2026-12-04T10:00:00',
    ...overrides,
  }
}
