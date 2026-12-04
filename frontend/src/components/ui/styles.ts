// Class names shared by the page layouts, buttons and data tables, so every page looks the same.

export const PAGE = 'px-4 py-6 sm:px-6 lg:px-8'

export const BTN_PRIMARY =
  'rounded-lg bg-accent-fill px-3.5 py-2 text-sm font-semibold text-white shadow-sm transition-colors ' +
  'hover:bg-accent-fill-hover active:translate-y-px disabled:cursor-not-allowed disabled:bg-accent-300'
export const BTN_SECONDARY =
  'rounded-lg border border-gray-200 bg-surface px-3.5 py-2 text-sm font-medium text-gray-700 shadow-sm ' +
  'transition-colors hover:border-gray-300 hover:bg-gray-50 disabled:opacity-60'

/** Small bordered row-action buttons, tinted by intent on hover. */
const ROW_BTN = 'rounded-md border px-2.5 py-1 text-xs font-medium transition-colors'
export const ROW_BTN_NEUTRAL = `${ROW_BTN} border-gray-200 text-gray-500 hover:border-accent-200 hover:bg-accent-50 hover:text-accent-600`
export const ROW_BTN_DANGER = `${ROW_BTN} border-gray-200 text-gray-500 hover:border-red-200 hover:bg-red-50 hover:text-red-600`
export const ROW_BTN_GOOD = `${ROW_BTN} border-emerald-200 bg-emerald-50 text-emerald-700 hover:border-emerald-300 hover:bg-emerald-100`
export const ROW_BTN_WARN = `${ROW_BTN} border-amber-200 bg-surface text-amber-700 hover:border-amber-300 hover:bg-amber-50`

export const TABLE_WRAP = 'mt-4 max-h-[70vh] overflow-auto rounded-xl border border-gray-200 bg-surface'
export const THEAD =
  'sticky top-0 z-10 border-b border-gray-200 bg-gray-50 text-left text-xs font-medium uppercase tracking-wide text-gray-500'
export const TH = 'whitespace-nowrap px-3 py-2.5'
export const TD = 'whitespace-nowrap px-3 py-2.5'
/** A row that opens a details panel when clicked. */
export const ROW_CLICKABLE = 'cursor-pointer transition-colors hover:bg-accent-50/40 focus:bg-accent-50/60 focus:outline-none'
export const EMPTY = 'px-4 py-10 text-center text-sm text-gray-500'

/** Prices and levels: monospaced so digits line up. */
export const LEVEL_TONE = {
  entry: 'text-amber-600',
  stop: 'text-red-600',
  target: 'text-emerald-600',
} as const
