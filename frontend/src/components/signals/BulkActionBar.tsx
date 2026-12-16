import { useState } from 'react'
import type { StopLossBasis } from '../../lib/types'
import type { SignalRow } from '../../lib/signals'
import type { BulkAction } from '../../lib/signalBulk'
import { BASIS_OPTIONS } from './signalCells'

interface BulkActionBarProps {
  selected: SignalRow[]
  isPending: boolean
  /** Admins may also change SL basis or cancel; everyone can trade. */
  canManage: boolean
  /** Runs the action on the given signal ids, in that order. */
  onRun: (action: BulkAction, ids: number[]) => void
  onClear: () => void
}

const btnCls = 'rounded-md border px-3 py-1.5 text-xs font-medium transition-colors disabled:cursor-not-allowed disabled:opacity-50'

/** Toolbar shown while signals are selected: trade, change SL basis or cancel them together. */
export function BulkActionBar({ selected, isPending, canManage, onRun, onClear }: BulkActionBarProps) {
  const [basis, setBasis] = useState<StopLossBasis | ''>('')
  // The rows are frozen when the dialog opens, so quote polling cannot re-rank or change what was reviewed.
  const [confirming, setConfirming] = useState<{ kind: 'trade' | 'cancel'; rows: SignalRow[] } | null>(null)
  const count = selected.length

  const confirm = () => {
    if (confirming) onRun({ kind: confirming.kind }, confirming.rows.map(r => r.sig.id))
    setConfirming(null)
  }

  return (
    <>
      <section aria-label="Bulk actions"
               className="mt-4 flex flex-wrap items-center gap-2 rounded-xl border border-accent-100 bg-accent-50/50 px-4 py-2.5">
        <span className="text-sm font-medium text-gray-800">{count} selected</span>
        <button onClick={onClear} className="text-xs text-gray-500 underline-offset-2 hover:text-gray-700 hover:underline">
          Clear
        </button>
        <div className="ml-auto flex flex-wrap items-center gap-2">
          <button onClick={() => setConfirming({ kind: 'trade', rows: selected })} disabled={isPending}
                  className={`${btnCls} border-emerald-200 bg-emerald-50 text-emerald-700 hover:border-emerald-300 hover:bg-emerald-100`}>
            Trade {count}
          </button>
          {canManage && <>
          <select aria-label="New SL basis" value={basis} disabled={isPending}
                  onChange={e => setBasis(e.target.value as StopLossBasis | '')}
                  className="rounded-md border border-gray-200 bg-surface px-2 py-1.5 text-xs">
            <option value="">Set SL basis…</option>
            {BASIS_OPTIONS.map(b => <option key={b} value={b}>{b}</option>)}
          </select>
          <button onClick={() => { if (basis) onRun({ kind: 'basis', basis }, selected.map(r => r.sig.id)); setBasis('') }}
                  disabled={!basis || isPending}
                  className={`${btnCls} border-gray-200 bg-surface text-gray-700 hover:border-accent-200 hover:bg-accent-50 hover:text-accent-600`}>
            Apply
          </button>
          <button onClick={() => setConfirming({ kind: 'cancel', rows: selected })} disabled={isPending}
                  className={`${btnCls} border-gray-200 bg-surface text-gray-600 hover:border-red-200 hover:bg-red-50 hover:text-red-600`}>
            Cancel {count}
          </button>
          </>}
          {isPending && <span className="text-xs text-gray-500">Working…</span>}
        </div>
      </section>

      {confirming && (
        <BulkConfirmModal kind={confirming.kind} rows={confirming.rows} onConfirm={confirm} onClose={() => setConfirming(null)} />
      )}
    </>
  )
}

interface BulkConfirmModalProps {
  kind: 'trade' | 'cancel'
  rows: SignalRow[]
  onConfirm: () => void
  onClose: () => void
}

const COPY = {
  trade: {
    eyebrow: 'Place live orders',
    title: (n: number) => `Buy ${n} signal${n === 1 ? '' : 's'} in Zerodha`,
    body: 'Each order is sized with your Settings and placed as a real limit buy, in the order below. '
      + 'Once margin or position slots run out, the rest are skipped and listed with the reason.',
    action: (n: number) => `Place ${n} order${n === 1 ? '' : 's'}`,
    actionCls: 'bg-accent-fill hover:bg-accent-fill-hover',
  },
  cancel: {
    eyebrow: 'Cancel signals',
    title: (n: number) => `Cancel ${n} signal${n === 1 ? '' : 's'}`,
    body: 'Cancelled signals stop being traded and cannot be re-activated from this page.',
    action: (n: number) => `Cancel ${n} signal${n === 1 ? '' : 's'}`,
    actionCls: 'bg-red-600 hover:bg-red-700',
  },
} as const

function BulkConfirmModal({ kind, rows, onConfirm, onClose }: BulkConfirmModalProps) {
  const copy = COPY[kind]
  const n = rows.length
  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/40 p-4"
         onClick={e => { if (e.target === e.currentTarget) onClose() }}>
      <div role="dialog" aria-modal="true" aria-labelledby="bulk-confirm-title"
           className="w-full max-w-md rounded-2xl border border-gray-200 bg-surface shadow-xl">
        <div className="border-b border-gray-100 px-6 py-4">
          <p className="text-xs font-medium uppercase tracking-wide text-gray-400">{copy.eyebrow}</p>
          <h2 id="bulk-confirm-title" className="text-lg font-semibold text-gray-900">{copy.title(n)}</h2>
        </div>
        <div className="px-6 py-5">
          <p className="text-sm text-gray-600">{copy.body}</p>
          <ol className="mt-3 max-h-56 divide-y divide-gray-100 overflow-auto rounded-lg border border-gray-100 text-sm">
            {rows.map(({ sig, quote }, i) => (
              <li key={sig.id} className="flex items-center justify-between px-3 py-1.5">
                <span><span className="mr-2 font-mono text-xs text-gray-400">{i + 1}</span>
                  <span className="font-medium text-gray-900">{sig.symbol}</span></span>
                <span className="font-mono text-xs text-gray-500">
                  entry ₹{sig.entryPrice}{quote?.rank != null ? ` · rank ${quote.rank}` : ''}
                </span>
              </li>
            ))}
          </ol>
        </div>
        <div className="flex items-center justify-end gap-3 border-t border-gray-100 px-6 py-4">
          <button onClick={onClose} className="rounded-lg border border-gray-200 px-4 py-2 text-sm text-gray-600 hover:bg-gray-50">
            Back
          </button>
          <button onClick={onConfirm}
                  className={`rounded-lg px-4 py-2 text-sm font-medium text-white ${copy.actionCls}`}>
            {copy.action(n)}
          </button>
        </div>
      </div>
    </div>
  )
}
