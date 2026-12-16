import { fmtR, type HistoryRow } from '../../lib/history'
import { fmtLevel, fmtSignedPct } from '../../lib/levels'
import { fmtInr, fmtSignedInr, pnlTone } from '../../lib/money'
import { Badge, statusLabel, statusVariant } from '../Badge'
import { LevelsPanel, SideDrawer } from '../ui/SideDrawer'
import { RiskLadder } from '../ui/RiskLadder'
import { LEVEL_TONE } from '../ui/styles'
import { EstimatedExitEditor } from './EstimatedExitEditor'

const fmtDate = (iso: string | null) => iso ? new Date(iso).toLocaleDateString('en-IN') : '—'

/** Side panel for one closed trade: the plan it followed and how it ended. */
export function HistoryDrawer({ row, onClose }: { row: HistoryRow; onClose: () => void }) {
  const { pos } = row
  const cost = pos.avgEntryPrice == null ? null : pos.avgEntryPrice * pos.quantity
  const stop = pos.breakevenSl ?? pos.signalStopLoss

  return (
    <SideDrawer title={pos.symbol} onClose={onClose}
                subtitle={`${fmtDate(pos.openedAt)} → ${fmtDate(pos.closedAt)}`}>
      <div className="mt-3 flex flex-wrap gap-1.5">
        <Badge label={statusLabel(pos.status)} variant={statusVariant(pos.status)} />
        {pos.entrySource === 'MANUAL' && <Badge label="Manual entry" variant="yellow" />}
        {pos.breakevenSl != null && <Badge label="Stop moved to breakeven" variant="yellow" />}
        {pos.exitPriceEstimated && <Badge label="Exit price estimated" variant="yellow" />}
      </div>

      <LevelsPanel levels={[
        { label: 'Avg entry', value: fmtLevel(pos.avgEntryPrice), tone: LEVEL_TONE.entry },
        { label: 'Stop loss', value: fmtLevel(stop), tone: LEVEL_TONE.stop },
        { label: 'Target', value: fmtLevel(pos.signalTarget), tone: LEVEL_TONE.target },
      ]} />
      <div className="mt-3 flex justify-center">
        <RiskLadder stop={stop} entry={pos.avgEntryPrice} target={pos.signalTarget} />
      </div>

      {pos.status !== 'CANCELLED' && (
        <div className="mt-4 flex items-center justify-between rounded-lg bg-gray-50 px-3 py-3 text-sm">
          <span className="text-gray-500">Realised P&L</span>
          <span className={`font-mono font-semibold ${pnlTone(pos.realisedPnl)}`}>
            {fmtSignedInr(pos.realisedPnl)}
            {row.returnPct != null && <span className="ml-1 text-xs opacity-80">({fmtSignedPct(row.returnPct)})</span>}
          </span>
        </div>
      )}

      <dl className="mt-4 grid grid-cols-2 gap-x-6 gap-y-3 text-sm">
        <div><dt className="text-xs text-gray-400">Quantity</dt><dd className="mt-0.5 font-mono">{pos.quantity}</dd></div>
        <div><dt className="text-xs text-gray-400">Invested</dt><dd className="mt-0.5 font-mono">{fmtInr(cost)}</dd></div>
        <div>
          <dt className="text-xs text-gray-400">Held</dt>
          <dd className="mt-0.5 font-mono">{row.heldDays == null ? '—' : `${row.heldDays} day${row.heldDays === 1 ? '' : 's'}`}</dd>
        </div>
        <div>
          <dt className="text-xs text-gray-400">Exit price</dt>
          <dd className="mt-0.5 font-mono">
            {pos.exitPriceEstimated && pos.exitPrice != null && <span title="Estimated">≈ </span>}
            {fmtLevel(pos.exitPrice)}
          </dd>
        </div>
        <div>
          <dt className="text-xs text-gray-400">R multiple</dt>
          <dd className={`mt-0.5 font-mono ${pnlTone(row.rMultiple)}`}>
            {row.rMultiple == null ? '—' : fmtR(row.rMultiple)}
          </dd>
        </div>
        <div>
          <dt className="text-xs text-gray-400">Signal entry</dt>
          <dd className="mt-0.5 font-mono">{fmtLevel(pos.signalEntryPrice)}</dd>
        </div>
      </dl>
      {pos.exitPriceEstimated && <EstimatedExitEditor positionId={pos.id} onSaved={onClose} />}
      {pos.status === 'CANCELLED' && (
        <p className="mt-4 text-sm text-gray-500">The entry order never filled, so no shares were bought.</p>
      )}
    </SideDrawer>
  )
}
