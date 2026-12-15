import { useMutation, useQueryClient } from '@tanstack/react-query'
import api from '../lib/api'
import type { BulkSignalItem, BulkSignalResult } from '../lib/types'
import { bulkNotice, type BulkAction } from '../lib/signalBulk'
import { apiError, type Notice } from '../components/ui/NoticeBanner'

interface Options {
  onNotice: (notice: Notice) => void
  /** Called with the ids that failed, so they can stay selected for a retry. */
  onDone: (failedIds: number[]) => void
}

function send(action: BulkAction, ids: number[]): Promise<BulkSignalItem[]> {
  switch (action.kind) {
    case 'trade':
      return api.post('/portfolio/signals/bulk/place-order', { ids }).then(r => (r.data as BulkSignalResult).results)
    case 'cancel':
      return api.post('/signals/bulk/cancel', { ids }).then(r => (r.data.data as BulkSignalResult).results)
    case 'basis':
      return api.post('/signals/bulk/closing-basis', { ids, closingBasis: action.basis })
        .then(r => (r.data.data as BulkSignalResult).results)
  }
}

/** Runs a bulk action on the Signals page and reports the per-signal outcome. */
export function useSignalBulkActions({ onNotice, onDone }: Options) {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ action, ids }: { action: BulkAction; ids: number[] }) => send(action, ids),
    onSuccess: (results, { action }) => {
      onNotice(bulkNotice(action, results))
      onDone(results.filter(r => !r.ok).map(r => r.signalId))
    },
    onError: e => onNotice({ kind: 'error', title: apiError(e, 'Bulk action failed') }),
    onSettled: (_data, _err, { action }) => {
      qc.invalidateQueries({ queryKey: ['signals'] })
      qc.invalidateQueries({ queryKey: ['signals-quotes'] })
      if (action.kind === 'trade') {
        qc.invalidateQueries({ queryKey: ['positions'] })
        qc.invalidateQueries({ queryKey: ['orders'] })
      }
    },
  })
}
