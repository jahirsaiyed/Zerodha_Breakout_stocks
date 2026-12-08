// Cell renderers for the Positions tables' customizable columns.
import type { ReactNode } from 'react'
import type { PositionActiveColumnKey, PositionPendingColumnKey } from '../../lib/positionsColumns'
import type { PositionRow } from '../../lib/positions'
import { toStopTone } from '../../lib/positions'
import { fmtLevel, fmtSignedPct } from '../../lib/levels'
import { fmtSignedInr, pnlTone } from '../../lib/money'
import { Badge, statusLabel, statusVariant } from '../Badge'
import { RiskLadder } from '../ui/RiskLadder'
import { RiskRewardTag } from '../ui/RiskRewardTag'
import { LEVEL_TONE } from '../ui/styles'

const dash = <span className="text-gray-300">—</span>

/** Right-aligned numeric columns. */
export const NUMERIC_POSITION_COLUMNS: ReadonlySet<string> =
  new Set(['qty', 'avgEntry', 'entryPrice', 'ltp', 'unrealisedPnl', 'stopLoss', 'target', 'toStop'])

const level = (value: number | null, tone: string) =>
  value == null ? dash : <span className={`font-mono ${tone}`}>{fmtLevel(value)}</span>

/** Breakeven stops are shown in amber with a tag, since they replaced the signal's stop. */
function stopCell({ pos }: PositionRow): ReactNode {
  if (pos.breakevenSl == null) return level(pos.signalStopLoss, LEVEL_TONE.stop)
  return (
    <span className="inline-flex flex-col items-end">
      <span className="font-mono font-medium text-amber-600">{fmtLevel(pos.breakevenSl)}</span>
      <span className="text-[10px] uppercase tracking-wide text-amber-500">breakeven</span>
    </span>
  )
}

const status = ({ pos }: PositionRow) => <Badge label={statusLabel(pos.status)} variant={statusVariant(pos.status)} />
const ladder = (r: PositionRow) => (
  <span className="inline-flex items-center gap-2">
    <RiskLadder stop={r.stop} entry={r.pos.avgEntryPrice} target={r.pos.signalTarget} mark={r.ltp} />
    <RiskRewardTag stop={r.stop} entry={r.pos.avgEntryPrice} target={r.pos.signalTarget} />
  </span>
)

export const ACTIVE_CELLS: Record<PositionActiveColumnKey, (r: PositionRow) => ReactNode> = {
  qty: r => <span className="font-mono">{r.pos.quantity}</span>,
  avgEntry: r => level(r.pos.avgEntryPrice, LEVEL_TONE.entry),
  ltp: r => r.ltp == null ? dash : <span className="font-mono font-medium text-gray-900">{fmtLevel(r.ltp)}</span>,
  unrealisedPnl: r => r.unrealisedPnl == null ? dash : (
    <span className={`font-mono font-medium ${pnlTone(r.unrealisedPnl)}`}>
      {fmtSignedInr(r.unrealisedPnl)}
      {r.unrealisedPct != null && <span className="ml-1 text-xs opacity-80">({fmtSignedPct(r.unrealisedPct)})</span>}
    </span>
  ),
  stopLoss: stopCell,
  target: r => level(r.pos.signalTarget, LEVEL_TONE.target),
  toStop: r => r.toStopPct == null ? dash : (
    <span className={`inline-flex rounded px-1.5 py-0.5 font-mono text-xs font-medium ${toStopTone(r.toStopPct)}`}>
      {r.toStopPct.toFixed(1)}%
    </span>
  ),
  ladder,
  gtt: r => r.pos.gttOrderId
    ? <Badge label="GTT Active" variant="indigo" />
    : <span className="text-xs text-gray-400">None</span>,
  status,
}

export const PENDING_CELLS: Record<PositionPendingColumnKey, (r: PositionRow) => ReactNode> = {
  qty: r => <span className="font-mono">{r.pos.quantity}</span>,
  entryPrice: r => level(r.pos.avgEntryPrice, LEVEL_TONE.entry),
  stopLoss: stopCell,
  target: r => level(r.pos.signalTarget, LEVEL_TONE.target),
  ladder,
  status,
}
