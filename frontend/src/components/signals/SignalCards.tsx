import type { SignalRow } from '../../lib/signals'
import { diffTone, fmtLevel, fmtSignedPct } from '../../lib/levels'
import { Badge } from '../Badge'
import { LEVEL_TONE } from '../ui/styles'
import { SOURCE_BADGE } from './sourceBadge'

/** Phone layout for the Signals list: one tappable card per signal; trading actions live in the drawer. */
export function SignalCards({ rows, onOpen }: { rows: SignalRow[]; onOpen: (id: number) => void }) {
  return (
    <ul aria-label="Signals" className="divide-y divide-gray-100">
      {rows.map(({ sig, quote, upside }) => (
        <li key={sig.id}>
          <button type="button" onClick={() => onOpen(sig.id)}
                  className={`w-full px-4 py-3 text-left transition-colors hover:bg-accent-50/40 focus:bg-accent-50/60 focus:outline-none ${sig.status === 'ACTIVE' ? '' : 'opacity-60'}`}>
            <div className="flex items-center justify-between gap-3">
              <span className="flex items-center gap-2">
                <span className="font-semibold text-gray-900">{sig.symbol}</span>
                <Badge label={SOURCE_BADGE[sig.source].label} variant={SOURCE_BADGE[sig.source].variant} />
                {sig.status !== 'ACTIVE' && <Badge label={sig.status.toLowerCase()} variant="gray" />}
              </span>
              <span className="font-mono text-sm text-gray-700">{fmtLevel(quote?.ltp)}</span>
            </div>
            <div className="mt-1.5 grid grid-cols-3 gap-2 text-xs">
              <span><span className="text-gray-400">Entry </span><span className={`font-mono ${LEVEL_TONE.entry}`}>{fmtLevel(sig.entryPrice)}</span></span>
              <span><span className="text-gray-400">SL </span><span className={`font-mono ${LEVEL_TONE.stop}`}>{fmtLevel(sig.stopLoss)}</span></span>
              <span><span className="text-gray-400">Target </span><span className={`font-mono ${LEVEL_TONE.target}`}>{fmtLevel(sig.target)}</span></span>
            </div>
            <div className="mt-1 flex justify-between text-xs text-gray-500">
              <span>
                vs entry{' '}
                <span className={`font-mono ${diffTone(quote?.diffFromEntryPct ?? null)}`}>
                  {quote?.diffFromEntryPct == null ? '—' : fmtSignedPct(quote.diffFromEntryPct)}
                </span>
              </span>
              <span>upside <span className="font-mono">{upside == null ? '—' : fmtSignedPct(upside)}</span></span>
            </div>
          </button>
        </li>
      ))}
    </ul>
  )
}
