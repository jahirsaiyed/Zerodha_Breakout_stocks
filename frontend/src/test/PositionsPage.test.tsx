import { describe, it, expect, beforeEach } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { PositionsPage } from '../pages/PositionsPage'
import { renderWithAuth, REGULAR_USER } from './helpers'
import api from '../lib/api'
import type { LivePosition, Position } from '../lib/types'
import { POSITION_ACTIVE_COLUMNS_STORAGE_KEY, POSITION_PENDING_COLUMNS_STORAGE_KEY } from '../lib/positionsColumns'

vi.mock('../lib/api', () => ({
  default: {
    get: vi.fn(),
    post: vi.fn(),
    put: vi.fn(),
    delete: vi.fn(),
  },
}))

const mockGet = () => (api.get as ReturnType<typeof vi.fn>)

const ACTIVE_POSITION: Position = {
  id: 1,
  symbol: 'RELIANCE',
  quantity: 10,
  avgEntryPrice: 2500,
  entryOrderId: null,
  gttOrderId: null,
  status: 'ACTIVE',
  entrySource: 'AUTO',
  openedAt: '2026-09-01T00:00:00Z',
  closedAt: null,
  realisedPnl: null,
  signalId: 1,
  signalEntryPrice: 2500,
  signalStopLoss: 2400,
  signalTarget: 2700,
  breakevenSl: null,
}

const PENDING_POSITION: Position = {
  ...ACTIVE_POSITION,
  id: 2,
  symbol: 'TCS',
  status: 'PENDING_ENTRY',
}

const LIVE_POSITION: LivePosition = {
  id: 1,
  symbol: 'RELIANCE',
  quantity: 10,
  avgEntryPrice: 2500,
  signalStopLoss: 2400,
  signalTarget: 2700,
  status: 'ACTIVE',
  ltp: 2550,
  unrealisedPnl: 500,
  breakevenSl: null,
}

function mockApiResponses(overrides?: { positions?: Position[]; live?: LivePosition[] }) {
  const positions = overrides?.positions ?? [ACTIVE_POSITION, PENDING_POSITION]
  const live = overrides?.live ?? [LIVE_POSITION]
  mockGet().mockImplementation((url: string) => {
    if (url === '/portfolio/positions') return Promise.resolve({ data: positions })
    if (url === '/portfolio/positions/live') return Promise.resolve({ data: live })
    return Promise.reject(new Error(`Unexpected GET ${url}`))
  })
}

function renderPositions() {
  return renderWithAuth(<PositionsPage />, { user: REGULAR_USER })
}

beforeEach(() => {
  vi.clearAllMocks()
  localStorage.clear()
})

describe('PositionsPage', () => {
  it('renders the active tab with default column order', async () => {
    mockApiResponses()
    renderPositions()

    await waitFor(() => expect(screen.getByText('RELIANCE')).toBeInTheDocument())
    const headers = Array.from(document.querySelectorAll('table thead th')).map(th => th.textContent)
    expect(headers).toEqual(['Symbol', 'Qty', 'Avg Entry', 'LTP', 'Unrealised P&L', 'Stop Loss', 'Target', 'To Stop', 'Stop · Entry · Target · R:R', 'GTT', 'Status', ''])
  })

  it('shows the risk:reward ratio beside the stop/entry/target ladder', async () => {
    mockApiResponses()
    renderPositions()

    // entry 2500, stop 2400, target 2700 → 200 / 100
    expect(await screen.findAllByText('R:R 2.0')).not.toHaveLength(0)
  })

  it('shows "No risk" once the stop has moved to breakeven', async () => {
    mockApiResponses({ positions: [{ ...ACTIVE_POSITION, breakevenSl: 2500 }], live: [{ ...LIVE_POSITION, breakevenSl: 2500 }] })
    renderPositions()

    expect(await screen.findAllByText('No risk')).not.toHaveLength(0)
  })

  it('reorders active-tab columns via the customize panel and persists the order', async () => {
    mockApiResponses()
    renderPositions()

    await waitFor(() => expect(screen.getByText('RELIANCE')).toBeInTheDocument())
    await userEvent.click(screen.getByRole('button', { name: 'Customize columns' }))
    await userEvent.click(screen.getByRole('button', { name: 'Move LTP up' }))
    await userEvent.click(document.body)

    const headers = Array.from(document.querySelectorAll('table thead th')).map(th => th.textContent)
    expect(headers.indexOf('LTP')).toBeLessThan(headers.indexOf('Avg Entry'))

    const saved = JSON.parse(localStorage.getItem(POSITION_ACTIVE_COLUMNS_STORAGE_KEY) ?? '[]')
    expect(saved.indexOf('ltp')).toBeLessThan(saved.indexOf('avgEntry'))
  })

  it('renders the pending tab with its own (smaller) default column set and no checkboxes', async () => {
    mockApiResponses()
    renderPositions()

    await waitFor(() => expect(screen.getByText('RELIANCE')).toBeInTheDocument())
    await userEvent.click(screen.getByRole('button', { name: /^pending/i }))

    await waitFor(() => expect(screen.getByText('TCS')).toBeInTheDocument())
    const headers = Array.from(document.querySelectorAll('table thead th')).map(th => th.textContent)
    expect(headers).toEqual(['Symbol', 'Qty', 'Entry Price', 'Stop Loss', 'Target', 'Stop · Entry · Target · R:R', 'Status', ''])

    await userEvent.click(screen.getByRole('button', { name: 'Customize columns' }))
    expect(screen.queryByRole('checkbox')).not.toBeInTheDocument()
  })

  it('restores a previously saved column order on load', async () => {
    localStorage.setItem(POSITION_ACTIVE_COLUMNS_STORAGE_KEY, JSON.stringify(
      ['status', 'qty', 'avgEntry', 'ltp', 'unrealisedPnl', 'stopLoss', 'target', 'gtt']
    ))
    mockApiResponses()
    renderPositions()

    await waitFor(() => expect(screen.getByText('RELIANCE')).toBeInTheDocument())
    const headers = Array.from(document.querySelectorAll('table thead th')).map(th => th.textContent)
    expect(headers[1]).toBe('Status')
  })

  it('falls back to default order when saved pending-column data is stale', async () => {
    localStorage.setItem(POSITION_PENDING_COLUMNS_STORAGE_KEY, JSON.stringify(['someRemovedKey']))
    mockApiResponses()
    renderPositions()

    await waitFor(() => expect(screen.getByText('RELIANCE')).toBeInTheDocument())
    await userEvent.click(screen.getByRole('button', { name: /^pending/i }))

    await waitFor(() => expect(screen.getByText('TCS')).toBeInTheDocument())
    const headers = Array.from(document.querySelectorAll('table thead th')).map(th => th.textContent)
    expect(headers).toEqual(['Symbol', 'Qty', 'Entry Price', 'Stop Loss', 'Target', 'Stop · Entry · Target · R:R', 'Status', ''])
  })

  it('summarises active positions: invested, unrealised P&L and money at risk to the stops', async () => {
    mockApiResponses()
    renderPositions()

    const strip = await screen.findByRole('region', { name: 'Summary' })
    await waitFor(() => expect(strip).toHaveTextContent('Unrealised P&L+₹500.00'))
    expect(strip).toHaveTextContent('Active positions1')
    expect(strip).toHaveTextContent('1 pending entry')
    expect(strip).toHaveTextContent('Invested₹25,000.00')
    expect(strip).toHaveTextContent('Lost if all stops hit₹1,000.00')
  })

  it('filters rows by symbol search', async () => {
    mockApiResponses({ positions: [ACTIVE_POSITION, { ...ACTIVE_POSITION, id: 3, symbol: 'INFY' }] })
    renderPositions()
    await screen.findByText('INFY')

    await userEvent.type(screen.getByRole('searchbox', { name: 'Search' }), 'rel')
    expect(screen.queryByText('INFY')).not.toBeInTheDocument()
    expect(screen.getByText('RELIANCE')).toBeInTheDocument()
  })

  it('opens a details drawer on row click, with live P&L and the row actions', async () => {
    mockApiResponses()
    renderPositions()
    await userEvent.click(await screen.findByText('RELIANCE'))

    const drawer = screen.getByRole('dialog', { name: 'RELIANCE details' })
    expect(drawer).toHaveTextContent('+₹500.00 (+2.0%)')
    expect(drawer).toHaveTextContent('Lost if stop is hit₹1,000.00')
    expect(within(drawer).getByRole('button', { name: 'Close' })).toBeInTheDocument()
    expect(within(drawer).getByRole('button', { name: 'Adjust Qty' })).toBeInTheDocument()
  })

  it('does not open the drawer when a row action is clicked', async () => {
    mockApiResponses()
    renderPositions()
    await screen.findByText('RELIANCE')

    await userEvent.click(screen.getByRole('button', { name: 'Adjust Qty' }))
    expect(screen.queryByRole('dialog', { name: 'RELIANCE details' })).not.toBeInTheDocument()
    expect(screen.getByText('Adjust Quantity', { selector: 'p' })).toBeInTheDocument()
  })

  it('shows a dismissible error banner when cancelling a pending entry fails', async () => {
    mockApiResponses()
    ;(api.post as ReturnType<typeof vi.fn>).mockRejectedValue({ response: { data: { error: 'Order already filled' } } })
    renderPositions()
    await screen.findByText('RELIANCE')
    await userEvent.click(screen.getByRole('button', { name: /^pending/i }))
    await screen.findByText('TCS')

    await userEvent.click(screen.getByRole('button', { name: 'Cancel' }))
    await userEvent.click(screen.getByRole('button', { name: 'Yes' }))
    expect(await screen.findByRole('status')).toHaveTextContent('Order already filled')
  })

  it('shows a card list instead of the table on a phone-sized screen', async () => {
    const original = window.matchMedia
    window.matchMedia = ((query: string) => ({
      matches: true, media: query, onchange: null,
      addEventListener: () => {}, removeEventListener: () => {},
      addListener: () => {}, removeListener: () => {}, dispatchEvent: () => false,
    })) as typeof window.matchMedia
    try {
      mockApiResponses()
      renderPositions()

      const list = await screen.findByRole('list', { name: 'Positions' })
      expect(document.querySelector('table')).toBeNull()
      expect(list).toHaveTextContent('RELIANCE')
      await userEvent.click(within(list).getByRole('button', { name: /RELIANCE/ }))
      expect(screen.getByRole('dialog', { name: 'RELIANCE details' })).toBeInTheDocument()
    } finally {
      window.matchMedia = original
    }
  })
})
