import { screen, within } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { pumpApi } from '../../api/pumpApi'
import type { PumpSummary } from '../../api/pumpApi'
import { useAuthStore } from '../../store/authStore'
import { usePumpStore } from '../../store/usePumpStore'
import { renderWithProviders } from '../../test/renderWithProviders'
import SetupPage from './SetupPage'

vi.mock('../../api/pumpApi', () => ({
  pumpApi: {
    getMyPumps: vi.fn(), getSetupChecklist: vi.fn(), getCurrentPrices: vi.fn(), setFuelPrice: vi.fn(),
    getOpenNozzles: vi.fn().mockResolvedValue([]),
  },
}))

const pump: PumpSummary = {
  id: 3, name: 'Highway Pump', address: 'NH 48', maxDuCount: 4, ownerId: 1, createdAt: '2026-01-01T00:00:00Z',
  discrepancyEscalationThreshold: null, expenseApprovalThreshold: null,
  dus: [{
    id: 1, pumpId: 3, duNumber: 1, name: 'DU-1', status: 'ACTIVE',
    nozzles: [{ id: 1, nozzleNumber: 1, fuelType: 'DIESEL', lastReading: 0, maxMeterValue: 99_999, tankId: null, status: 'ACTIVE' }],
  }],
}

describe('SetupPage for a manager', () => {
  beforeEach(() => {
    useAuthStore.setState({ user: { userId: 2, fullName: 'Manager', role: 'MANAGER', assignedPumpId: 3 }, isAuthenticated: true })
    usePumpStore.setState({ selectedPumpId: 3 })
    vi.mocked(pumpApi.getMyPumps).mockResolvedValue([pump])
    vi.mocked(pumpApi.getCurrentPrices).mockResolvedValue([
      { id: 1, pumpId: 3, fuelType: 'DIESEL', pricePerUnit: 90, effectiveFrom: new Date().toISOString(), setByUserId: 1 },
    ])
    vi.mocked(pumpApi.setFuelPrice).mockResolvedValue({ splitNozzleCount: 0 } as never)
  })

  it('shows today\'s fuel prices read-only, without steps, hub, staff or a way to change a price', async () => {
    renderWithProviders(<SetupPage />, { route: '/dashboard/setup?action=set-fuel-prices' })

    const diesel = await screen.findByRole('article', { name: 'Diesel' })
    expect(await within(diesel).findByText('₹90.00')).toBeInTheDocument()
    expect(screen.queryByRole('navigation', { name: 'Setup steps' })).not.toBeInTheDocument()
    expect(screen.queryByRole('heading', { name: 'All settings' })).not.toBeInTheDocument()
    expect(screen.queryByRole('heading', { name: 'Staff' })).not.toBeInTheDocument()
    expect(within(diesel).queryByRole('spinbutton')).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Save prices' })).not.toBeInTheDocument()
    expect(pumpApi.getSetupChecklist).not.toHaveBeenCalled()
  })

  it('tells the manager to ask the owner when prices were not set today, with no Same prices button', async () => {
    vi.mocked(pumpApi.getCurrentPrices).mockResolvedValue([
      { id: 1, pumpId: 3, fuelType: 'DIESEL', pricePerUnit: 90, effectiveFrom: '2026-01-01T00:00:00Z', setByUserId: 1 },
    ])
    renderWithProviders(<SetupPage />, { route: '/dashboard/setup' })

    const alert = await screen.findByRole('status')
    expect(alert).toHaveTextContent('Fuel prices not updated today')
    expect(alert).toHaveTextContent('Ask the owner or an admin to set today\'s prices.')
    expect(screen.queryByRole('button', { name: 'Same prices' })).not.toBeInTheDocument()
    expect(pumpApi.setFuelPrice).not.toHaveBeenCalled()
  })
})
