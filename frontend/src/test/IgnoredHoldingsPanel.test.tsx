import { describe, it, expect, beforeEach } from 'vitest'
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { IgnoredHoldingsPanel } from '../components/settings/IgnoredHoldingsPanel'
import { renderWithAuth } from './helpers'
import api from '../lib/api'

vi.mock('../lib/api', () => ({
  default: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() },
}))

const mocked = api as unknown as Record<'get' | 'post' | 'delete', ReturnType<typeof vi.fn>>
const ok = (data: unknown) => ({ data: { success: true, data } })

beforeEach(() => {
  vi.clearAllMocks()
})

describe('IgnoredHoldingsPanel', () => {
  it('lists ignored symbols', async () => {
    mocked.get.mockResolvedValue(ok(['ITC', 'TCS']))

    renderWithAuth(<IgnoredHoldingsPanel />)

    const list = await screen.findByRole('list', { name: 'Ignored symbols' })
    expect(list).toHaveTextContent('ITC')
    expect(list).toHaveTextContent('TCS')
    expect(mocked.get).toHaveBeenCalledWith('/users/me/ignored-holdings')
  })

  it('adds an upper-cased symbol and shows the new list', async () => {
    const user = userEvent.setup()
    mocked.get.mockResolvedValue(ok([]))
    mocked.post.mockResolvedValue(ok(['INFY']))

    renderWithAuth(<IgnoredHoldingsPanel />)
    await screen.findByText('None yet.')
    await user.type(screen.getByLabelText('Symbol to ignore'), 'infy')
    await user.click(screen.getByRole('button', { name: 'Ignore' }))

    expect(mocked.post).toHaveBeenCalledWith('/users/me/ignored-holdings', { symbol: 'INFY' })
    expect(await screen.findByRole('list', { name: 'Ignored symbols' })).toHaveTextContent('INFY')
    expect(screen.getByLabelText('Symbol to ignore')).toHaveValue('')
  })

  it('removes a symbol', async () => {
    const user = userEvent.setup()
    mocked.get.mockResolvedValue(ok(['ITC']))
    mocked.delete.mockResolvedValue(ok([]))

    renderWithAuth(<IgnoredHoldingsPanel />)
    await user.click(await screen.findByRole('button', { name: 'Stop ignoring ITC' }))

    expect(mocked.delete).toHaveBeenCalledWith('/users/me/ignored-holdings/ITC')
    expect(await screen.findByText('None yet.')).toBeInTheDocument()
  })

  it('shows the server reason when a symbol is rejected', async () => {
    const user = userEvent.setup()
    mocked.get.mockResolvedValue(ok([]))
    mocked.post.mockRejectedValue({ response: { data: { error: 'Not a valid stock symbol' } } })

    renderWithAuth(<IgnoredHoldingsPanel />)
    await screen.findByText('None yet.')
    await user.type(screen.getByLabelText('Symbol to ignore'), 'in fy')
    await user.click(screen.getByRole('button', { name: 'Ignore' }))

    await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('Not a valid stock symbol'))
  })
})
