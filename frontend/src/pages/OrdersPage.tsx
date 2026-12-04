import { useMemo, useState } from 'react'
import type { ReactNode } from 'react'
import { useQuery } from '@tanstack/react-query'
import api from '../lib/api'
import type { Order } from '../lib/types'
import { Badge } from '../components/Badge'
import { CustomizePanel } from '../components/CustomizePanel'
import { loadColumnOrder, saveVisibleKeys } from '../lib/columnPrefs'
import {
  DEFAULT_ORDER_COLUMNS,
  ORDER_COLUMNS_STORAGE_KEY,
  ORDER_COLUMN_LABELS,
  type OrderColumnKey,
} from '../lib/ordersColumns'
import { fmtInr } from '../lib/money'
import { PageHeader } from '../components/ui/PageHeader'
import { SummaryStrip } from '../components/ui/SummaryStrip'
import { FilterBar, FilterSelect, SearchInput } from '../components/ui/Filters'
import { EMPTY, PAGE, TABLE_WRAP, TD, TH, THEAD } from '../components/ui/styles'

type Variant = Parameters<typeof Badge>[0]['variant']
type StatusFilter = Order['status'] | ''
type TypeFilter = Order['type'] | ''

const STATUS_VARIANT: Record<Order['status'], Variant> = {
  PENDING: 'yellow',
  FILLED: 'green',
  CANCELLED: 'gray',
  REJECTED: 'red',
}

/** Entries and adds in indigo/blue; exits coloured by why they happened. */
const TYPE_STYLE: Record<Order['type'], { label: string; variant: Variant }> = {
  ENTRY: { label: 'Entry', variant: 'indigo' },
  ADD: { label: 'Add Quantity', variant: 'blue' },
  EXIT_TARGET: { label: 'Exit (Target)', variant: 'green' },
  EXIT_SL: { label: 'Exit (SL)', variant: 'red' },
  EXIT_MANUAL: { label: 'Exit (Manual)', variant: 'gray' },
}

const STATUS_OPTIONS: { value: StatusFilter; label: string }[] = [
  { value: '', label: 'All statuses' },
  { value: 'PENDING', label: 'Pending' },
  { value: 'FILLED', label: 'Filled' },
  { value: 'REJECTED', label: 'Rejected' },
  { value: 'CANCELLED', label: 'Cancelled' },
]
const TYPE_OPTIONS: { value: TypeFilter; label: string }[] = [
  { value: '', label: 'All types' },
  ...(Object.keys(TYPE_STYLE) as Order['type'][]).map(t => ({ value: t, label: TYPE_STYLE[t].label })),
]

const NUMERIC = new Set<OrderColumnKey>(['qty', 'price'])
const ORDER_COLUMN_OPTIONS = DEFAULT_ORDER_COLUMNS.map(key => ({ key, label: ORDER_COLUMN_LABELS[key] }))

const COLUMN_CELLS: Record<OrderColumnKey, (o: Order) => ReactNode> = {
  type: o => {
    const style = TYPE_STYLE[o.type]
    return style ? <Badge label={style.label} variant={style.variant} /> : o.type
  },
  kind: o => <span className="font-mono text-xs text-gray-500">{o.orderKind}</span>,
  qty: o => <span className="font-mono">{o.quantity}</span>,
  price: o => <span className="font-mono">{o.price != null ? fmtInr(Number(o.price)) : '—'}</span>,
  status: o => (
    <div>
      <Badge label={o.status.charAt(0) + o.status.slice(1).toLowerCase()} variant={STATUS_VARIANT[o.status] ?? 'gray'} />
      {o.statusMessage && (
        <p className="mt-1 line-clamp-2 max-w-[16rem] whitespace-normal text-xs text-red-600" title={o.statusMessage}>
          {o.statusMessage}
        </p>
      )}
    </div>
  ),
  zerodhaId: o => <span className="font-mono text-xs text-gray-400">{o.zerodhaOrderId ?? '—'}</span>,
  placed: o => (
    <span className="font-mono text-xs text-gray-500">
      {new Date(o.placedAt).toLocaleString('en-IN', { dateStyle: 'short', timeStyle: 'short' })}
    </span>
  ),
}

export function OrdersPage() {
  const [query, setQuery] = useState('')
  const [status, setStatus] = useState<StatusFilter>('')
  const [type, setType] = useState<TypeFilter>('')
  const [columns, setColumnsState] = useState<OrderColumnKey[]>(() =>
    loadColumnOrder(ORDER_COLUMNS_STORAGE_KEY, DEFAULT_ORDER_COLUMNS, DEFAULT_ORDER_COLUMNS))

  const handleColumnsChange = (keys: string[]) => {
    const next = keys as OrderColumnKey[]
    setColumnsState(next)
    saveVisibleKeys(ORDER_COLUMNS_STORAGE_KEY, next)
  }

  const { data: orders = [], isLoading } = useQuery<Order[]>({
    queryKey: ['orders'],
    queryFn: () => api.get('/portfolio/orders').then(r => r.data),
    refetchInterval: 30_000,
  })

  const rows = useMemo(() => {
    const q = query.trim().toUpperCase()
    return orders
      .filter(o => (!q || o.symbol.toUpperCase().includes(q) || (o.zerodhaOrderId ?? '').toUpperCase().includes(q))
        && (!status || o.status === status)
        && (!type || o.type === type))
      .sort((a, b) => b.placedAt.localeCompare(a.placedAt))
  }, [orders, query, status, type])

  const count = (s: Order['status']) => orders.filter(o => o.status === s).length

  return (
    <div className={PAGE}>
      <PageHeader title="Orders" subtitle="Every entry and exit order placed through Zerodha, newest first." />

      <SummaryStrip items={[
        { label: 'Pending', value: String(count('PENDING')), tone: count('PENDING') ? 'text-amber-600' : undefined },
        { label: 'Filled', value: String(count('FILLED')) },
        { label: 'Rejected', value: String(count('REJECTED')), tone: count('REJECTED') ? 'text-red-600' : undefined },
        { label: 'All orders', value: String(orders.length) },
      ]} />

      <FilterBar end={
        <CustomizePanel label="Customize columns" options={ORDER_COLUMN_OPTIONS} visibleKeys={columns}
                        onChange={handleColumnsChange} defaultKeys={DEFAULT_ORDER_COLUMNS} reorderOnly />
      }>
        <SearchInput value={query} onChange={setQuery} placeholder="Search symbol or Zerodha ID…" />
        <FilterSelect label="Status" value={status} options={STATUS_OPTIONS} onChange={setStatus} />
        <FilterSelect label="Type" value={type} options={TYPE_OPTIONS} onChange={setType} />
      </FilterBar>

      <div className={TABLE_WRAP}>
        {isLoading ? (
          <p className={EMPTY}>Loading…</p>
        ) : orders.length === 0 ? (
          <p className={EMPTY}>No orders yet</p>
        ) : rows.length === 0 ? (
          <p className={EMPTY}>No orders match the filters.</p>
        ) : (
          <table className="min-w-full text-sm">
            <thead className={THEAD}>
              <tr>
                <th className={TH}>Symbol</th>
                {columns.map(key => (
                  <th key={key} className={`${TH} ${NUMERIC.has(key) ? 'text-right' : ''}`}>{ORDER_COLUMN_LABELS[key]}</th>
                ))}
              </tr>
            </thead>
            <tbody className="divide-y divide-gray-100">
              {rows.map(o => (
                <tr key={o.id} className={`hover:bg-gray-50/60 ${o.status === 'CANCELLED' ? 'opacity-60' : ''}`}>
                  <td className={`${TD} font-semibold text-gray-900`}>{o.symbol}</td>
                  {columns.map(key => (
                    <td key={key} className={`${TD} ${NUMERIC.has(key) ? 'text-right' : ''}`}>{COLUMN_CELLS[key](o)}</td>
                  ))}
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </div>
  )
}
