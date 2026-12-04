// NSE market hours and the trading loop's schedule, in India time. Exchange holidays aren't known
// here, so a holiday shows as "open" during normal hours.

const IST_OFFSET_MIN = 330 // UTC+5:30, no daylight saving
const OPEN_MIN = 9 * 60 + 15
const CLOSE_MIN = 15 * 60 + 30
/** The trading loop runs at :15, :30 and :45 past each hour from 09:15 to 15:45 IST, Mon–Fri. */
const LOOP_SLOTS_MIN = [9, 10, 11, 12, 13, 14, 15].flatMap(h => [15, 30, 45].map(m => h * 60 + m))

export interface MarketStatus {
  open: boolean
  /** Next trading-loop run, as an IST clock time with a day hint, e.g. "10:30" or "Mon 09:15". */
  nextLoop: string
}

const DAY_NAMES = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat']
const isWeekday = (day: number) => day >= 1 && day <= 5

function istParts(now: Date): { day: number; minutes: number } {
  const ist = new Date(now.getTime() + IST_OFFSET_MIN * 60_000)
  return { day: ist.getUTCDay(), minutes: ist.getUTCHours() * 60 + ist.getUTCMinutes() }
}

const clock = (min: number) => `${String(Math.floor(min / 60)).padStart(2, '0')}:${String(min % 60).padStart(2, '0')}`

export function marketStatus(now: Date = new Date()): MarketStatus {
  const { day, minutes } = istParts(now)
  const open = isWeekday(day) && minutes >= OPEN_MIN && minutes < CLOSE_MIN

  const laterToday = isWeekday(day) ? LOOP_SLOTS_MIN.find(slot => slot > minutes) : undefined
  if (laterToday != null) return { open, nextLoop: clock(laterToday) }

  let next = (day + 1) % 7
  while (!isWeekday(next)) next = (next + 1) % 7
  const dayHint = next === (day + 1) % 7 ? 'Tomorrow' : DAY_NAMES[next]
  return { open, nextLoop: `${dayHint} ${clock(LOOP_SLOTS_MIN[0])}` }
}
