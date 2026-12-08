import { riskReward, rrTone } from '../../lib/levels'

interface RiskRewardTagProps {
  stop: number | null
  entry: number | null
  target: number | null
}

/** "R:R 2.0" next to a risk ladder; "No risk" once the stop is at or above entry. */
export function RiskRewardTag({ stop, entry, target }: RiskRewardTagProps) {
  if (stop == null || entry == null || target == null) return null
  if (stop >= entry) {
    return <span className="whitespace-nowrap text-xs font-medium text-emerald-600" title="Stop is at or above entry">No risk</span>
  }
  const rr = riskReward(entry, stop, target)
  if (rr == null) return null
  return (
    <span className={`whitespace-nowrap font-mono text-xs ${rrTone(rr)}`} title="Reward ÷ risk, from entry to target and stop">
      R:R {rr.toFixed(1)}
    </span>
  )
}
