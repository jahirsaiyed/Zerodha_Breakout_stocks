import type { BulkSignalItem, Signal, StopLossBasis } from './types'
import type { SignalRow } from './signals'
import type { Notice } from '../components/ui/NoticeBanner'

export type BulkAction =
  | { kind: 'trade' }
  | { kind: 'cancel' }
  | { kind: 'basis'; basis: StopLossBasis }

/** Why a signal cannot be picked for a bulk action, or null when it can. */
export function unselectableReason(sig: Signal, hasPosition: boolean): string | null {
  if (sig.status !== 'ACTIVE') return 'Only active signals can be selected'
  if (hasPosition) return 'Already ordered — manage it on the Positions page'
  return null
}

/**
 * The selected signals a bulk action would act on: only rows on screen that can be selected, in the
 * order shown, so trades go out best-first under the default rank sort.
 */
export function actionableRows(rows: SignalRow[], selected: ReadonlySet<number>, occupied: ReadonlySet<number>): SignalRow[] {
  return rows.filter(r => selected.has(r.sig.id) && unselectableReason(r.sig, occupied.has(r.sig.id)) === null)
}

const VERB: Record<BulkAction['kind'], { done: string; noun: string }> = {
  trade: { done: 'Placed', noun: 'order' },
  cancel: { done: 'Cancelled', noun: 'signal' },
  basis: { done: 'Updated', noun: 'signal' },
}

/** One banner summarising a bulk action, listing each failure with its reason. */
export function bulkNotice(action: BulkAction, results: BulkSignalItem[]): Notice {
  const ok = results.filter(r => r.ok).length
  const failed = results.filter(r => !r.ok)
  const { done, noun } = VERB[action.kind]
  const suffix = action.kind === 'basis' ? ` to ${action.basis} SL basis` : ''
  return {
    kind: failed.length ? (ok ? 'warn' : 'error') : 'ok',
    title: `${done} ${ok} ${noun}${ok === 1 ? '' : 's'}${suffix}` + (failed.length ? `, ${failed.length} failed` : ''),
    lines: failed.map(r => `${r.symbol ?? `#${r.signalId}`}: ${r.error ?? 'failed'}`),
  }
}
