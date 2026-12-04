import { fmtLevel } from '../../lib/instagram'

interface RiskLadderProps {
  stop: number | null
  entry: number | null
  target: number | null
}

/** Stop · Entry · Target on one scale: red span is risk, green span is reward. */
export function RiskLadder({ stop, entry, target }: RiskLadderProps) {
  const track = <div className="absolute inset-x-0 top-1/2 h-px -translate-y-1/2 bg-gray-200" />
  if (stop == null || entry == null || target == null) {
    return <div className="relative h-3 w-32">{track}</div>
  }
  const lo = Math.min(stop, entry, target)
  const span = Math.max(stop, entry, target) - lo || 1
  const pos = (v: number) => ((v - lo) / span) * 100
  const [s, e, g] = [pos(stop), pos(entry), pos(target)]
  return (
    <div className="relative h-3 w-32" title={`Stop ${fmtLevel(stop)} · Entry ${fmtLevel(entry)} · Target ${fmtLevel(target)}`}>
      {track}
      <div className="absolute top-1/2 h-1.5 -translate-y-1/2 rounded-l-sm bg-red-400/80"
           style={{ left: `${Math.min(s, e)}%`, width: `${Math.abs(e - s)}%` }} />
      <div className="absolute top-1/2 h-1.5 -translate-y-1/2 rounded-r-sm bg-emerald-500/80"
           style={{ left: `${Math.min(e, g)}%`, width: `${Math.abs(g - e)}%` }} />
      <div className="absolute top-0 h-3 w-0.5 -translate-x-1/2 bg-amber-500" style={{ left: `${e}%` }} />
    </div>
  )
}
