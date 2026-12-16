import { describe, it, expect, beforeEach } from 'vitest'
import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HistoryPage } from '../pages/HistoryPage'
import { renderWithAuth, REGULAR_USER } from './helpers'
import api from '../lib/api'
import type { Position } from '../lib/types'
import { HISTORY_COLUMNS_STORAGE_KEY } from '../lib/historyColumns'

vi.mock('../lib/api', () => ({ default: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn(), patch: vi.fn() } }))

function closed(overrides: Partial<Position>): Position {
  return {
    id: 1, symbol: 'RELIANCE', quantity: 10, avgEntryPrice: 100, entryOrderId: null, gttOrderId: null,
    status: 'CLOSED_TARGET', entrySource: 'AUTO', openedAt: '2026-11-01T04:00:00Z', closedAt: '2026-11-04T09:00:00Z',
    realisedPnl: 200, signalId: 1, signalEntryPrice: 100, signalStopLoss: 90, signalTarget: 120, breakevenSl: null,
    ...overrides,
  }
}

const POSITIONS = [
  closed({ id: 1, symbol: 'TCS', realisedPnl: 300, exitPrice: 130, signalSource: 'GOOGLE_SHEET' }),
  closed({
    id: 2, symbol: 'INFY', status: 'CLOSED_SL', realisedPnl: -100, closedAt: '2026-11-06T09:00:00Z',
    exitPrice: 90, signalSource: 'INSTAGRAM',
  }),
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
    expect(headers).toEqual(['Symbol', 'Qty', 'Avg Entry', 'Exit', 'P&L', 'Return', 'R', 'Held', 'Outcome', 'Source', 'Closed'])
    expect(symbols()).toEqual(['INFY', 'TCS'])
  })

  it('adds the new columns to a column order saved before they existed', async () => {
    localStorage.setItem(HISTORY_COLUMNS_STORAGE_KEY, JSON.stringify(['closed', 'qty', 'avgEntry', 'pnl', 'outcome']))
    renderWithAuth(<HistoryPage />, { user: REGULAR_USER })
    await screen.findByText('TCS')

    const headers = Array.from(document.querySelectorAll('table thead th')).map(th => th.textContent)
    expect(headers).toEqual(['Symbol', 'Closed', 'Qty', 'Avg Entry', 'Exit', 'P&L', 'Return', 'R', 'Held', 'Outcome', 'Source'])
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

  it('compares sources and shows exit price and R for each trade', async () => {
    renderWithAuth(<HistoryPage />, { user: REGULAR_USER })
    await screen.findByText('TCS')

    const bySource = screen.getByRole('region', { name: 'Performance by source' })
    expect(bySource).toHaveTextContent('Sheet+₹300.001 trade · 100% win rate')
    expect(bySource).toHaveTextContent('Instagram-₹100.001 trade · 0% win rate')
    expect(screen.getByText('+3.00R')).toBeInTheDocument()   // (130-100)/(100-90)
    expect(screen.getByText('-1.00R')).toBeInTheDocument()
  })

  it('exports the listed trades as a CSV file', async () => {
    const createUrl = vi.fn(() => 'blob:x')
    const revokeUrl = vi.fn()
    Object.assign(URL, { createObjectURL: createUrl, revokeObjectURL: revokeUrl })
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})
    renderWithAuth(<HistoryPage />, { user: REGULAR_USER })
    await screen.findByText('TCS')

    await userEvent.click(screen.getByRole('button', { name: 'Export CSV' }))

    expect(createUrl).toHaveBeenCalledTimes(1)
    expect(click).toHaveBeenCalledTimes(1)
    expect(revokeUrl).toHaveBeenCalledWith('blob:x')
    click.mockRestore()
  })

  it('marks an estimated exit and lets the owner enter the real sell price', async () => {
    const user = userEvent.setup()
    ;(api.get as ReturnType<typeof vi.fn>).mockResolvedValue({ data: [
      closed({ id: 7, symbol: 'ITC', status: 'CLOSED_MANUAL', exitPrice: 110, realisedPnl: 100, exitPriceEstimated: true }),
    ] })
    ;(api.patch as ReturnType<typeof vi.fn>).mockResolvedValue({ data: {} })

    renderWithAuth(<HistoryPage />, { user: REGULAR_USER })
    expect(await screen.findByTitle('Estimated — open to correct')).toHaveTextContent('≈')
    await user.click(screen.getByText('ITC'))

    const drawer = screen.getByRole('dialog', { name: 'ITC details' })
    expect(drawer).toHaveTextContent('Exit price estimated')
    const save = screen.getByRole('button', { name: 'Save price' })
    expect(save).toBeDisabled()
    await user.type(screen.getByLabelText('Actual sell price'), '105.5')
    await user.click(save)

    expect(api.patch).toHaveBeenCalledWith('/portfolio/positions/7/exit-price', { exitPrice: 105.5 })
  })

  it('shows no editor for a normal exit', async () => {
    renderWithAuth(<HistoryPage />, { user: REGULAR_USER })
    await userEvent.click(await screen.findByText('TCS'))

    expect(screen.queryByRole('button', { name: 'Save price' })).not.toBeInTheDocument()
  })
})
