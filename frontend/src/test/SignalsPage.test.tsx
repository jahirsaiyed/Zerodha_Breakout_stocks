import { describe, it, expect, beforeEach } from 'vitest'
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { SignalsPage } from '../pages/SignalsPage'
import { renderWithAuth, REGULAR_USER } from './helpers'
import api from '../lib/api'
import type { Signal, SignalQuote, Position } from '../lib/types'
import { SIGNAL_COLUMNS_STORAGE_KEY } from '../lib/signalsColumns'

vi.mock('../lib/api', () => ({
  default: {
    get: vi.fn(),
    post: vi.fn(),
    put: vi.fn(),
    delete: vi.fn(),
  },
}))

const mockGet = () => (api.get as ReturnType<typeof vi.fn>)

const SIGNAL: Signal = {
  id: 1,
  symbol: 'RELIANCE',
  entryPrice: 2500,
  stopLoss: 2400,
  target: 2700,
  riskRewardRatio: 2,
  source: 'GOOGLE_SHEET',
  sourceRef: null,
  status: 'ACTIVE',
  closingBasis: 'DAILY',
  notes: null,
  addedAt: '2026-09-01T00:00:00Z',
  updatedAt: '2026-09-01T00:00:00Z',
}

const QUOTE: SignalQuote = { signalId: 1, rank: 1, ltp: 2550, diffFromEntryPct: 2.0 }

function mockApiResponses(overrides?: { signals?: Signal[]; quotes?: SignalQuote[]; positions?: Position[] }) {
  const signals = overrides?.signals ?? [SIGNAL]
  const quotes = overrides?.quotes ?? [QUOTE]
  const positions = overrides?.positions ?? []
  mockGet().mockImplementation((url: string) => {
    if (url === '/signals') return Promise.resolve({ data: { data: signals } })
    if (url === '/signals/quotes') return Promise.resolve({ data: { data: quotes } })
    if (url === '/portfolio/positions') return Promise.resolve({ data: positions })
    return Promise.reject(new Error(`Unexpected GET ${url}`))
  })
}

function renderSignals() {
  return renderWithAuth(<SignalsPage />, { user: REGULAR_USER })
}

beforeEach(() => {
  vi.clearAllMocks()
  localStorage.clear()
})

describe('SignalsPage', () => {
  it('renders the table with default column order', async () => {
    mockApiResponses()
    renderSignals()

    await waitFor(() => expect(screen.getByText('RELIANCE')).toBeInTheDocument())
    const headers = Array.from(document.querySelectorAll('table thead th')).map(th => th.textContent)
    expect(headers).toEqual(['#', 'Symbol', 'Entry', 'Stop Loss', 'SL Basis', 'Target', 'Upside', 'R:R', 'LTP', 'vs Entry', 'Stop · Entry · Target', 'Source', 'Status', ''])
  })

  it('reorders columns via the customize panel and persists the order', async () => {
    mockApiResponses()
    renderSignals()

    await waitFor(() => expect(screen.getByText('RELIANCE')).toBeInTheDocument())
    await userEvent.click(screen.getByRole('button', { name: 'Customize columns' }))
    await userEvent.click(screen.getByRole('button', { name: 'Move LTP up' }))
    await userEvent.click(document.body)

    const headers = Array.from(document.querySelectorAll('table thead th')).map(th => th.textContent)
    expect(headers.indexOf('LTP')).toBeLessThan(headers.indexOf('R:R'))

    const saved = JSON.parse(localStorage.getItem(SIGNAL_COLUMNS_STORAGE_KEY) ?? '[]')
    expect(saved.indexOf('ltp')).toBeLessThan(saved.indexOf('riskReward'))
  })

  it('keeps the edit row usable after columns are reordered — entry/stop-loss/target become inputs', async () => {
    mockApiResponses()
    renderSignals()

    await waitFor(() => expect(screen.getByText('RELIANCE')).toBeInTheDocument())

    // Reorder first: move SL Basis before Entry.
    await userEvent.click(screen.getByRole('button', { name: 'Customize columns' }))
    await userEvent.click(screen.getByRole('button', { name: 'Move SL Basis up' }))
    await userEvent.click(screen.getByRole('button', { name: 'Move SL Basis up' }))
    await userEvent.click(document.body)

    await userEvent.click(screen.getByRole('button', { name: 'Edit' }))

    // The row switches to edit mode: entry/stop-loss/target are text inputs with their values,
    // regardless of where they now sit in the column order.
    expect(screen.getByDisplayValue('2500')).toBeInTheDocument() // entryPrice
    expect(screen.getByDisplayValue('2400')).toBeInTheDocument() // stopLoss
    expect(screen.getByDisplayValue('2700')).toBeInTheDocument() // target
    // R:R / LTP / vs Entry collapse to placeholders while editing.
    expect(screen.getAllByText('—').length).toBeGreaterThanOrEqual(3)
  })

  it('restores a previously saved column order on load', async () => {
    localStorage.setItem(SIGNAL_COLUMNS_STORAGE_KEY, JSON.stringify(
      ['status', 'source', 'entry', 'stopLoss', 'slBasis', 'target', 'riskReward', 'ltp', 'vsEntry']
    ))
    mockApiResponses()
    renderSignals()

    await waitFor(() => expect(screen.getByText('RELIANCE')).toBeInTheDocument())
    const headers = Array.from(document.querySelectorAll('table thead th')).map(th => th.textContent)
    expect(headers[2]).toBe('Status')
  })

  it('shows a summary strip of active, ordered and near-entry signals', async () => {
    mockApiResponses({
      signals: [SIGNAL, { ...SIGNAL, id: 2, symbol: 'TCS', status: 'CANCELLED' }],
      positions: [{ id: 9, signalId: 1, status: 'ACTIVE' } as Position],
    })
    renderSignals()

    const strip = await screen.findByRole('region', { name: 'Summary' })
    await waitFor(() => expect(strip).toHaveTextContent('Ordered1'))
    expect(strip).toHaveTextContent('Active signals1')
    expect(strip).toHaveTextContent('Median R:R2.0')
    expect(strip).toHaveTextContent('Within ±5% of entry1')
  })

  it('filters rows by search, status and source', async () => {
    mockApiResponses({
      signals: [
        SIGNAL,
        { ...SIGNAL, id: 2, symbol: 'TCS', source: 'INSTAGRAM' },
        { ...SIGNAL, id: 3, symbol: 'ABB', status: 'CANCELLED' },
      ],
    })
    renderSignals()
    await screen.findByText('RELIANCE')

    await userEvent.type(screen.getByRole('searchbox', { name: 'Search' }), 'tcs')
    expect(screen.queryByText('RELIANCE')).not.toBeInTheDocument()
    expect(screen.getByText('TCS')).toBeInTheDocument()

    await userEvent.clear(screen.getByRole('searchbox', { name: 'Search' }))
    await userEvent.selectOptions(screen.getByRole('combobox', { name: 'Status' }), 'INACTIVE')
    expect(screen.getByText('ABB')).toBeInTheDocument()
    expect(screen.queryByText('TCS')).not.toBeInTheDocument()

    await userEvent.selectOptions(screen.getByRole('combobox', { name: 'Status' }), 'ALL')
    await userEvent.selectOptions(screen.getByRole('combobox', { name: 'Source' }), 'GOOGLE_SHEET')
    await userEvent.type(screen.getByRole('searchbox', { name: 'Search' }), 'zzz')
    expect(screen.getByText('No signals match the filters.')).toBeInTheDocument()
  })

  it('opens a details drawer when a row is clicked, and closes it on Escape', async () => {
    mockApiResponses({ signals: [{ ...SIGNAL, notes: 'Cup and handle breakout' }] })
    renderSignals()
    await userEvent.click(await screen.findByText('RELIANCE'))

    const drawer = screen.getByRole('dialog', { name: 'RELIANCE details' })
    expect(drawer).toHaveTextContent('Cup and handle breakout')
    expect(drawer).toHaveTextContent('+2.0% vs entry')

    await userEvent.keyboard('{Escape}')
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })

  it('does not open the drawer when a row action button is clicked', async () => {
    mockApiResponses()
    renderSignals()
    await screen.findByText('RELIANCE')

    await userEvent.click(screen.getByRole('button', { name: 'Edit' }))
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(screen.getByDisplayValue('2500')).toBeInTheDocument()
  })

  it('shows Ordered instead of Trade when the signal already has a position', async () => {
    mockApiResponses({ positions: [{ id: 9, signalId: 1, status: 'ACTIVE' } as Position] })
    renderSignals()
    await screen.findByText('RELIANCE')
    await waitFor(() => expect(screen.queryByRole('button', { name: 'Trade' })).not.toBeInTheDocument())
  })
})
