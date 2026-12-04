import { describe, it, expect, beforeEach } from 'vitest'
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { OrdersPage } from '../pages/OrdersPage'
import { renderWithAuth, REGULAR_USER } from './helpers'
import api from '../lib/api'
import type { Order } from '../lib/types'

vi.mock('../lib/api', () => ({ default: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() } }))

function order(overrides: Partial<Order>): Order {
  return {
    id: 1, symbol: 'RELIANCE', type: 'ENTRY', orderKind: 'LIMIT', quantity: 10, price: 2500,
    status: 'FILLED', zerodhaOrderId: 'Z1', positionId: 1,
    placedAt: '2026-12-01T04:00:00Z', updatedAt: '2026-12-01T04:00:00Z',
    ...overrides,
  }
}

const ORDERS = [
  order({ id: 1, symbol: 'RELIANCE', placedAt: '2026-12-01T04:00:00Z' }),
  order({ id: 2, symbol: 'TCS', status: 'PENDING', zerodhaOrderId: 'Z2', placedAt: '2026-12-03T04:00:00Z' }),
  order({
    id: 3, symbol: 'INFY', type: 'EXIT_SL', status: 'REJECTED', zerodhaOrderId: null, placedAt: '2026-12-02T04:00:00Z',
    statusMessage: 'Insufficient holdings',
  }),
]

const symbols = () => Array.from(document.querySelectorAll('table tbody tr')).map(tr => tr.querySelector('td')?.textContent)

beforeEach(() => {
  vi.clearAllMocks()
  localStorage.clear()
  ;(api.get as ReturnType<typeof vi.fn>).mockResolvedValue({ data: ORDERS })
})

describe('OrdersPage', () => {
  it('lists orders newest first with a status summary', async () => {
    renderWithAuth(<OrdersPage />, { user: REGULAR_USER })
    await screen.findByText('TCS')

    expect(symbols()).toEqual(['TCS', 'INFY', 'RELIANCE'])
    const strip = screen.getByRole('region', { name: 'Summary' })
    expect(strip).toHaveTextContent('Pending1')
    expect(strip).toHaveTextContent('Filled1')
    expect(strip).toHaveTextContent('Rejected1')
    expect(strip).toHaveTextContent('All orders3')
    expect(screen.getByText('Exit (SL)', { selector: 'td span' })).toBeInTheDocument()
    expect(screen.getAllByText('₹2,500.00')).toHaveLength(3)
    expect(screen.getByText('Insufficient holdings')).toBeInTheDocument()
  })

  it('filters by status, type and search text', async () => {
    renderWithAuth(<OrdersPage />, { user: REGULAR_USER })
    await screen.findByText('TCS')

    await userEvent.selectOptions(screen.getByRole('combobox', { name: 'Status' }), 'PENDING')
    expect(symbols()).toEqual(['TCS'])

    await userEvent.selectOptions(screen.getByRole('combobox', { name: 'Status' }), '')
    await userEvent.selectOptions(screen.getByRole('combobox', { name: 'Type' }), 'EXIT_SL')
    expect(symbols()).toEqual(['INFY'])

    await userEvent.selectOptions(screen.getByRole('combobox', { name: 'Type' }), '')
    await userEvent.type(screen.getByRole('searchbox', { name: 'Search' }), 'z2')
    expect(symbols()).toEqual(['TCS'])

    await userEvent.type(screen.getByRole('searchbox', { name: 'Search' }), 'nomatch')
    await waitFor(() => expect(screen.getByText('No orders match the filters.')).toBeInTheDocument())
  })
})
