// Order modals opened from the Signals page. Moved out of SignalsPage.tsx unchanged.
import { useState } from 'react'
import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query'
import api from '../../lib/api'
import type { OrderPreview, Signal } from '../../lib/types'

function fmt(n: number) {
  return n.toLocaleString('en-IN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}

// ── Place Order Modal ─────────────────────────────────────────────────────────

interface PlaceOrderModalProps {
  signal: Signal
  onClose: () => void
  onSuccess: (msg: string) => void
}

export function PlaceOrderModal({ signal, onClose, onSuccess }: PlaceOrderModalProps) {
  const qc = useQueryClient()

  const { data: preview, isLoading, isError } = useQuery<OrderPreview>({
    queryKey: ['order-preview', signal.id],
    queryFn: () => api.get(`/portfolio/signals/${signal.id}/order-preview`).then(r => r.data),
    staleTime: 0,
    retry: false,
  })

  const place = useMutation({
    mutationFn: () => api.post(`/portfolio/signals/${signal.id}/place-order`),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['signals'] })
      qc.invalidateQueries({ queryKey: ['signals-quotes'] })
      qc.invalidateQueries({ queryKey: ['positions'] })
      const qty = preview?.estimatedQty ?? '?'
      const cost = preview?.estimatedCost != null ? `₹${fmt(preview.estimatedCost)}` : ''
      onSuccess(`Order placed for ${signal.symbol} — ${qty} shares${cost ? ` · ${cost}` : ''}`)
      onClose()
    },
  })

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/40 p-4"
         onClick={e => { if (e.target === e.currentTarget) onClose() }}>
      <div className="w-full max-w-md rounded-2xl border border-gray-200 bg-surface shadow-xl">

        {/* Header */}
        <div className="flex items-center justify-between border-b border-gray-100 px-6 py-4">
          <div>
            <p className="text-xs font-medium uppercase tracking-wide text-gray-400">Place Buy Order</p>
            <h2 className="text-lg font-semibold text-gray-900">{signal.symbol}</h2>
          </div>
          <button onClick={onClose}
            className="rounded-lg p-1.5 text-gray-400 hover:bg-gray-100 hover:text-gray-600">
            <svg className="h-4 w-4" viewBox="0 0 20 20" fill="currentColor">
              <path fillRule="evenodd" d="M4.293 4.293a1 1 0 011.414 0L10 8.586l4.293-4.293a1 1 0 111.414 1.414L11.414 10l4.293 4.293a1 1 0 01-1.414 1.414L10 11.414l-4.293 4.293a1 1 0 01-1.414-1.414L8.586 10 4.293 5.707a1 1 0 010-1.414z" clipRule="evenodd" />
            </svg>
          </button>
        </div>

        {/* Signal summary */}
        <div className="grid grid-cols-3 gap-px border-b border-gray-100 bg-gray-100">
          {[
            { label: 'Entry', value: `₹${fmt(signal.entryPrice)}` },
            { label: 'Stop Loss', value: `₹${fmt(signal.stopLoss)}` },
            { label: 'Target', value: `₹${fmt(signal.target)}` },
          ].map(({ label, value }) => (
            <div key={label} className="bg-surface px-4 py-3">
              <p className="text-xs text-gray-400">{label}</p>
              <p className="mt-0.5 font-medium text-gray-800">{value}</p>
            </div>
          ))}
        </div>

        {/* Preview body */}
        <div className="px-6 py-5">
          {isLoading && (
            <div className="flex items-center gap-2 text-sm text-gray-400">
              <svg className="h-4 w-4 animate-spin" viewBox="0 0 24 24" fill="none">
                <circle className="opacity-25" cx="12" cy="12" r="10" stroke="currentColor" strokeWidth="4" />
                <path className="opacity-75" fill="currentColor" d="M4 12a8 8 0 018-8v4a4 4 0 00-4 4H4z" />
              </svg>
              Fetching order preview…
            </div>
          )}

          {isError && (
            <p className="text-sm text-red-600">Could not load preview. Check your Zerodha connection.</p>
          )}

          {preview && (
            <div className="space-y-4">
              {/* Cannot place reason */}
              {!preview.canPlace && preview.reason && (
                <div className="flex items-start gap-2 rounded-lg border border-amber-200 bg-amber-50 px-4 py-3">
                  <svg className="mt-0.5 h-4 w-4 flex-shrink-0 text-amber-500" viewBox="0 0 20 20" fill="currentColor">
                    <path fillRule="evenodd" d="M8.257 3.099c.765-1.36 2.722-1.36 3.486 0l5.58 9.92c.75 1.334-.213 2.98-1.742 2.98H4.42c-1.53 0-2.493-1.646-1.743-2.98l5.58-9.92zM11 13a1 1 0 11-2 0 1 1 0 012 0zm-1-8a1 1 0 00-1 1v3a1 1 0 002 0V6a1 1 0 00-1-1z" clipRule="evenodd" />
                  </svg>
                  <p className="text-sm text-amber-700">{preview.reason}</p>
                </div>
              )}

              {/* Warning: price above entry — order allowed but user is alerted */}
              {preview.canPlace && preview.warning && (
                <div className="flex items-start gap-2 rounded-lg border border-orange-200 bg-orange-50 px-4 py-3">
                  <svg className="mt-0.5 h-4 w-4 flex-shrink-0 text-orange-500" viewBox="0 0 20 20" fill="currentColor">
                    <path fillRule="evenodd" d="M8.257 3.099c.765-1.36 2.722-1.36 3.486 0l5.58 9.92c.75 1.334-.213 2.98-1.742 2.98H4.42c-1.53 0-2.493-1.646-1.743-2.98l5.58-9.92zM11 13a1 1 0 11-2 0 1 1 0 012 0zm-1-8a1 1 0 00-1 1v3a1 1 0 002 0V6a1 1 0 00-1-1z" clipRule="evenodd" />
                  </svg>
                  <p className="text-sm text-orange-700">{preview.warning}</p>
                </div>
              )}

              {/* Order details */}
              <div className="rounded-xl border border-gray-100 bg-gray-50">
                <div className="divide-y divide-gray-100">
                  <Row label="Order type" value="Limit buy" />
                  <Row label="Estimated quantity"
                    value={preview.canPlace ? `${preview.estimatedQty} shares` : '—'}
                    highlight={preview.canPlace} />
                  <Row label="Estimated cost"
                    value={preview.canPlace ? `₹${fmt(preview.estimatedCost)}` : '—'}
                    highlight={preview.canPlace} />
                  {preview.canPlace && (() => {
                    const atRisk = preview.estimatedQty * (preview.entryPrice - preview.stopLoss)
                    const riskPct = preview.availableMargin != null && preview.availableMargin > 0
                      ? (atRisk / preview.availableMargin) * 100
                      : null
                    return (
                      <Row
                        label="Max loss if SL hit"
                        value={`₹${fmt(Math.max(0, atRisk))}`}
                        danger
                        sub={riskPct != null ? `(${riskPct.toFixed(1)}% of capital)` : undefined}
                      />
                    )
                  })()}
                  <Row label="R:R ratio" value={`${Number(signal.riskRewardRatio).toFixed(2)}x`} />
                  {preview.availableMargin != null && (
                    <Row label="Available margin" value={`₹${fmt(preview.availableMargin)}`} />
                  )}
                  {preview.availableSlots > 0 && (
                    <Row label="Position slots free" value={String(preview.availableSlots)} />
                  )}
                </div>
              </div>

              {preview.canPlace && (
                <p className="text-xs text-gray-400">
                  A limit order at ₹{fmt(signal.entryPrice)} will be placed via Zerodha.
                  A GTT target order is set automatically on fill.
                </p>
              )}
            </div>
          )}

          {place.isError && (
            <p className="mt-3 text-sm text-red-600">
              {(place.error as any)?.response?.data?.error ?? 'Order placement failed'}
            </p>
          )}
        </div>

        {/* Footer */}
        <div className="flex items-center justify-end gap-3 border-t border-gray-100 px-6 py-4">
          <button onClick={onClose}
            className="rounded-lg border border-gray-200 px-4 py-2 text-sm text-gray-600 hover:bg-gray-50">
            Cancel
          </button>
          <button
            onClick={() => place.mutate()}
            disabled={!preview?.canPlace || place.isPending || isLoading}
            className="rounded-lg bg-accent-fill px-4 py-2 text-sm font-medium text-white
                       hover:bg-accent-fill-hover disabled:cursor-not-allowed disabled:opacity-50">
            {place.isPending
              ? 'Placing…'
              : preview?.canPlace
                ? `Confirm — Buy ${preview.estimatedQty} shares`
                : 'Cannot Place Order'}
          </button>
        </div>
      </div>
    </div>
  )
}

// ── Record Manual Order Modal ─────────────────────────────────────────────────
// Distinct from PlaceOrderModal: this NEVER places an order via Zerodha. It only
// records a trade the user already executed themselves, directly in Kite.

interface RecordManualOrderModalProps {
  signal: Signal
  onClose: () => void
  onSuccess: (msg: string) => void
}

export function RecordManualOrderModal({ signal, onClose, onSuccess }: RecordManualOrderModalProps) {
  const qc = useQueryClient()
  const [quantity, setQuantity] = useState('')
  const [avgPrice, setAvgPrice] = useState(String(signal.entryPrice))

  const record = useMutation({
    mutationFn: () => api.post(`/portfolio/signals/${signal.id}/manual-order`, {
      quantity: Number(quantity),
      avgPrice: Number(avgPrice),
    }),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['signals'] })
      qc.invalidateQueries({ queryKey: ['signals-quotes'] })
      qc.invalidateQueries({ queryKey: ['positions'] })
      onSuccess(`Recorded manual trade — ${signal.symbol} · ${quantity} shares @ ₹${fmt(Number(avgPrice))}. Tracking started.`)
      onClose()
    },
  })

  const qtyValid = Number(quantity) > 0
  const priceValid = Number(avgPrice) > 0

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/40 p-4"
         onClick={e => { if (e.target === e.currentTarget) onClose() }}>
      <div className="w-full max-w-md rounded-2xl border border-amber-200 bg-surface shadow-xl">

        {/* Header */}
        <div className="flex items-center justify-between border-b border-gray-100 px-6 py-4">
          <div>
            <p className="text-xs font-medium uppercase tracking-wide text-amber-600">Record Manual Order</p>
            <h2 className="text-lg font-semibold text-gray-900">{signal.symbol}</h2>
          </div>
          <button onClick={onClose}
            className="rounded-lg p-1.5 text-gray-400 hover:bg-gray-100 hover:text-gray-600">
            <svg className="h-4 w-4" viewBox="0 0 20 20" fill="currentColor">
              <path fillRule="evenodd" d="M4.293 4.293a1 1 0 011.414 0L10 8.586l4.293-4.293a1 1 0 111.414 1.414L11.414 10l4.293 4.293a1 1 0 01-1.414 1.414L10 11.414l-4.293 4.293a1 1 0 01-1.414-1.414L8.586 10 4.293 5.707a1 1 0 010-1.414z" clipRule="evenodd" />
            </svg>
          </button>
        </div>

        <div className="px-6 py-5">
          {/* Disclaimer — never let this look like "Place Order" */}
          <div className="mb-4 flex items-start gap-2 rounded-lg border border-amber-200 bg-amber-50 px-4 py-3">
            <svg className="mt-0.5 h-4 w-4 flex-shrink-0 text-amber-500" viewBox="0 0 20 20" fill="currentColor">
              <path fillRule="evenodd" d="M8.257 3.099c.765-1.36 2.722-1.36 3.486 0l5.58 9.92c.75 1.334-.213 2.98-1.742 2.98H4.42c-1.53 0-2.493-1.646-1.743-2.98l5.58-9.92zM11 13a1 1 0 11-2 0 1 1 0 012 0zm-1-8a1 1 0 00-1 1v3a1 1 0 002 0V6a1 1 0 00-1-1z" clipRule="evenodd" />
            </svg>
            <p className="text-sm text-amber-800">
              This does <strong>not</strong> place an order in Zerodha. Only use this after you've already
              bought the shares yourself in Kite — it just starts tracking the position here
              (target and stop-loss will still be managed automatically from here on).
            </p>
          </div>

          <div className="space-y-4">
            <div>
              <label className="mb-1 block text-sm font-medium text-gray-700">Filled quantity</label>
              <input type="number" min={1} step={1} value={quantity}
                onChange={e => setQuantity(e.target.value)} placeholder="e.g. 4"
                className="w-full rounded-md border border-gray-200 px-3 py-2 text-sm focus:border-amber-400 focus:outline-none focus:ring-1 focus:ring-amber-400" />
            </div>
            <div>
              <label className="mb-1 block text-sm font-medium text-gray-700">Average fill price (₹)</label>
              <input type="number" min={0} step={0.01} value={avgPrice}
                onChange={e => setAvgPrice(e.target.value)}
                className="w-full rounded-md border border-gray-200 px-3 py-2 text-sm focus:border-amber-400 focus:outline-none focus:ring-1 focus:ring-amber-400" />
            </div>
          </div>

          {record.isError && (
            <p className="mt-3 text-sm text-red-600">
              {(record.error as any)?.response?.data?.error ?? 'Could not record manual order'}
            </p>
          )}
        </div>

        {/* Footer */}
        <div className="flex items-center justify-end gap-3 border-t border-gray-100 px-6 py-4">
          <button onClick={onClose}
            className="rounded-lg border border-gray-200 px-4 py-2 text-sm text-gray-600 hover:bg-gray-50">
            Cancel
          </button>
          <button
            onClick={() => record.mutate()}
            disabled={!qtyValid || !priceValid || record.isPending}
            className="rounded-lg bg-amber-fill px-4 py-2 text-sm font-medium text-white
                       hover:bg-amber-fill-hover disabled:cursor-not-allowed disabled:opacity-50">
            {record.isPending ? 'Recording…' : 'Record Trade'}
          </button>
        </div>
      </div>
    </div>
  )
}

function Row({ label, value, highlight = false, danger = false, sub }: { label: string; value: string; highlight?: boolean; danger?: boolean; sub?: string }) {
  return (
    <div className="flex items-center justify-between px-4 py-2.5">
      <span className="text-xs text-gray-500">{label}</span>
      <div className="flex items-baseline gap-1.5">
        <span className={`text-sm font-medium ${danger ? 'text-red-600' : highlight ? 'text-accent-700' : 'text-gray-700'}`}>{value}</span>
        {sub && <span className="text-xs text-red-400">{sub}</span>}
      </div>
    </div>
  )
}
