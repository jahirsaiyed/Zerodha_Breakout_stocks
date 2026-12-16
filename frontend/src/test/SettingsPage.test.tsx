import { describe, it, expect, beforeEach } from 'vitest'
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { Routes, Route } from 'react-router-dom'
import { SettingsPage } from '../pages/SettingsPage'
import { renderWithAuth, REGULAR_USER, ADMIN_USER } from './helpers'
import api from '../lib/api'
import type { UserConfig } from '../lib/types'

vi.mock('../lib/api', () => ({
  default: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() },
}))

const CONFIG: UserConfig = {
  maxPositions: 5,
  positionSizingMethod: 'EQUAL',
  positionSizingValue: 10000,
  orderExpiryDays: 1,
  telegramChatId: null,
  zerodhaConnected: true,
  hasTotpSecret: false,
  hasBotToken: false,
  botName: null,
  botUsername: null,
  marginUsagePercent: 100,
  marginUsageFixedLimit: null,
  tradingPaused: false,
  syncPaused: false,
  partialProfitBookingEnabled: true,
  partialProfitBookingPercent: 50,
  autoTradeInstagram: true,
  autoAddInstagramSignals: false,
  nearStopAlertsEnabled: true,
}

beforeEach(() => {
  vi.clearAllMocks()
  ;(api.get as ReturnType<typeof vi.fn>).mockImplementation((url: string) => {
    if (url === '/users/me/config') return Promise.resolve({ data: { data: CONFIG } })
    if (url === '/portfolio/positions/live') return Promise.resolve({ data: [] })
    if (url === '/users/me/telegram/chats') return Promise.resolve({ data: { data: [] } })
    return Promise.resolve({ data: { data: null } })
  })
  ;(api.put as ReturnType<typeof vi.fn>).mockResolvedValue({ data: { data: CONFIG } })
})

describe('SettingsPage — Instagram auto-add', () => {
  it('is off by default and switching it on saves autoAddInstagramSignals', async () => {
    renderWithAuth(<Routes><Route path="/" element={<SettingsPage />} /></Routes>, { user: ADMIN_USER })

    await userEvent.click(await screen.findByRole('button', { name: 'Trading' }))
    const toggle = await screen.findByRole('switch', { name: 'Auto-add Instagram setups to signals' })
    await waitFor(() => expect(toggle).toHaveAttribute('aria-checked', 'false'))

    await userEvent.click(toggle)

    await waitFor(() =>
      expect(api.put).toHaveBeenCalledWith('/users/me/config', { autoAddInstagramSignals: true }))
  })

  it('is not shown to regular users (it adds shared signals)', async () => {
    renderWithAuth(<Routes><Route path="/" element={<SettingsPage />} /></Routes>, { user: REGULAR_USER })

    await userEvent.click(await screen.findByRole('button', { name: 'Trading' }))
    await screen.findByRole('switch', { name: 'Auto-trade Instagram signals' })
    expect(screen.queryByRole('switch', { name: 'Auto-add Instagram setups to signals' })).not.toBeInTheDocument()
  })
})
