export type SignalColumnKey =
  | 'entry' | 'stopLoss' | 'slBasis' | 'target' | 'upside' | 'riskReward' | 'ltp' | 'vsEntry' | 'ladder' | 'source' | 'status'

export const SIGNAL_COLUMN_LABELS: Record<SignalColumnKey, string> = {
  entry: 'Entry',
  stopLoss: 'Stop Loss',
  slBasis: 'SL Basis',
  target: 'Target',
  upside: 'Upside',
  riskReward: 'R:R',
  ltp: 'LTP',
  vsEntry: 'vs Entry',
  ladder: 'Stop · Entry · Target',
  source: 'Source',
  status: 'Status',
}

export const DEFAULT_SIGNAL_COLUMNS: SignalColumnKey[] =
  ['entry', 'stopLoss', 'slBasis', 'target', 'upside', 'riskReward', 'ltp', 'vsEntry', 'ladder', 'source', 'status']

export const SIGNAL_COLUMNS_STORAGE_KEY = 'zbs.signals.columns'
