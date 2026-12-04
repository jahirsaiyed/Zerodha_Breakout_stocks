import { fmtLevel } from '../../lib/levels'

interface RiskLadderProps {
  stop: number | null
  entry: number | null
  target: number | null
  /** Optional current price, drawn as a dot on the same scale. */
  mark?: number | null
}

/** Stop · Entry · Target on one scale: red span is risk, green span is reward. */
export function RiskLadder({ stop, entry, target, mark = null }: RiskLadderProps) {
  const track = <div className="absolute inset-x-0 top-1/2 h-px -translate-y-1/2 bg-gray-200" />
  if (stop == null || entry == null || target == null) {
    return <div className="relative h-3 w-32">{track}</div>
  }
  const points = mark == null ? [stop, entry, target] : [stop, entry, target, mark]
  const lo = Math.min(...points)
  const span = Math.max(...points) - lo || 1
  const pos = (v: number) => ((v - lo) / span) * 100
  const [s, e, g] = [pos(stop), pos(entry), pos(target)]
  const title = `Stop ${fmtLevel(stop)} · Entry ${fmtLevel(entry)} · Target ${fmtLevel(target)}`
    + (mark == null ? '' : ` · Now ${fmtLevel(mark)}`)
  return (
    <div className="relative h-3 w-32" title={title}>
      {track}
      <div className="absolute top-1/2 h-1.5 -translate-y-1/2 rounded-l-sm bg-red-400/80"
           style={{ left: `${Math.min(s, e)}%`, width: `${Math.abs(e - s)}%` }} />
      <div className="absolute top-1/2 h-1.5 -translate-y-1/2 rounded-r-sm bg-emerald-fill/80"
           style={{ left: `${Math.min(e, g)}%`, width: `${Math.abs(g - e)}%` }} />
      <div className="absolute top-0 h-3 w-0.5 -translate-x-1/2 bg-amber-fill" style={{ left: `${e}%` }} />
      {mark != null && (
        <div data-testid="ladder-mark"
             className="absolute top-1/2 h-2.5 w-2.5 -translate-x-1/2 -translate-y-1/2 rounded-full border-2 border-white bg-gray-900 shadow"
             style={{ left: `${pos(mark)}%` }} />
      )}
    </div>
  )
}
