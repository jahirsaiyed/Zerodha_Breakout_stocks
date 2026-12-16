import { describe, it, expect, beforeEach } from 'vitest'
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { SignalsPage } from '../pages/SignalsPage'
import { renderWithAuth, ADMIN_USER, REGULAR_USER } from './helpers'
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

function mockApiResponses(overrides?: { signals?: Signal[]; quotes?: SignalQuote[]; positions?: Position[]; skips?: number[] }) {
  const skips = overrides?.skips ?? []
  const signals = overrides?.signals ?? [SIGNAL]
  const quotes = overrides?.quotes ?? [QUOTE]
  const positions = overrides?.positions ?? []
  mockGet().mockImplementation((url: string) => {
    if (url === '/signals') return Promise.resolve({ data: { data: signals } })
    if (url === '/signals/quotes') return Promise.resolve({ data: { data: quotes } })
    if (url === '/portfolio/positions') return Promise.resolve({ data: positions })
    if (url === '/signals/skips') return Promise.resolve({ data: { data: skips } })
    return Promise.reject(new Error(`Unexpected GET ${url}`))
  })
}

// Most tests cover admin features (add, edit, cancel, bulk changes); regular-user limits are tested below.
function renderSignals(user = ADMIN_USER) {
  return renderWithAuth(<SignalsPage />, { user })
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
    expect(headers).toEqual(['', '#', 'Symbol', 'Entry', 'Stop Loss', 'SL Basis', 'Target', 'Upside', 'R:R', 'LTP', 'vs Entry', 'Stop · Entry · Target', 'Source', 'Status', ''])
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
    expect(headers[3]).toBe('Status')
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

  it('shows Closed and no Trade or bulk checkbox once the user closed a position on the signal', async () => {
    mockApiResponses({ positions: [{ id: 9, signalId: 1, status: 'CLOSED_SL' } as Position] })
    renderSignals()
    await screen.findByText('RELIANCE')
    await waitFor(() => expect(screen.queryByRole('button', { name: 'Trade' })).not.toBeInTheDocument())
    expect(screen.getByText('Closed')).toBeInTheDocument()
    expect(screen.getByRole('checkbox', { name: 'Select RELIANCE' })).toBeDisabled()
  })

  it('still offers Trade when the only position on the signal was cancelled', async () => {
    mockApiResponses({ positions: [{ id: 9, signalId: 1, status: 'CANCELLED' } as Position] })
    renderSignals()
    expect(await screen.findByRole('button', { name: 'Trade' })).toBeInTheDocument()
  })

  describe('bulk actions', () => {
    const TCS: Signal = { ...SIGNAL, id: 2, symbol: 'TCS' }
    const INFY: Signal = { ...SIGNAL, id: 3, symbol: 'INFY' }
    const mockPost = () => (api.post as ReturnType<typeof vi.fn>)

    async function selectRows(...symbols: string[]) {
      await waitFor(() => expect(screen.getByText(symbols[0])).toBeInTheDocument())
      for (const s of symbols) await userEvent.click(screen.getByRole('checkbox', { name: `Select ${s}` }))
    }

    it('shows the bar only while signals are selected', async () => {
      mockApiResponses({ signals: [SIGNAL, TCS] })
      renderSignals()
      await selectRows('TCS')

      expect(screen.getByText('1 selected')).toBeInTheDocument()
      await userEvent.click(screen.getByRole('button', { name: 'Clear' }))
      expect(screen.queryByRole('region', { name: 'Bulk actions' })).not.toBeInTheDocument()
    })

    it('select-all skips signals that already have a position', async () => {
      mockApiResponses({
        signals: [SIGNAL, TCS],
        positions: [{ id: 9, signalId: 1, status: 'ACTIVE' } as Position],
      })
      renderSignals()
      await waitFor(() => expect(screen.getByText('TCS')).toBeInTheDocument())

      expect(screen.getByRole('checkbox', { name: 'Select RELIANCE' })).toBeDisabled()
      await userEvent.click(screen.getByRole('checkbox', { name: 'Select all active signals' }))
      expect(screen.getByText('1 selected')).toBeInTheDocument()
    })

    it('cancels the selected signals after confirming and reports failures', async () => {
      mockApiResponses({ signals: [SIGNAL, TCS, INFY] })
      mockPost().mockResolvedValue({ data: { data: { results: [
        { signalId: 2, symbol: 'TCS', ok: true, error: null },
        { signalId: 3, symbol: 'INFY', ok: false, error: 'has an open position' },
      ] } } })
      renderSignals()
      await selectRows('TCS', 'INFY')

      await userEvent.click(screen.getByRole('button', { name: 'Cancel 2' }))
      await userEvent.click(screen.getByRole('button', { name: 'Cancel 2 signals' }))

      expect(mockPost()).toHaveBeenCalledWith('/signals/bulk/cancel', { ids: expect.arrayContaining([2, 3]) })
      expect(await screen.findByText('Cancelled 1 signal, 1 failed')).toBeInTheDocument()
      expect(screen.getByText('INFY: has an open position')).toBeInTheDocument()
      expect(screen.getByText('1 selected')).toBeInTheDocument()
    })

    it('does nothing when the confirm dialog is dismissed', async () => {
      mockApiResponses({ signals: [SIGNAL, TCS] })
      renderSignals()
      await selectRows('TCS')

      await userEvent.click(screen.getByRole('button', { name: 'Trade 1' }))
      expect(screen.getByRole('dialog')).toHaveTextContent('Buy 1 signal in Zerodha')
      await userEvent.click(screen.getByRole('button', { name: 'Back' }))

      expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
      expect(mockPost()).not.toHaveBeenCalled()
    })

    it('places orders in the order shown on screen', async () => {
      mockApiResponses({
        signals: [SIGNAL, TCS, INFY],
        quotes: [QUOTE, { ...QUOTE, signalId: 2, rank: 3 }, { ...QUOTE, signalId: 3, rank: 2 }],
      })
      mockPost().mockResolvedValue({ data: { results: [
        { signalId: 3, symbol: 'INFY', ok: true, error: null },
        { signalId: 2, symbol: 'TCS', ok: true, error: null },
      ] } })
      renderSignals()
      await selectRows('TCS', 'INFY')

      await userEvent.click(screen.getByRole('button', { name: 'Trade 2' }))
      await userEvent.click(screen.getByRole('button', { name: 'Place 2 orders' }))

      expect(mockPost()).toHaveBeenCalledWith('/portfolio/signals/bulk/place-order', { ids: [3, 2] })
      expect(await screen.findByText('Placed 2 orders')).toBeInTheDocument()
      expect(screen.queryByRole('region', { name: 'Bulk actions' })).not.toBeInTheDocument()
    })

    it('applies a new SL basis to the selection', async () => {
      mockApiResponses({ signals: [SIGNAL, TCS] })
      mockPost().mockResolvedValue({ data: { data: { results: [{ signalId: 2, symbol: 'TCS', ok: true, error: null }] } } })
      renderSignals()
      await selectRows('TCS')

      const apply = screen.getByRole('button', { name: 'Apply' })
      expect(apply).toBeDisabled()
      await userEvent.selectOptions(screen.getByRole('combobox', { name: 'New SL basis' }), 'WEEKLY')
      await userEvent.click(apply)

      expect(mockPost()).toHaveBeenCalledWith('/signals/bulk/closing-basis', { ids: [2], closingBasis: 'WEEKLY' })
      expect(await screen.findByText('Updated 1 signal to WEEKLY SL basis')).toBeInTheDocument()
    })

    it('shows the server error when the whole request fails', async () => {
      mockApiResponses({ signals: [SIGNAL, TCS] })
      mockPost().mockRejectedValue({ response: { data: { error: 'select at most 100 signals at a time' } } })
      renderSignals()
      await selectRows('TCS')

      await userEvent.click(screen.getByRole('button', { name: 'Cancel 1' }))
      await userEvent.click(screen.getByRole('button', { name: 'Cancel 1 signal' }))

      expect(await screen.findByText('select at most 100 signals at a time')).toBeInTheDocument()
    })
  })

  it('skips auto-trade for a signal from its drawer', async () => {
    mockApiResponses()
    ;(api.post as ReturnType<typeof vi.fn>).mockResolvedValue({ data: { data: null } })
    renderSignals()

    await waitFor(() => expect(screen.getByText('RELIANCE')).toBeInTheDocument())
    await userEvent.click(screen.getByText('RELIANCE'))
    await userEvent.click(await screen.findByRole('button', { name: 'Skip auto-trade' }))

    expect(api.post).toHaveBeenCalledWith('/signals/1/skip')
  })

  it('shows a skipped signal as Skipped and lets the user allow auto-trade again', async () => {
    mockApiResponses({ skips: [1] })
    ;(api.delete as ReturnType<typeof vi.fn>).mockResolvedValue({ data: { data: null } })
    renderSignals()

    await waitFor(() => expect(screen.getByText('Skipped')).toBeInTheDocument())
    await userEvent.click(screen.getByText('RELIANCE'))
    expect(await screen.findByText('Auto-trade skipped')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Allow auto-trade' }))

    expect(api.delete).toHaveBeenCalledWith('/signals/1/skip')
  })

  it('hides add, sync, edit and cancel from regular users but keeps Trade and Skip', async () => {
    mockApiResponses()
    renderSignals(REGULAR_USER)

    await waitFor(() => expect(screen.getByText('RELIANCE')).toBeInTheDocument())
    expect(screen.queryByRole('button', { name: '+ Add Signal' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Sync Now' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Edit' })).not.toBeInTheDocument()
    expect(screen.getAllByRole('button', { name: 'Trade' }).length).toBeGreaterThan(0)

    await userEvent.click(screen.getByText('RELIANCE'))
    expect(await screen.findByRole('button', { name: 'Skip auto-trade' })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Cancel signal' })).not.toBeInTheDocument()
  })

  it('marks a personal signal and offers no skip or edit on it', async () => {
    mockApiResponses({ signals: [{ ...SIGNAL, personal: true }] })
    renderSignals()

    await waitFor(() => expect(screen.getByText('Personal')).toBeInTheDocument())
    await userEvent.click(screen.getByText('RELIANCE'))
    expect(await screen.findByText('Personal · only you')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Skip auto-trade' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Cancel signal' })).not.toBeInTheDocument()
  })
})
