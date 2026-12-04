import { useEffect, useMemo, useState } from 'react'
import type { ReactNode } from 'react'
import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query'
import api from '../lib/api'
import { useIsPhone } from '../hooks/useMediaQuery'
import { PositionCards } from '../components/positions/PositionCards'
import type { LivePosition, Position } from '../lib/types'
import { Badge } from '../components/Badge'
import { CustomizePanel } from '../components/CustomizePanel'
import { loadColumnOrder, saveVisibleKeys } from '../lib/columnPrefs'
import {
  DEFAULT_POSITION_ACTIVE_COLUMNS,
  DEFAULT_POSITION_PENDING_COLUMNS,
  POSITION_ACTIVE_COLUMNS_STORAGE_KEY,
  POSITION_ACTIVE_COLUMN_LABELS,
  POSITION_PENDING_COLUMNS_STORAGE_KEY,
  POSITION_PENDING_COLUMN_LABELS,
  type PositionActiveColumnKey,
  type PositionPendingColumnKey,
} from '../lib/positionsColumns'
import { NEAR_STOP_PCT, buildRows, summarizeActive, type PositionRow, type PositionSort } from '../lib/positions'
import { fmtInr, fmtSignedInr, pnlTone } from '../lib/money'
import { fmtSignedPct } from '../lib/levels'
import {
  AdjustQuantityModal, CloseModal, ConfirmFillModal, RecordManualTradeModal,
} from '../components/positions/PositionModals'
import { ACTIVE_CELLS, NUMERIC_POSITION_COLUMNS, PENDING_CELLS } from '../components/positions/positionCells'
import { PositionDrawer } from '../components/positions/PositionDrawer'
import { NoticeBanner, apiError, type Notice } from '../components/ui/NoticeBanner'
import { PageHeader } from '../components/ui/PageHeader'
import { SummaryStrip } from '../components/ui/SummaryStrip'
import { FilterBar, FilterSelect, SearchInput } from '../components/ui/Filters'
import {
  BTN_SECONDARY, EMPTY, PAGE, ROW_BTN_DANGER, ROW_BTN_GOOD, ROW_BTN_NEUTRAL, ROW_CLICKABLE, TABLE_WRAP, TD, TH, THEAD,
} from '../components/ui/styles'

type Tab = 'ACTIVE' | 'PENDING_ENTRY'

const ACTIVE_COLUMN_OPTIONS = DEFAULT_POSITION_ACTIVE_COLUMNS.map(key => ({ key, label: POSITION_ACTIVE_COLUMN_LABELS[key] }))
const PENDING_COLUMN_OPTIONS = DEFAULT_POSITION_PENDING_COLUMNS.map(key => ({ key, label: POSITION_PENDING_COLUMN_LABELS[key] }))
const REFRESH_MS = 30_000
const NOTICE_TIMEOUT_MS = 8000

const SORT_OPTIONS: { value: PositionSort; label: string }[] = [
  { value: 'pnl', label: 'Biggest P&L' },
  { value: 'pnlPct', label: 'Best return %' },
  { value: 'nearStop', label: 'Closest to stop' },
  { value: 'newest', label: 'Newest first' },
  { value: 'symbol', label: 'Symbol A–Z' },
]

export function PositionsPage() {
  const qc = useQueryClient()
  const [tab, setTab] = useState<Tab>('ACTIVE')
  const [query, setQuery] = useState('')
  const [sort, setSort] = useState<PositionSort>('pnl')
  const [openId, setOpenId] = useState<number | null>(null)
  const isPhone = useIsPhone()
  const [closingPosition, setClosingPosition] = useState<Position | null>(null)
  const [cancelling, setCancelling] = useState<number | null>(null)
  const [confirmingFill, setConfirmingFill] = useState<Position | null>(null)
  const [recordingManualTrade, setRecordingManualTrade] = useState(false)
  const [adjustingQty, setAdjustingQty] = useState<Position | null>(null)
  const [notice, setNotice] = useState<Notice | null>(null)

  const [activeColumns, setActiveColumnsState] = useState<PositionActiveColumnKey[]>(() =>
    loadColumnOrder(POSITION_ACTIVE_COLUMNS_STORAGE_KEY, DEFAULT_POSITION_ACTIVE_COLUMNS, DEFAULT_POSITION_ACTIVE_COLUMNS))
  const [pendingColumns, setPendingColumnsState] = useState<PositionPendingColumnKey[]>(() =>
    loadColumnOrder(POSITION_PENDING_COLUMNS_STORAGE_KEY, DEFAULT_POSITION_PENDING_COLUMNS, DEFAULT_POSITION_PENDING_COLUMNS))

  // Success messages clear themselves; errors stay until dismissed.
  useEffect(() => {
    if (notice?.kind !== 'ok') return
    const timer = setTimeout(() => setNotice(null), NOTICE_TIMEOUT_MS)
    return () => clearTimeout(timer)
  }, [notice])

  const handleActiveColumnsChange = (keys: string[]) => {
    const next = keys as PositionActiveColumnKey[]
    setActiveColumnsState(next)
    saveVisibleKeys(POSITION_ACTIVE_COLUMNS_STORAGE_KEY, next)
  }
  const handlePendingColumnsChange = (keys: string[]) => {
    const next = keys as PositionPendingColumnKey[]
    setPendingColumnsState(next)
    saveVisibleKeys(POSITION_PENDING_COLUMNS_STORAGE_KEY, next)
  }

  const { data: positions = [], isLoading } = useQuery<Position[]>({
    queryKey: ['positions'],
    queryFn: () => api.get('/portfolio/positions').then(r => r.data),
    refetchInterval: REFRESH_MS,
  })

  const { data: live = [] } = useQuery<LivePosition[]>({
    queryKey: ['positions-live'],
    queryFn: () => api.get('/portfolio/positions/live').then(r => r.data),
    refetchInterval: REFRESH_MS,
  })

  const liveMap = useMemo(() => new Map(live.map(p => [p.id, p])), [live])
  const active = useMemo(() => positions.filter(p => p.status === 'ACTIVE'), [positions])
  const pending = useMemo(() => positions.filter(p => p.status === 'PENDING_ENTRY'), [positions])
  const summary = useMemo(() => summarizeActive(buildRows(active, liveMap, '', 'pnl')), [active, liveMap])
  const rows = useMemo(
    () => buildRows(tab === 'ACTIVE' ? active : pending, liveMap, query, sort),
    [tab, active, pending, liveMap, query, sort])
  const openRow = openId == null ? null : rows.find(r => r.pos.id === openId)
    ?? buildRows(positions.filter(p => p.id === openId), liveMap, '', 'pnl')[0] ?? null

  const cancel = useMutation({
    mutationFn: (id: number) => api.post(`/portfolio/positions/${id}/cancel`),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['positions'] })
      setCancelling(null)
      setNotice(null)
    },
    onError: e => setNotice({ kind: 'error', title: apiError(e, 'Failed to cancel position') }),
  })

  const showSuccess = (title: string) => setNotice({ kind: 'ok', title })
  const closeDrawerThen = (act: () => void) => () => { setOpenId(null); act() }

  /** Row and drawer actions: Adjust/Close for active positions, Confirm Fill/Cancel for pending. */
  const actionsFor = (pos: Position): ReactNode => {
    if (pos.status === 'ACTIVE') {
      return (
        <>
          <button onClick={closeDrawerThen(() => setAdjustingQty(pos))} className={ROW_BTN_NEUTRAL}>Adjust Qty</button>
          <button onClick={closeDrawerThen(() => setClosingPosition(pos))} className={ROW_BTN_DANGER}>Close</button>
        </>
      )
    }
    if (pos.status !== 'PENDING_ENTRY') return null
    if (cancelling === pos.id) {
      return (
        <>
          <span className="self-center text-xs text-gray-500">Confirm cancel?</span>
          <button onClick={() => cancel.mutate(pos.id)}
                  className="rounded-md bg-red-fill px-2.5 py-1 text-xs font-medium text-white hover:bg-red-fill-hover">Yes</button>
          <button onClick={() => setCancelling(null)}
                  className="rounded-md border border-gray-200 px-2.5 py-1 text-xs hover:bg-gray-50">No</button>
        </>
      )
    }
    return (
      <>
        <button onClick={closeDrawerThen(() => setConfirmingFill(pos))} className={ROW_BTN_GOOD}>Confirm Fill</button>
        <button onClick={() => setCancelling(pos.id)} className={ROW_BTN_DANGER}>Cancel</button>
      </>
    )
  }

  const tabCls = (t: Tab) => tab === t
    ? 'border-b-2 border-accent-500 text-accent-600 font-medium'
    : 'border-b-2 border-transparent text-gray-500 hover:text-gray-700'

  const columns: string[] = tab === 'ACTIVE' ? activeColumns : pendingColumns
  const labelOf = (key: string) => tab === 'ACTIVE'
    ? POSITION_ACTIVE_COLUMN_LABELS[key as PositionActiveColumnKey]
    : POSITION_PENDING_COLUMN_LABELS[key as PositionPendingColumnKey]
  const cellOf = (key: string, row: PositionRow) => tab === 'ACTIVE'
    ? ACTIVE_CELLS[key as PositionActiveColumnKey](row)
    : PENDING_CELLS[key as PositionPendingColumnKey](row)

  return (
    <div className={PAGE}>
      <PageHeader
        title="Positions"
        subtitle="Open positions and entry orders waiting to fill. Click a row for details."
        actions={
          <button onClick={() => setRecordingManualTrade(true)}
                  title="Record a trade you already placed manually in Zerodha — does not place an order"
                  className={`${BTN_SECONDARY} border-amber-200 text-amber-700 hover:border-amber-300 hover:bg-amber-50`}>
            Record Manual Trade
          </button>
        }
      />

      {notice && <NoticeBanner notice={notice} onDismiss={() => setNotice(null)} />}

      <SummaryStrip items={[
        { label: 'Active positions', value: String(summary.count), hint: `${pending.length} pending entry` },
        { label: 'Invested', value: fmtInr(summary.invested) },
        {
          label: 'Unrealised P&L', value: fmtSignedInr(summary.unrealisedPnl), tone: pnlTone(summary.unrealisedPnl),
          hint: summary.unrealisedPct == null ? undefined : `${fmtSignedPct(summary.unrealisedPct)} on invested`,
        },
        { label: 'Lost if all stops hit', value: fmtInr(summary.riskToStop), hint: 'from entry, at current stops' },
        {
          label: `Within ${NEAR_STOP_PCT}% of stop`, value: String(summary.nearStop),
          tone: summary.nearStop ? 'text-amber-600' : undefined,
        },
      ]} />

      <div className="mt-4 flex items-center gap-6 border-b border-gray-200">
        {(['ACTIVE', 'PENDING_ENTRY'] as Tab[]).map(t => (
          <button key={t} onClick={() => setTab(t)} className={`py-2.5 text-sm transition-colors ${tabCls(t)}`}>
            {t === 'ACTIVE' ? 'Active' : 'Pending'}
            <span className="ml-1.5 rounded-full bg-gray-100 px-1.5 py-0.5 text-xs text-gray-600">
              {t === 'ACTIVE' ? active.length : pending.length}
            </span>
          </button>
        ))}
      </div>

      <FilterBar end={tab === 'ACTIVE' ? (
        <CustomizePanel label="Customize columns" options={ACTIVE_COLUMN_OPTIONS} visibleKeys={activeColumns}
                        onChange={handleActiveColumnsChange} defaultKeys={DEFAULT_POSITION_ACTIVE_COLUMNS} reorderOnly />
      ) : (
        <CustomizePanel label="Customize columns" options={PENDING_COLUMN_OPTIONS} visibleKeys={pendingColumns}
                        onChange={handlePendingColumnsChange} defaultKeys={DEFAULT_POSITION_PENDING_COLUMNS} reorderOnly />
      )}>
        <SearchInput value={query} onChange={setQuery} />
        <FilterSelect label="Sort" value={sort} options={SORT_OPTIONS} onChange={setSort} />
      </FilterBar>

      <div className={TABLE_WRAP}>
        {isLoading ? (
          <p className={EMPTY}>Loading…</p>
        ) : rows.length === 0 ? (
          <p className={EMPTY}>
            {query ? 'No positions match the search.' : `No ${tab === 'ACTIVE' ? 'active' : 'pending'} positions`}
          </p>
        ) : isPhone ? (
          <PositionCards rows={rows} onOpen={setOpenId} />
        ) : (
          <table className="min-w-full text-sm">
            <thead className={THEAD}>
              <tr>
                <th className={TH}>Symbol</th>
                {columns.map(key => (
                  <th key={key} className={`${TH} ${NUMERIC_POSITION_COLUMNS.has(key) ? 'text-right' : ''}`}>{labelOf(key)}</th>
                ))}
                <th className={TH}></th>
              </tr>
            </thead>
            <tbody className="divide-y divide-gray-100">
              {rows.map(row => (
                <tr key={row.pos.id} tabIndex={0} className={ROW_CLICKABLE}
                    onClick={() => setOpenId(row.pos.id)}
                    onKeyDown={e => { if (e.key === 'Enter' && e.target === e.currentTarget) setOpenId(row.pos.id) }}>
                  <td className={TD}>
                    <div className="flex items-center gap-2">
                      <span className="font-semibold text-gray-900">{row.pos.symbol}</span>
                      {row.pos.entrySource === 'MANUAL' && (
                        <span title="Entered manually in Zerodha, not placed via this app">
                          <Badge label="Manual" variant="yellow" />
                        </span>
                      )}
                    </div>
                  </td>
                  {columns.map(key => (
                    <td key={key} className={`${TD} ${NUMERIC_POSITION_COLUMNS.has(key) ? 'text-right' : ''}`}>
                      {cellOf(key, row)}
                    </td>
                  ))}
                  <td className={TD} onClick={e => e.stopPropagation()}>
                    <div className="flex items-center gap-1.5">{actionsFor(row.pos)}</div>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>

      {openRow && <PositionDrawer row={openRow} onClose={() => setOpenId(null)} actions={actionsFor(openRow.pos)} />}

      {confirmingFill && (
        <ConfirmFillModal
          position={confirmingFill}
          onClose={() => setConfirmingFill(null)}
          onSuccess={() => {
            qc.invalidateQueries({ queryKey: ['positions'] })
            qc.invalidateQueries({ queryKey: ['positions-live'] })
            showSuccess(`Fill confirmed for ${confirmingFill.symbol}.`)
          }}
        />
      )}
      {recordingManualTrade && (
        <RecordManualTradeModal onClose={() => setRecordingManualTrade(false)} onSuccess={showSuccess} />
      )}
      {adjustingQty && (
        <AdjustQuantityModal position={adjustingQty} onClose={() => setAdjustingQty(null)} onSuccess={showSuccess} />
      )}
      {closingPosition && (
        <CloseModal position={closingPosition} onClose={() => setClosingPosition(null)} onSuccess={showSuccess} />
      )}
    </div>
  )
}
