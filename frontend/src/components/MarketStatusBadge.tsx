import { useEffect, useState } from 'react'
import { marketStatus } from '../lib/market'

const REFRESH_MS = 30_000

/** Market open/closed (IST) and when the trading loop runs next; refreshes every 30 s. */
export function MarketStatusBadge() {
  const [now, setNow] = useState(() => new Date())
  useEffect(() => {
    const id = setInterval(() => setNow(new Date()), REFRESH_MS)
    return () => clearInterval(id)
  }, [])
  const { open, nextLoop } = marketStatus(now)

  return (
    <div role="status" aria-label="Market status" className="mx-3 mb-3 rounded-lg border border-gray-200 px-3 py-2">
      <p className="flex items-center gap-2 text-xs font-medium text-gray-800">
        <span aria-hidden className={`h-2 w-2 rounded-full ${open ? 'bg-emerald-fill' : 'bg-gray-300'}`} />
        NSE {open ? 'open' : 'closed'}
      </p>
      <p className="mt-0.5 text-[11px] text-gray-400">Next trading run {nextLoop} IST</p>
    </div>
  )
}
