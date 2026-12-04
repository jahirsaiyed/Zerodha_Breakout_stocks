import { describe, it, expect } from 'vitest'
import {
  QUOTES_CATCH_UP_MS, QUOTES_CATCH_UP_TRIES, QUOTES_REFRESH_MS, quotesRefetchInterval,
} from '../lib/quotesPolling'

describe('quotesRefetchInterval', () => {
  it('polls soon while prices are missing', () => {
    expect(quotesRefetchInterval(true, 1)).toBe(QUOTES_CATCH_UP_MS)
  })

  it('uses the regular refresh once every price is in', () => {
    expect(quotesRefetchInterval(false, 1)).toBe(QUOTES_REFRESH_MS)
  })

  it('stops quick polling after a few tries so an unavailable symbol does not poll forever', () => {
    expect(quotesRefetchInterval(true, QUOTES_CATCH_UP_TRIES + 1)).toBe(QUOTES_REFRESH_MS)
  })
})
