export interface SignalQuote {
  signalId: number
  rank: number | null
  ltp: number | null
  diffFromEntryPct: number | null
}

export type StopLossBasis = 'DAILY' | 'HOURLY' | 'WEEKLY'

export type SignalSource = 'GOOGLE_SHEET' | 'MANUAL' | 'INSTAGRAM'

export interface Signal {
  id: number
  symbol: string
  entryPrice: number
  stopLoss: number
  target: number
  riskRewardRatio: number
  source: SignalSource
  sourceRef: string | null
  status: 'ACTIVE' | 'EXPIRED' | 'CANCELLED'
  closingBasis: StopLossBasis
  notes: string | null
  addedAt: string
  updatedAt: string
  /** A user's own recorded Kite trade: visible only to them, never auto-traded. */
  personal?: boolean
}

export interface Position {
  id: number
  symbol: string
  quantity: number
  avgEntryPrice: number | null
  entryOrderId: string | null
  gttOrderId: string | null
  status: 'PENDING_ENTRY' | 'ACTIVE' | 'CANCELLED' | 'CLOSED_TARGET' | 'CLOSED_SL' | 'CLOSED_MANUAL'
  entrySource: 'AUTO' | 'MANUAL'
  openedAt: string | null
  closedAt: string | null
  realisedPnl: number | null
  signalId: number | null
  signalEntryPrice: number | null
  signalStopLoss: number | null
  signalTarget: number | null
  breakevenSl: number | null
  /** Price the position was sold at; null while open and for older or live manual exits. */
  exitPrice?: number | null
  signalSource?: SignalSource | null
  /** Exit recorded at an estimated price (sold in Kite, no sell order to read); the owner can correct it. */
  exitPriceEstimated?: boolean
}

export interface UserConfig {
  maxPositions: number
  positionSizingMethod: 'EQUAL' | 'FIXED' | 'RISK_BASED'
  positionSizingValue: number
  orderExpiryDays: number
  telegramChatId: string | null
  zerodhaConnected: boolean
  hasTotpSecret: boolean
  hasBotToken: boolean
  botName: string | null
  botUsername: string | null
  marginUsagePercent: number
  marginUsageFixedLimit: number | null
  tradingPaused: boolean
  syncPaused: boolean
  partialProfitBookingEnabled: boolean
  partialProfitBookingPercent: number
  autoTradeInstagram: boolean
  autoAddInstagramSignals: boolean
  nearStopAlertsEnabled: boolean
}

export interface AccountSummary {
  availableMargin: number | null
  activePositions: number
  maxPositions: number
  positionSizingValue: number
}

export interface AdminUser {
  id: number
  name: string
  email: string
  role: 'USER' | 'ADMIN'
  active: boolean
  createdAt: string
  /** Last successful sign-in (web or app); null if they haven't signed in since tracking began. */
  lastLoginAt: string | null
}

export interface LivePosition {
  id: number
  symbol: string
  quantity: number
  avgEntryPrice: number | null
  signalStopLoss: number | null
  signalTarget: number | null
  status: string
  ltp: number | null
  unrealisedPnl: number | null
  breakevenSl: number | null
}

export interface Order {
  id: number
  symbol: string
  type: 'ENTRY' | 'EXIT_TARGET' | 'EXIT_SL' | 'EXIT_MANUAL' | 'ADD'
  orderKind: 'LIMIT' | 'GTT' | 'MANUAL' | string
  quantity: number
  price: number | null
  status: 'PENDING' | 'FILLED' | 'CANCELLED' | 'REJECTED'
  zerodhaOrderId: string | null
  positionId: number | null
  placedAt: string
  updatedAt: string
  /** Zerodha's reason when the order was rejected or cancelled. */
  statusMessage?: string | null
}

export interface OrderPreview {
  signalId: number
  symbol: string
  entryPrice: number
  stopLoss: number
  target: number
  riskRewardRatio: number
  estimatedQty: number
  estimatedCost: number
  availableSlots: number
  availableMargin: number | null
  canPlace: boolean
  reason: string | null
  warning: string | null
}

export interface TelegramChat {
  chatId: string
  chatTitle: string
  chatType: string
}

export interface HealthResponse {
  instrumentCacheSize: number
  instrumentCacheLoaded: boolean
  lastSyncAt: string | null
  lastSyncAdded: number
  lastSyncModified: number
  zerodhaStatuses: { userId: number; email: string; connected: boolean }[]
}

export interface InstagramTrade {
  id: number
  symbol: string
  timeframe: string | null
  chartDate: string | null
  direction: string | null
  entryLevel: number | null
  stopLoss: number | null
  stopLossNote: string | null
  targets: number[]
  potentialMovePct: number | null
  notes: string | null
  postShortcode: string
  postUrl: string | null
  postDateUtc: string | null
  imageIndex: number
  caption: string | null
  signalId: number | null
  signalStatus: Signal['status'] | null
  importedAt: string
  updatedAt: string
}

export interface InstagramImportResult {
  added: number
  updated: number
  unchanged: number
  skipped: number
}

export interface AddToSignalsItem {
  instagramTradeId: number
  symbol: string | null
  added: boolean
  signalId: number | null
  error: string | null
}

export interface AddToSignalsResult {
  results: AddToSignalsItem[]
}

export interface DeleteTradesItem {
  instagramTradeId: number
  symbol: string | null
  deleted: boolean
  error: string | null
}

export interface DeleteTradesResult {
  results: DeleteTradesItem[]
}

export interface InstagramQuote {
  symbol: string
  ltp: number
}

export interface BulkSignalItem {
  signalId: number
  symbol: string | null
  ok: boolean
  error: string | null
}

export interface BulkSignalResult {
  results: BulkSignalItem[]
}
