import { useEffect } from 'react'
import type { InstagramTrade } from '../../lib/types'
import { fmtLevel, metrics, tradeDate, unaddableReason } from '../../lib/instagram'

const INSTAGRAM_URL_PREFIX = 'https://www.instagram.com/'

interface TradeDrawerProps {
  trade: InstagramTrade
  onClose: () => void
}

/** Side panel with every detail of one setup: levels, notes, caption and the source post. */
export function TradeDrawer({ trade: t, onClose }: TradeDrawerProps) {
  const m = metrics(t)
  const reason = unaddableReason(t)

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape') onClose() }
    document.addEventListener('keydown', onKey)
    return () => document.removeEventListener('keydown', onKey)
  }, [onClose])

  return (
    <div className="fixed inset-0 z-50 flex justify-end bg-black/30" onClick={e => { if (e.target === e.currentTarget) onClose() }}>
      <aside role="dialog" aria-label={`${t.symbol} details`}
             className="flex h-full w-full max-w-md flex-col overflow-y-auto border-l border-gray-200 bg-white p-6 shadow-xl">
        <div className="flex items-start justify-between">
          <div>
            <h2 className="text-2xl font-semibold tracking-tight text-gray-950">{t.symbol}</h2>
            <p className="mt-1 font-mono text-xs text-gray-400">
              {[tradeDate(t), t.timeframe, t.direction].filter(Boolean).join(' · ')}
            </p>
          </div>
          <button onClick={onClose} aria-label="Close"
                  className="rounded-lg p-1.5 text-gray-400 hover:bg-gray-100 hover:text-gray-600">✕</button>
        </div>

        <dl className="mt-5 grid grid-cols-3 gap-px overflow-hidden rounded-xl border border-gray-100 bg-gray-100">
          {[
            { k: 'Entry', v: fmtLevel(t.entryLevel), c: 'text-amber-600' },
            { k: `Stop${t.stopLossNote ? ` (${t.stopLossNote})` : ''}`, v: fmtLevel(t.stopLoss), c: 'text-red-600' },
            { k: 'Final target', v: fmtLevel(m.target), c: 'text-emerald-600' },
          ].map(({ k, v, c }) => (
            <div key={k} className="bg-white px-3 py-3">
              <dt className="text-xs text-gray-400">{k}</dt>
              <dd className={`mt-0.5 font-mono text-sm font-semibold ${c}`}>{v}</dd>
            </div>
          ))}
        </dl>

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
             className="mt-4 text-sm font-medium text-indigo-600 hover:text-indigo-500">
            Open the Instagram post ↗
          </a>
        )}
        {t.caption && (
          <p className="mt-4 whitespace-pre-wrap border-t border-gray-100 pt-4 text-xs leading-relaxed text-gray-500">
            {t.caption}
          </p>
        )}
      </aside>
    </div>
  )
}
