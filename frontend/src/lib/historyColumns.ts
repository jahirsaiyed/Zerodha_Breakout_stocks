export type HistoryColumnKey = 'qty' | 'avgEntry' | 'pnl' | 'returnPct' | 'held' | 'outcome' | 'closed'

export const HISTORY_COLUMN_LABELS: Record<HistoryColumnKey, string> = {
  qty: 'Qty',
  avgEntry: 'Avg Entry',
  pnl: 'P&L',
  returnPct: 'Return',
  held: 'Held',
  outcome: 'Outcome',
  closed: 'Closed',
}

export const DEFAULT_HISTORY_COLUMNS: HistoryColumnKey[] = ['qty', 'avgEntry', 'pnl', 'returnPct', 'held', 'outcome', 'closed']

export const HISTORY_COLUMNS_STORAGE_KEY = 'zbs.history.columns'
