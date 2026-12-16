import { describe, it, expect, beforeEach } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { InstagramPage } from '../pages/InstagramPage'
import { renderWithAuth, ADMIN_USER, REGULAR_USER } from './helpers'
import api from '../lib/api'
import { igTrade } from './instagramFixtures'

vi.mock('../lib/api', () => ({
  default: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() },
}))

const mockGet = () => api.get as ReturnType<typeof vi.fn>
const mockPost = () => api.post as ReturnType<typeof vi.fn>

const READY = igTrade({ id: 1, symbol: 'FORTIS' })
const IN_SIGNALS = igTrade({ id: 2, symbol: 'TCS', signalId: 9, signalStatus: 'ACTIVE' })
const NO_TARGET = igTrade({ id: 3, symbol: 'INFY', targets: [] })

function mockTrades(trades = [READY, IN_SIGNALS, NO_TARGET], quotes = [{ symbol: 'FORTIS', ltp: 104 }]) {
  mockGet().mockImplementation((url: string) => {
    if (url === '/instagram/trades') return Promise.resolve({ data: { data: trades } })
    if (url === '/instagram/quotes') return Promise.resolve({ data: { data: quotes } })
    return Promise.reject(new Error(`Unexpected GET ${url}`))
  })
}

function rowFor(symbol: string) {
  return screen.getByText(symbol).closest('tr') as HTMLElement
}

beforeEach(() => {
  vi.clearAllMocks()
})

describe('InstagramPage', () => {
  it('shows each setup with levels, final-target R:R and signal state', async () => {
    mockTrades()
    renderWithAuth(<InstagramPage />, { user: ADMIN_USER })

    await screen.findByText('FORTIS')
    const fortis = rowFor('FORTIS')
    expect(within(fortis).getByText('110 / 130')).toBeInTheDocument()
    expect(within(fortis).getByText('3.0')).toBeInTheDocument()
    expect(within(rowFor('TCS')).getByText('In signals')).toBeInTheDocument()
    expect(screen.getByText('Setups').nextSibling).toHaveTextContent('3')
  })

  it('shows the current price and its distance from entry, or a dash when unavailable', async () => {
    mockTrades()
    renderWithAuth(<InstagramPage />, { user: ADMIN_USER })

    await screen.findByText('FORTIS')
    expect(await within(rowFor('FORTIS')).findByText('104')).toBeInTheDocument()
    expect(within(rowFor('FORTIS')).getByText('+4.0%')).toBeInTheDocument()
    expect(within(rowFor('TCS')).getAllByText('–').length).toBeGreaterThan(0)
    expect(mockGet()).toHaveBeenCalledWith('/instagram/quotes')
  })

  it('does not fetch prices when there are no setups', async () => {
    mockTrades([])
    renderWithAuth(<InstagramPage />, { user: ADMIN_USER })

    await screen.findByText(/No Instagram setups yet/)
    expect(mockGet()).not.toHaveBeenCalledWith('/instagram/quotes')
  })

  it('disables selection for setups already in signals or missing levels', async () => {
    mockTrades()
    renderWithAuth(<InstagramPage />, { user: ADMIN_USER })

    await screen.findByText('FORTIS')
    expect(screen.getByLabelText('Select FORTIS')).toBeEnabled()
    expect(screen.getByLabelText('Select TCS')).toBeDisabled()
    expect(screen.getByLabelText('Select INFY')).toBeDisabled()
    expect(screen.getByRole('button', { name: 'Add to signals' })).toBeDisabled()
  })

  it('adds the selected setups to signals and reports failures', async () => {
    mockTrades()
    mockPost().mockResolvedValue({
      data: { data: { results: [{ instagramTradeId: 1, symbol: 'FORTIS', added: false, signalId: null,
        error: "'FORTIS' is not a valid NSE equity symbol." }] } },
    })
    renderWithAuth(<InstagramPage />, { user: ADMIN_USER })
    const user = userEvent.setup()

    await user.click(await screen.findByLabelText('Select FORTIS'))
    await user.click(screen.getByRole('button', { name: 'Add 1 to signals' }))

    expect(mockPost()).toHaveBeenCalledWith('/instagram/trades/add-to-signals', { ids: [1] })
    expect(await screen.findByText('Added 0 signals, 1 failed')).toBeInTheDocument()
    expect(screen.getByText("FORTIS: 'FORTIS' is not a valid NSE equity symbol.")).toBeInTheDocument()
  })

  it('select-all picks only addable visible setups', async () => {
    mockTrades()
    mockPost().mockResolvedValue({ data: { data: { results: [] } } })
    renderWithAuth(<InstagramPage />, { user: ADMIN_USER })
    const user = userEvent.setup()

    await user.click(await screen.findByLabelText('Select all addable'))
    await user.click(screen.getByRole('button', { name: 'Add 1 to signals' }))

    expect(mockPost()).toHaveBeenCalledWith('/instagram/trades/add-to-signals', { ids: [1] })
  })

  it('imports a Breakout Desk export file and shows the counts', async () => {
    mockTrades([])
    mockPost().mockResolvedValue({ data: { data: { added: 2, updated: 1, unchanged: 0, skipped: 0 } } })
    renderWithAuth(<InstagramPage />, { user: ADMIN_USER })
    const user = userEvent.setup()
    expect(await screen.findByText(/No Instagram setups yet/)).toBeInTheDocument()

    const body = { format: 'breakout-desk-trades', version: 1, trades: [] }
    const file = new File([JSON.stringify(body)], 'export.json', { type: 'application/json' })
    await user.upload(screen.getByTestId('import-file'), file)

    await waitFor(() => expect(mockPost()).toHaveBeenCalledWith('/instagram/import', body))
    expect(await screen.findByText('Imported: 2 new, 1 updated, 0 unchanged')).toBeInTheDocument()
  })

  it('refuses a file that is not a Breakout Desk export without calling the API', async () => {
    mockTrades([])
    renderWithAuth(<InstagramPage />, { user: ADMIN_USER })
    const user = userEvent.setup()

    const file = new File(['{"hello":1}'], 'other.json', { type: 'application/json' })
    await user.upload(await screen.findByTestId('import-file'), file)

    expect(await screen.findByText(/Not a Breakout Desk export/)).toBeInTheDocument()
    expect(mockPost()).not.toHaveBeenCalled()
  })

  it('opens the detail drawer with the post link when a row is clicked', async () => {
    mockTrades()
    renderWithAuth(<InstagramPage />, { user: ADMIN_USER })
    const user = userEvent.setup()

    await user.click(await screen.findByText('FORTIS'))

    const drawer = screen.getByRole('dialog', { name: 'FORTIS details' })
    expect(within(drawer).getByText('Open the Instagram post ↗')).toHaveAttribute('href', 'https://www.instagram.com/p/ABC/')
    await user.keyboard('{Escape}')
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })

  it('hides import and add-to-signals from regular users (signals are shared)', async () => {
    renderWithAuth(<InstagramPage />, { user: REGULAR_USER })

    await waitFor(() => expect(api.get).toHaveBeenCalledWith('/instagram/trades'))
    expect(screen.queryByTestId('import-file')).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /to signals/ })).not.toBeInTheDocument()
  })
})
