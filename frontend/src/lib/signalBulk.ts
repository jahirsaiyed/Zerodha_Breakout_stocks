import type { BulkSignalItem, Position, Signal, StopLossBasis } from './types'
import type { SignalRow } from './signals'
import type { Notice } from '../components/ui/NoticeBanner'

export type BulkAction =
  | { kind: 'trade' }
  | { kind: 'cancel' }
  | { kind: 'basis'; basis: StopLossBasis }

/** A full exit by any route. A CANCELLED position never filled, so it leaves the signal tradeable. */
export const CLOSED_POSITION_STATUSES: ReadonlySet<Position['status']> =
  new Set(['CLOSED_TARGET', 'CLOSED_SL', 'CLOSED_MANUAL'])

/** Why a signal cannot be picked for a bulk action, or null when it can. */
export function unselectableReason(sig: Signal, hasPosition: boolean, isClosed = false): string | null {
  if (sig.status !== 'ACTIVE') return 'Only active signals can be selected'
  if (hasPosition) return 'Already ordered — manage it on the Positions page'
  if (isClosed) return 'Already traded and closed — it won\'t be traded again'
  return null
}

/**
 * The selected signals a bulk action would act on: only rows on screen that can be selected, in the
 * order shown, so trades go out best-first under the default rank sort.
 */
export function actionableRows(
  rows: SignalRow[], selected: ReadonlySet<number>, occupied: ReadonlySet<number>,
  closed: ReadonlySet<number> = new Set(),
): SignalRow[] {
  return rows.filter(r => selected.has(r.sig.id)
    && unselectableReason(r.sig, occupied.has(r.sig.id), closed.has(r.sig.id)) === null)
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
