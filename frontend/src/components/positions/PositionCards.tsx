import type { PositionRow } from '../../lib/positions'
import { toStopTone } from '../../lib/positions'
import { fmtLevel, fmtSignedPct } from '../../lib/levels'
import { fmtSignedInr, pnlTone } from '../../lib/money'
import { Badge } from '../Badge'
import { RiskLadder } from '../ui/RiskLadder'
import { RiskRewardTag } from '../ui/RiskRewardTag'
import { LEVEL_TONE } from '../ui/styles'

/** Phone layout for the Positions list: one tappable card per position; actions live in the drawer. */
export function PositionCards({ rows, onOpen }: { rows: PositionRow[]; onOpen: (id: number) => void }) {
  return (
    <ul aria-label="Positions" className="divide-y divide-gray-100">
      {rows.map(row => (
        <li key={row.pos.id}>
          <button type="button" onClick={() => onOpen(row.pos.id)}
                  className="w-full px-4 py-3 text-left transition-colors hover:bg-accent-50/40 focus:bg-accent-50/60 focus:outline-none">
            <div className="flex items-center justify-between gap-3">
              <span className="flex items-center gap-2">
                <span className="font-semibold text-gray-900">{row.pos.symbol}</span>
                {row.pos.entrySource === 'MANUAL' && <Badge label="Manual" variant="yellow" />}
              </span>
              <span className={`font-mono text-sm font-medium ${pnlTone(row.unrealisedPnl)}`}>
                {row.unrealisedPnl == null ? '—' : fmtSignedInr(row.unrealisedPnl)}
                {row.unrealisedPct != null && <span className="ml-1 text-xs opacity-80">{fmtSignedPct(row.unrealisedPct)}</span>}
              </span>
            </div>
            <div className="mt-1.5 flex items-center justify-between gap-3 text-xs text-gray-500">
              <span>
                {row.pos.quantity} @ <span className={`font-mono ${LEVEL_TONE.entry}`}>{fmtLevel(row.pos.avgEntryPrice)}</span>
                {' · '}LTP <span className="font-mono text-gray-700">{fmtLevel(row.ltp)}</span>
              </span>
              {row.toStopPct != null && (
                <span className={`font-mono ${toStopTone(row.toStopPct)}`}>{fmtSignedPct(row.toStopPct)} to stop</span>
              )}
            </div>
            <div className="mt-2 flex items-center gap-2">
              <RiskLadder stop={row.stop} entry={row.pos.avgEntryPrice} target={row.pos.signalTarget} mark={row.ltp} />
              <RiskRewardTag stop={row.stop} entry={row.pos.avgEntryPrice} target={row.pos.signalTarget} />
            </div>
          </button>
        </li>
      ))}
    </ul>
  )
}
