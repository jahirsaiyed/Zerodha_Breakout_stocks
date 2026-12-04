import { describe, it, expect } from 'vitest'
import { marketStatus } from '../lib/market'

// Times are written in UTC; IST is UTC+5:30. 2026-12-04 is a Friday.
describe('marketStatus', () => {
  it('is open during weekday hours and names the next loop slot', () => {
    expect(marketStatus(new Date('2026-12-04T04:50:00Z'))).toEqual({ open: true, nextLoop: '10:30' }) // 10:20 IST
  })

  it('is closed before the open, with the first run of the day next', () => {
    expect(marketStatus(new Date('2026-12-03T02:30:00Z'))).toEqual({ open: false, nextLoop: '09:15' }) // Thu 08:00 IST
  })

  it('still lists the 15:45 run after the close', () => {
    expect(marketStatus(new Date('2026-12-03T10:05:00Z'))).toEqual({ open: false, nextLoop: '15:45' }) // Thu 15:35 IST
  })

  it('rolls over to the next weekday after the last run', () => {
    expect(marketStatus(new Date('2026-12-03T12:00:00Z'))).toEqual({ open: false, nextLoop: 'Tomorrow 09:15' }) // Thu 17:30
    expect(marketStatus(new Date('2026-12-04T12:00:00Z'))).toEqual({ open: false, nextLoop: 'Mon 09:15' })      // Fri 17:30
    expect(marketStatus(new Date('2026-12-05T05:00:00Z'))).toEqual({ open: false, nextLoop: 'Mon 09:15' })      // Sat
  })
})
