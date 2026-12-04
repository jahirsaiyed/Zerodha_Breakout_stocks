import type { ReactNode } from 'react'
import type { PositionRow } from '../../lib/positions'
import { toStopTone } from '../../lib/positions'
import { fmtLevel, fmtSignedPct } from '../../lib/levels'
import { fmtInr, fmtSignedInr, pnlTone } from '../../lib/money'
import { Badge, statusLabel, statusVariant } from '../Badge'
import { LevelsPanel, SideDrawer } from '../ui/SideDrawer'
import { RiskLadder } from '../ui/RiskLadder'
import { LEVEL_TONE } from '../ui/styles'

interface PositionDrawerProps {
  row: PositionRow
  onClose: () => void
  /** The same action buttons as the position's table row. */
  actions: ReactNode
}

function Fact({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div>
      <dt className="text-xs text-gray-400">{label}</dt>
      <dd className="mt-0.5 font-mono text-sm text-gray-900">{children}</dd>
    </div>
  )
}

/** Side panel with everything about one position: levels, live P&L, distances and its actions. */
export function PositionDrawer({ row, onClose, actions }: PositionDrawerProps) {
  const { pos } = row
  const opened = pos.openedAt ? new Date(pos.openedAt).toLocaleDateString('en-IN') : null
  const origin = pos.entrySource === 'MANUAL' ? 'entered manually in Kite' : 'placed by the app'
  const slippage = pos.signalEntryPrice && pos.avgEntryPrice
    ? ((pos.avgEntryPrice - pos.signalEntryPrice) / pos.signalEntryPrice) * 100
    : null

  return (
    <SideDrawer title={pos.symbol} onClose={onClose}
                subtitle={`${opened ? `Opened ${opened} · ` : ''}${origin}`}>
      <div className="mt-3 flex flex-wrap gap-1.5">
        <Badge label={statusLabel(pos.status)} variant={statusVariant(pos.status)} />
        {pos.entrySource === 'MANUAL' && <Badge label="Manual" variant="yellow" />}
        {pos.gttOrderId && <Badge label="GTT Active" variant="indigo" />}
        {pos.breakevenSl != null && <Badge label="Stop at breakeven" variant="yellow" />}
      </div>

      <LevelsPanel levels={[
        { label: pos.status === 'ACTIVE' ? 'Avg entry' : 'Entry', value: fmtLevel(pos.avgEntryPrice), tone: LEVEL_TONE.entry },
        { label: pos.breakevenSl != null ? 'Stop (breakeven)' : 'Stop loss', value: fmtLevel(row.stop),
          tone: pos.breakevenSl != null ? 'text-amber-600' : LEVEL_TONE.stop },
        { label: 'Target', value: fmtLevel(pos.signalTarget), tone: LEVEL_TONE.target },
      ]} />

      {pos.status === 'ACTIVE' && (
        <div className="mt-4 rounded-lg bg-gray-50 px-3 py-3 text-sm">
          <div className="flex items-center justify-between">
            <span className="text-gray-500">Current price</span>
            <span className="font-mono font-semibold text-gray-900">{row.ltp == null ? 'unavailable' : fmtLevel(row.ltp)}</span>
          </div>
          <div className="mt-2 flex justify-center">
            <RiskLadder stop={row.stop} entry={pos.avgEntryPrice} target={pos.signalTarget} mark={row.ltp} />
          </div>
        </div>
      )}

      <dl className="mt-4 grid grid-cols-2 gap-x-6 gap-y-3">
        <Fact label="Quantity">{pos.quantity}</Fact>
        <Fact label="Invested">{fmtInr(row.invested)}</Fact>
        {pos.status === 'ACTIVE' && (
          <>
            <Fact label="Unrealised P&L">
              <span className={pnlTone(row.unrealisedPnl)}>
                {fmtSignedInr(row.unrealisedPnl)}
                {row.unrealisedPct != null && ` (${fmtSignedPct(row.unrealisedPct)})`}
              </span>
            </Fact>
            <Fact label="Lost if stop is hit">{fmtInr(row.riskToStop)}</Fact>
            <Fact label="To stop">
              {row.toStopPct == null ? '—' : (
                <span className={`rounded px-1.5 py-0.5 text-xs ${toStopTone(row.toStopPct)}`}>{row.toStopPct.toFixed(1)}%</span>
              )}
            </Fact>
            <Fact label="To target">{row.toTargetPct == null ? '—' : fmtSignedPct(row.toTargetPct)}</Fact>
          </>
        )}
        {slippage != null && Math.abs(slippage) >= 0.05 && (
          <Fact label="Fill vs signal entry">{fmtSignedPct(slippage)}</Fact>
        )}
      </dl>

      {actions && <div className="mt-6 flex flex-wrap gap-2 border-t border-gray-100 pt-4">{actions}</div>}
    </SideDrawer>
  )
}
