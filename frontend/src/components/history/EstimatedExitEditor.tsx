import { useState } from 'react'
import type { FormEvent } from 'react'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import api from '../../lib/api'
import { apiError } from '../ui/NoticeBanner'

/**
 * For an exit the holdings check recorded at an estimated price (the position was sold in Kite and
 * no sell order could be read): enter the real sell price to fix the exit and the P&L.
 */
export function EstimatedExitEditor({ positionId, onSaved }: { positionId: number; onSaved: () => void }) {
  const qc = useQueryClient()
  const [price, setPrice] = useState('')

  const save = useMutation({
    mutationFn: (exitPrice: number) => api.patch(`/portfolio/positions/${positionId}/exit-price`, { exitPrice }),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['positions'] })
      qc.invalidateQueries({ queryKey: ['orders'] })
      onSaved()
    },
  })

  const value = Number(price)
  const valid = price.trim() !== '' && Number.isFinite(value) && value > 0

  const submit = (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault()
    if (valid) save.mutate(value)
  }

  return (
    <form onSubmit={submit} className="mt-4 rounded-lg border border-yellow-200 bg-yellow-50 px-3 py-3 text-sm">
      <p className="text-gray-700">
        This exit price is an estimate (the last price when the sale was spotted). Enter what you actually sold at
        to fix the P&L.
      </p>
      <div className="mt-2 flex items-center gap-2">
        <label htmlFor="actual-exit-price" className="sr-only">Actual sell price</label>
        <input id="actual-exit-price" type="number" inputMode="decimal" step="0.05" min="0.05"
          value={price} onChange={e => setPrice(e.target.value)} placeholder="Actual sell price"
          className="w-40 rounded-md border border-gray-300 bg-surface px-3 py-1.5 font-mono text-sm focus:border-accent-500 focus:outline-none focus:ring-1 focus:ring-accent-500" />
        <button type="submit" disabled={!valid || save.isPending}
          className="rounded-md bg-accent-fill px-3 py-1.5 text-sm font-medium text-white hover:bg-accent-fill-hover disabled:opacity-60">
          {save.isPending ? 'Saving…' : 'Save price'}
        </button>
      </div>
      {save.isError && (
        <p className="mt-2 text-red-600" role="alert">{apiError(save.error, 'Could not save the price.')}</p>
      )}
    </form>
  )
}
