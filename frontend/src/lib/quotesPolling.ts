/** How often the price columns refresh once every price has arrived. */
export const QUOTES_REFRESH_MS = 60_000
/** The server answers within a few seconds and finishes slow fetches in the background. */
export const QUOTES_CATCH_UP_MS = 5_000
/** Quick re-polls allowed while prices are missing, so an unlisted symbol doesn't poll forever. */
export const QUOTES_CATCH_UP_TRIES = 4

/**
 * Poll interval for a quotes query: soon after a response that is missing prices (they are
 * likely being fetched on the server right now), otherwise the regular refresh.
 */
export function quotesRefetchInterval(isIncomplete: boolean, updateCount: number): number {
  return isIncomplete && updateCount <= QUOTES_CATCH_UP_TRIES ? QUOTES_CATCH_UP_MS : QUOTES_REFRESH_MS
}
