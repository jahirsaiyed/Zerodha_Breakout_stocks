// Things on the Dashboard that need the user to act: risky positions, orders about to lapse,
// rejections and a missing broker session.
import type { LivePosition, Order, Position, UserConfig } from './types'
import { NEAR_STOP_PCT, toRow } from './positions'

export type AttentionTone = 'red' | 'amber'

export interface AttentionItem {
  key: string
  tone: AttentionTone
  title: string
  detail: string
  /** Page that resolves the item. */
  to: string
}

export interface AttentionInput {
  positions: Position[]
  live: LivePosition[]
  orders: Order[]
  config: UserConfig | undefined
  now?: Date
}

const MS_PER_DAY = 86_400_000

/** Calendar days between two dates' local midnights, matching the backend's expiry count. */
function calendarDaysBetween(from: Date, to: Date): number {
  const a = new Date(from.getFullYear(), from.getMonth(), from.getDate()).getTime()
  const b = new Date(to.getFullYear(), to.getMonth(), to.getDate()).getTime()
  return Math.round((b - a) / MS_PER_DAY)
}

function sameDay(iso: string, now: Date): boolean {
  return calendarDaysBetween(new Date(iso), now) === 0
}

function sessionItem(config: UserConfig | undefined): AttentionItem[] {
  if (!config || config.zerodhaConnected) return []
  return [{
    key: 'session', tone: 'red', title: 'Zerodha session expired',
    detail: 'No orders can be placed or tracked until you reconnect.', to: '/settings',
  }]
}

function nearStopItems(positions: Position[], live: LivePosition[]): AttentionItem[] {
  const liveById = new Map(live.map(l => [l.id, l]))
  return positions
    .filter(p => p.status === 'ACTIVE')
    .map(p => toRow(p, liveById.get(p.id)))
    .filter(r => r.toStopPct != null && r.toStopPct <= NEAR_STOP_PCT)
    .sort((a, b) => (a.toStopPct ?? 0) - (b.toStopPct ?? 0))
    .map(r => {
      const pct = r.toStopPct ?? 0
      return {
        key: `stop-${r.pos.id}`,
        tone: pct <= 0 ? 'red' : 'amber',
        title: pct <= 0 ? `${r.pos.symbol} is below its stop` : `${r.pos.symbol} is near its stop`,
        detail: pct <= 0 ? 'Price has crossed the stop loss.' : `${pct.toFixed(1)}% above the stop loss.`,
        to: '/positions',
      } satisfies AttentionItem
    })
}

function expiringItems(positions: Position[], config: UserConfig | undefined, now: Date): AttentionItem[] {
  if (!config) return []
  return positions
    .filter(p => p.status === 'PENDING_ENTRY' && p.openedAt)
    .map(p => ({ p, left: config.orderExpiryDays - calendarDaysBetween(new Date(p.openedAt!), now) }))
    .filter(({ left }) => left <= 1)
    .map(({ p, left }) => ({
      key: `expiry-${p.id}`,
      tone: 'amber',
      title: `${p.symbol} entry order expires ${left <= 0 ? 'today' : 'tomorrow'}`,
      detail: 'It will be cancelled if it has not filled by then.',
      to: '/positions',
    } satisfies AttentionItem))
}

function rejectedItems(orders: Order[], now: Date): AttentionItem[] {
  const rejected = orders.filter(o =>
    sameDay(o.updatedAt, now) && (o.status === 'REJECTED' || (o.status === 'CANCELLED' && !!o.statusMessage)))
  if (rejected.length === 0) return []
  const symbols = [...new Set(rejected.map(o => o.symbol))].join(', ')
  return [{
    key: 'rejected', tone: 'red',
    title: `${rejected.length} order${rejected.length === 1 ? '' : 's'} rejected today`,
    detail: symbols, to: '/orders',
  }]
}

/** Every item needing attention, most urgent kinds first. */
export function attentionItems({ positions, live, orders, config, now = new Date() }: AttentionInput): AttentionItem[] {
  return [
    ...sessionItem(config),
    ...nearStopItems(positions, live),
    ...rejectedItems(orders, now),
    ...expiringItems(positions, config, now),
  ]
}
