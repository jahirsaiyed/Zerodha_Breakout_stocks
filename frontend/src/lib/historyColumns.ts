export type HistoryColumnKey =
  'qty' | 'avgEntry' | 'exit' | 'pnl' | 'returnPct' | 'rMultiple' | 'held' | 'outcome' | 'source' | 'closed'

export const HISTORY_COLUMN_LABELS: Record<HistoryColumnKey, string> = {
  qty: 'Qty',
  avgEntry: 'Avg Entry',
  exit: 'Exit',
  pnl: 'P&L',
  returnPct: 'Return',
  rMultiple: 'R',
  held: 'Held',
  outcome: 'Outcome',
  source: 'Source',
  closed: 'Closed',
}

export const DEFAULT_HISTORY_COLUMNS: HistoryColumnKey[] = [
  'qty', 'avgEntry', 'exit', 'pnl', 'returnPct', 'rMultiple', 'held', 'outcome', 'source', 'closed',
]

export const HISTORY_COLUMNS_STORAGE_KEY = 'zbs.history.columns'
