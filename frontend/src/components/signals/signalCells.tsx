// Cell renderers for the Signals table's customizable columns.
import type { ChangeEvent, Dispatch, ReactNode, SetStateAction } from 'react'
import type { Signal, SignalQuote, StopLossBasis } from '../../lib/types'
import type { SignalColumnKey } from '../../lib/signalsColumns'
import { diffTone, fmtLevel, fmtSignedPct, rrTone } from '../../lib/levels'
import { Badge, statusLabel, statusVariant } from '../Badge'
import { RiskLadder } from '../ui/RiskLadder'
import { SOURCE_BADGE } from './sourceBadge'

export const BASIS_OPTIONS: StopLossBasis[] = ['DAILY', 'HOURLY', 'WEEKLY']

export type EditState = {
  id: number; entryPrice: string; stopLoss: string; target: string; closingBasis: StopLossBasis; notes: string
}

export interface CellCtx {
  isEditing: boolean
  editState: EditState | null
  setEditState: Dispatch<SetStateAction<EditState | null>>
  setEdit: (k: keyof EditState) => (e: ChangeEvent<HTMLInputElement>) => void
  quote: SignalQuote | undefined
  upside: number | null
}

export const inputCls = 'w-full min-w-[5rem] rounded border border-gray-200 bg-surface px-2 py-1 text-sm font-mono focus:border-accent-400 focus:outline-none focus:ring-1 focus:ring-accent-400'

const placeholder = <span className="text-gray-300">—</span>

/** Right-aligned numeric columns, matching the Instagram table. */
export const NUMERIC_COLUMNS: ReadonlySet<SignalColumnKey> =
  new Set(['entry', 'stopLoss', 'target', 'upside', 'riskReward', 'ltp', 'vsEntry'])

function level(value: number, tone: string, editInput: ReactNode | null): ReactNode {
  return editInput ?? <span className={`font-mono ${tone}`}>{fmtLevel(Number(value))}</span>
}

export const SIGNAL_CELLS: Record<SignalColumnKey, (sig: Signal, ctx: CellCtx) => ReactNode> = {
  entry: (sig, ctx) => level(sig.entryPrice, 'text-amber-600', ctx.isEditing && ctx.editState
    ? <input aria-label="Entry price" value={ctx.editState.entryPrice} onChange={ctx.setEdit('entryPrice')} className={inputCls} />
    : null),
  stopLoss: (sig, ctx) => level(sig.stopLoss, 'text-red-600', ctx.isEditing && ctx.editState
    ? <input aria-label="Stop loss" value={ctx.editState.stopLoss} onChange={ctx.setEdit('stopLoss')} className={inputCls} />
    : null),
  slBasis: (sig, ctx) => ctx.isEditing && ctx.editState
    ? (
      <select aria-label="SL basis" value={ctx.editState.closingBasis}
        onChange={e => ctx.setEditState(prev => prev ? { ...prev, closingBasis: e.target.value as StopLossBasis } : prev)}
        className={inputCls}>
        {BASIS_OPTIONS.map(b => <option key={b} value={b}>{b}</option>)}
      </select>
    )
    : <span className="rounded border border-gray-200 px-1.5 py-0.5 font-mono text-xs text-gray-600">{sig.closingBasis}</span>,
  target: (sig, ctx) => level(sig.target, 'text-emerald-600', ctx.isEditing && ctx.editState
    ? <input aria-label="Target" value={ctx.editState.target} onChange={ctx.setEdit('target')} className={inputCls} />
    : null),
  upside: (_sig, ctx) => ctx.isEditing || ctx.upside == null
    ? placeholder
    : <span className="font-mono text-gray-700">{ctx.upside.toFixed(1)}%</span>,
  riskReward: (sig, ctx) => ctx.isEditing
    ? placeholder
    : <span className={`font-mono ${rrTone(Number(sig.riskRewardRatio))}`}>{Number(sig.riskRewardRatio).toFixed(1)}</span>,
  ltp: (sig, ctx) => !ctx.isEditing && sig.status === 'ACTIVE' && ctx.quote?.ltp != null
    ? <span className="font-mono font-medium text-gray-800">{fmtLevel(Number(ctx.quote.ltp))}</span>
    : placeholder,
  vsEntry: (sig, ctx) => !ctx.isEditing && sig.status === 'ACTIVE' && ctx.quote?.diffFromEntryPct != null
    ? (
      <span className={`inline-flex rounded px-1.5 py-0.5 font-mono text-xs font-medium ${diffTone(ctx.quote.diffFromEntryPct)}`}>
        {fmtSignedPct(Number(ctx.quote.diffFromEntryPct))}
      </span>
    )
    : placeholder,
  ladder: (sig, ctx) => ctx.isEditing
    ? placeholder
    : <RiskLadder stop={Number(sig.stopLoss)} entry={Number(sig.entryPrice)} target={Number(sig.target)} />,
  source: sig => <Badge label={SOURCE_BADGE[sig.source].label} variant={SOURCE_BADGE[sig.source].variant} />,
  status: sig => <Badge label={statusLabel(sig.status)} variant={statusVariant(sig.status)} />,
}
