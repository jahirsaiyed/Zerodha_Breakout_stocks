import type { Signal, SignalQuote } from '../../lib/types'
import { diffTone, fmtLevel, fmtSignedPct, rrTone, upsidePct } from '../../lib/levels'
import { Badge, statusLabel, statusVariant } from '../Badge'
import { LevelsPanel, SideDrawer } from '../ui/SideDrawer'
import { SOURCE_BADGE } from './sourceBadge'

interface SignalDrawerProps {
  signal: Signal
  quote: SignalQuote | undefined
  hasPosition: boolean
  /** The user already traded and closed this signal, so it can't be traded again. */
  isClosed: boolean
  /** The user chose not to auto-trade this signal; manual Trade still works. */
  isSkipped: boolean
  /** Admins may edit or cancel shared signals; everyone else only trades or skips them. */
  canManage: boolean
  onClose: () => void
  onTrade: () => void
  onRecordManual: () => void
  onEdit: () => void
  onCancel: () => void
  onToggleSkip: () => void
}

/** Side panel with every detail of one signal, and the same actions as its table row. */
export function SignalDrawer({
  signal: s, quote, hasPosition, isClosed, isSkipped, canManage, onClose, onTrade, onRecordManual, onEdit, onCancel, onToggleSkip,
}: SignalDrawerProps) {
  const entry = Number(s.entryPrice)
  const stop = Number(s.stopLoss)
  const upside = upsidePct(entry, Number(s.target))
  const risk = entry > 0 ? ((entry - stop) / entry) * 100 : null
  const rr = Number(s.riskRewardRatio)
  const active = s.status === 'ACTIVE'
  const diff = quote?.diffFromEntryPct ?? null
  const source = SOURCE_BADGE[s.source]

  return (
    <SideDrawer title={s.symbol} onClose={onClose}
                subtitle={`Added ${new Date(s.addedAt).toLocaleDateString('en-IN')} · ${s.closingBasis} close basis`}>
      <div className="mt-3 flex flex-wrap gap-1.5">
        <Badge label={statusLabel(s.status)} variant={statusVariant(s.status)} />
        <Badge label={source.label} variant={source.variant} />
        {active && hasPosition && <Badge label="Ordered" variant="indigo" />}
        {active && isClosed && <Badge label="Closed" variant="gray" />}
        {active && isSkipped && !hasPosition && !isClosed && <Badge label="Auto-trade skipped" variant="yellow" />}
        {s.personal && <Badge label="Personal · only you" variant="gray" />}
        {active && quote?.rank != null && <Badge label={`Rank #${quote.rank}`} variant="gray" />}
      </div>

      <LevelsPanel levels={[
        { label: 'Entry', value: fmtLevel(entry), tone: 'text-amber-600' },
        { label: 'Stop loss', value: fmtLevel(stop), tone: 'text-red-600' },
        { label: 'Target', value: fmtLevel(Number(s.target)), tone: 'text-emerald-600' },
      ]} />

      <p className="mt-3 text-sm text-gray-500">
        R:R <span className={`font-mono ${rrTone(rr)}`}>{rr.toFixed(1)}</span>
        {' · '}Upside <span className="font-mono">{upside == null ? '–' : `${upside.toFixed(1)}%`}</span>
        {' · '}Risk <span className="font-mono">{risk == null ? '–' : `${risk.toFixed(1)}%`}</span>
      </p>

      {active && (
        <div className="mt-4 flex items-center justify-between rounded-lg bg-gray-50 px-3 py-2 text-sm">
          <span className="text-gray-500">Current price</span>
          {quote?.ltp != null ? (
            <span className="inline-flex items-center gap-2">
              <span className="font-mono font-semibold text-gray-900">{fmtLevel(Number(quote.ltp))}</span>
              {diff != null && (
                <span className={`rounded px-1.5 py-0.5 font-mono text-xs font-medium ${diffTone(diff)}`}>
                  {fmtSignedPct(Number(diff))} vs entry
                </span>
              )}
            </span>
          ) : <span className="text-gray-400">unavailable</span>}
        </div>
      )}

      {s.notes && <p className="mt-4 whitespace-pre-wrap break-words text-sm text-gray-700">{s.notes}</p>}
      {s.sourceRef && <p className="mt-2 font-mono text-xs text-gray-400">Source ref: {s.sourceRef}</p>}

      {active && (
        <div className="mt-6 flex flex-wrap gap-2 border-t border-gray-100 pt-4">
          {!hasPosition && !isClosed && (
            <>
              <button onClick={onTrade}
                      className="rounded-lg bg-emerald-fill px-3.5 py-2 text-sm font-semibold text-white shadow-sm hover:bg-emerald-fill-hover">
                Trade
              </button>
              <button onClick={onRecordManual} title="Record a trade you already placed manually in Zerodha"
                      className="rounded-lg border border-amber-200 bg-surface px-3.5 py-2 text-sm font-medium text-amber-700 hover:bg-amber-50">
                Record Manual
              </button>
              {!s.personal && <button onClick={onToggleSkip}
                      title={isSkipped ? 'Let autopilot trade this signal again' : "Autopilot won't trade this signal for you; manual Trade still works"}
                      className="rounded-lg border border-gray-200 px-3.5 py-2 text-sm text-gray-600 hover:border-amber-200 hover:bg-amber-50 hover:text-amber-700">
                {isSkipped ? 'Allow auto-trade' : 'Skip auto-trade'}
              </button>}
            </>
          )}
          {canManage && (
            <>
              <button onClick={onEdit}
                      className="rounded-lg border border-gray-200 px-3.5 py-2 text-sm text-gray-600 hover:border-accent-200 hover:bg-accent-50 hover:text-accent-600">
                Edit
              </button>
              <button onClick={onCancel}
                      className="rounded-lg border border-gray-200 px-3.5 py-2 text-sm text-gray-600 hover:border-red-200 hover:bg-red-50 hover:text-red-600">
                Cancel signal
              </button>
            </>
          )}
        </div>
      )}
    </SideDrawer>
  )
}
