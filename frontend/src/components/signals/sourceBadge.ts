import type { SignalSource } from '../../lib/types'

export const SOURCE_BADGE: Record<SignalSource, { label: string; variant: 'indigo' | 'blue' | 'yellow' }> = {
  MANUAL: { label: 'Manual', variant: 'indigo' },
  GOOGLE_SHEET: { label: 'Sheet', variant: 'blue' },
  INSTAGRAM: { label: 'Instagram', variant: 'yellow' },
}
