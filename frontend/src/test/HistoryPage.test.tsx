import { describe, it, expect, beforeEach } from 'vitest'
import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HistoryPage } from '../pages/HistoryPage'
import { renderWithAuth, REGULAR_USER } from './helpers'
import api from '../lib/api'
import type { Position } from '../lib/types'
import { HISTORY_COLUMNS_STORAGE_KEY } from '../lib/historyColumns'

vi.mock('../lib/api', () => ({ default: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() } }))

function closed(overrides: Partial<Position>): Position {
  return {
    id: 1, symbol: 'RELIANCE', quantity: 10, avgEntryPrice: 100, entryOrderId: null, gttOrderId: null,
    status: 'CLOSED_TARGET', entrySource: 'AUTO', openedAt: '2026-11-01T04:00:00Z', closedAt: '2026-11-04T09:00:00Z',
    realisedPnl: 200, signalId: 1, signalEntryPrice: 100, signalStopLoss: 90, signalTarget: 120, breakevenSl: null,
    ...overrides,
  }
}

const POSITIONS = [
  closed({ id: 1, symbol: 'TCS', realisedPnl: 300 }),
  closed({ id: 2, symbol: 'INFY', status: 'CLOSED_SL', realisedPnl: -100, closedAt: '2026-11-06T09:00:00Z' }),
  closed({ id: 3, symbol: 'BEL', status: 'ACTIVE', closedAt: null, realisedPnl: null }),
]

const symbols = () => Array.from(document.querySelectorAll('table tbody tr')).map(tr => tr.querySelector('td')?.textContent)

beforeEach(() => {
  vi.clearAllMocks()
  localStorage.clear()
  ;(api.get as ReturnType<typeof vi.fn>).mockResolvedValue({ data: POSITIONS })
})

describe('HistoryPage', () => {
  it('shows trade statistics and the new Return and Held columns', async () => {
    renderWithAuth(<HistoryPage />, { user: REGULAR_USER })
    await screen.findByText('TCS')

    const strip = screen.getByRole('region', { name: 'Summary' })
    expect(strip).toHaveTextContent('Realised P&L+₹200.00')
    expect(strip).toHaveTextContent('Win rate50%')
    expect(strip).toHaveTextContent('Profit factor3.00')
    const headers = Array.from(document.querySelectorAll('table thead th')).map(th => th.textContent)
    expect(headers).toEqual(['Symbol', 'Qty', 'Avg Entry', 'P&L', 'Return', 'Held', 'Outcome', 'Closed'])
    expect(symbols()).toEqual(['INFY', 'TCS'])
  })

  it('adds the new columns to a column order saved before they existed', async () => {
    localStorage.setItem(HISTORY_COLUMNS_STORAGE_KEY, JSON.stringify(['closed', 'qty', 'avgEntry', 'pnl', 'outcome']))
    renderWithAuth(<HistoryPage />, { user: REGULAR_USER })
    await screen.findByText('TCS')

    const headers = Array.from(document.querySelectorAll('table thead th')).map(th => th.textContent)
    expect(headers).toEqual(['Symbol', 'Closed', 'Qty', 'Avg Entry', 'P&L', 'Return', 'Held', 'Outcome'])
  })

  it('filters by outcome and sorts by P&L', async () => {
    renderWithAuth(<HistoryPage />, { user: REGULAR_USER })
    await screen.findByText('TCS')

    await userEvent.selectOptions(screen.getByRole('combobox', { name: 'Sort' }), 'best')
    expect(symbols()).toEqual(['TCS', 'INFY'])
    await userEvent.selectOptions(screen.getByRole('combobox', { name: 'Outcome' }), 'CLOSED_SL')
    expect(symbols()).toEqual(['INFY'])
  })

  it('opens a details drawer for a closed trade', async () => {
    renderWithAuth(<HistoryPage />, { user: REGULAR_USER })
    await userEvent.click(await screen.findByText('TCS'))

    const drawer = screen.getByRole('dialog', { name: 'TCS details' })
    expect(drawer).toHaveTextContent('Realised P&L+₹300.00(+30.0%)')
    expect(drawer).toHaveTextContent('Held3 days')
  })
})
