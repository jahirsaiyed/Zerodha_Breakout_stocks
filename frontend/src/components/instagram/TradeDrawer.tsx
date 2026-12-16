import { useState } from 'react'
import type { InstagramTrade } from '../../lib/types'
import { fmtLevel, metrics, tradeDate, unaddableReason } from '../../lib/instagram'
import { LevelsPanel, SideDrawer } from '../ui/SideDrawer'

const INSTAGRAM_URL_PREFIX = 'https://www.instagram.com/'

interface TradeDrawerProps {
  trade: InstagramTrade
  onClose: () => void
  /** Admins only: signals are shared, so removing one affects every user. */
  canDelete?: boolean
  deleting?: boolean
  onDelete?: () => void
}

/** Side panel with every detail of one setup: levels, notes, caption and the source post. */
export function TradeDrawer({ trade: t, onClose, canDelete = false, deleting = false, onDelete }: TradeDrawerProps) {
  const [confirming, setConfirming] = useState(false)
  const m = metrics(t)
  const reason = unaddableReason(t)

  return (
    <SideDrawer title={t.symbol} subtitle={[tradeDate(t), t.timeframe, t.direction].filter(Boolean).join(' · ')}
                onClose={onClose}>
      <LevelsPanel levels={[
        { label: 'Entry', value: fmtLevel(t.entryLevel), tone: 'text-amber-600' },
        { label: `Stop${t.stopLossNote ? ` (${t.stopLossNote})` : ''}`, value: fmtLevel(t.stopLoss), tone: 'text-red-600' },
        { label: 'Final target', value: fmtLevel(m.target), tone: 'text-emerald-600' },
      ]} />

      {t.targets.length > 1 && (
        <p className="mt-3 text-sm text-gray-500">
          All targets: <span className="font-mono">{t.targets.map(fmtLevel).join(' / ')}</span>
        </p>
      )}
      <p className="mt-2 text-sm text-gray-500">
        R:R <span className="font-mono">{m.rr == null ? '–' : m.rr.toFixed(1)}</span>
        {' · '}Upside <span className="font-mono">{m.upside == null ? '–' : `${m.upside.toFixed(1)}%`}</span>
      </p>

      <p className={`mt-4 rounded-lg px-3 py-2 text-sm ${
        t.signalStatus === 'ACTIVE' ? 'bg-emerald-50 text-emerald-700'
          : reason ? 'bg-amber-50 text-amber-700' : 'bg-gray-50 text-gray-600'}`}>
        {t.signalStatus === 'ACTIVE' ? `In signals (#${t.signalId})`
          : reason ? `Cannot add to signals: ${reason}`
          : t.signalId ? `Earlier signal #${t.signalId} is ${t.signalStatus?.toLowerCase()}; it can be added again.`
          : 'Not in signals yet.'}
      </p>

      {t.notes && <p className="mt-4 whitespace-pre-wrap text-sm text-gray-700">{t.notes}</p>}
      {t.postUrl?.startsWith(INSTAGRAM_URL_PREFIX) && (
        <a href={t.postUrl} target="_blank" rel="noopener noreferrer"
           className="mt-4 text-sm font-medium text-accent-600 hover:text-accent-500">
          Open the Instagram post ↗
        </a>
      )}
      {t.caption && (
        <p className="mt-4 whitespace-pre-wrap border-t border-gray-100 pt-4 text-xs leading-relaxed text-gray-500">
          {t.caption}
        </p>
      )}

      {canDelete && onDelete && (
        <div className="mt-6 border-t border-gray-100 pt-4">
          {confirming ? (
            <div role="alertdialog" aria-label="Confirm delete" className="rounded-lg border border-red-200 bg-red-50 p-3">
              <p className="text-sm text-red-800">
                Delete this setup{t.signalId ? <> and its signal #{t.signalId}</> : null}? This cannot be undone.
                A setup whose signal has a position is refused.
              </p>
              <div className="mt-3 flex gap-2">
                <button onClick={onDelete} disabled={deleting}
                        className="rounded-lg bg-red-600 px-3 py-1.5 text-sm font-semibold text-white shadow-sm
                                   transition-colors hover:bg-red-700 disabled:opacity-60">
                  {deleting ? 'Deleting…' : 'Yes, delete'}
                </button>
                <button onClick={() => setConfirming(false)} disabled={deleting}
                        className="rounded-lg border border-gray-200 bg-surface px-3 py-1.5 text-sm font-medium text-gray-700
                                   hover:bg-gray-50 disabled:opacity-60">
                  Keep
                </button>
              </div>
            </div>
          ) : (
            <button onClick={() => setConfirming(true)}
                    className="rounded-lg border border-red-200 px-3 py-1.5 text-sm font-medium text-red-600
                               transition-colors hover:bg-red-50">
              Delete setup
            </button>
          )}
        </div>
      )}
    </SideDrawer>
  )
}
