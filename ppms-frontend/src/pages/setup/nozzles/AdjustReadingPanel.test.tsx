import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { dipApi } from '../../../api/dipApi'
import type { NozzleReadingAdjustmentWithDip } from '../../../api/dipApi'
import { inventoryApi } from '../../../api/inventoryApi'
import type { TankStock } from '../../../api/inventoryApi'
import { userApi } from '../../../api/userApi'
import { useAuthStore } from '../../../store/authStore'
import { useToastStore } from '../../../store/toastStore'
import type { UserRole } from '../../../types/auth'
import { renderWithProviders } from '../../../test/renderWithProviders'
import type { NozzleDetail } from '../../../types/shift'
import { AdjustReadingPanel } from './AdjustReadingPanel'

vi.mock('../../../api/dipApi', () => ({ dipApi: { recordAdjustment: vi.fn(), getAdjustments: vi.fn() } }))
vi.mock('../../../api/inventoryApi', () => ({ inventoryApi: { getTankStocks: vi.fn(), getOpenShiftNozzles: vi.fn() } }))
vi.mock('../../../api/userApi', () => ({ userApi: { getStaff: vi.fn() } }))

const nozzle: NozzleDetail = {
  id: 21, nozzleNumber: 2, fuelType: 'PETROL', lastReading: 1000, maxMeterValue: 99_999_999.999, tankId: 4, status: 'ACTIVE',
}

const tank: TankStock = {
  tankId: 4, tankIdentifier: 'T-1', fuelType: 'PETROL', capacity: 10_000, currentStock: 5_000,
  stockPercentage: 50, lowStock: false, dipTolerance: 50, pumpId: 6,
}

const pending: NozzleReadingAdjustmentWithDip = {
  id: 9, pumpId: 6, nozzleId: 21, adjustmentType: 'RESET', fuelType: 'PETROL', previousReading: 1000,
  newReading: 0, oldMeterFinalReading: 1012.5, dispensedAfterLastClose: 12.5, newMeterMaxValue: null, dipCheckId: 3,
  reason: 'Meter serviced', recordedByUserId: 2, createdAt: '2026-11-26T08:00:00Z', status: 'PENDING_APPROVAL',
  reviewedByUserId: null, reviewedAt: null, reviewReason: null,
  dipCheck: {
    id: 3, tankIdentifier: 'T-1', measuredQuantity: 4987.5, expectedStock: 5000, variance: -12.5, dipTolerance: 50,
    status: 'WITHIN_TOLERANCE',
  },
}

const figure = (label: string) => screen.getByText(label, { selector: 'dt' }).nextElementSibling?.textContent

function signInAs(role: UserRole) {
  useAuthStore.setState({ user: { userId: 1, fullName: 'Someone', role, assignedPumpId: 6 }, isAuthenticated: true })
}

describe('AdjustReadingPanel', () => {
  beforeEach(() => {
    signInAs('OWNER')
    useToastStore.setState({ toasts: [] })
    vi.mocked(dipApi.recordAdjustment).mockReset()
    vi.mocked(dipApi.recordAdjustment).mockResolvedValue({ ...pending, status: 'APPLIED' })
    vi.mocked(dipApi.getAdjustments).mockResolvedValue([])
    vi.mocked(inventoryApi.getTankStocks).mockResolvedValue([tank])
    vi.mocked(inventoryApi.getOpenShiftNozzles).mockResolvedValue([])
    vi.mocked(userApi.getStaff).mockResolvedValue([])
  })

  it('offers only a meter replacement or a reset, never a custom reading', async () => {
    renderWithProviders(<AdjustReadingPanel pumpId={6} nozzle={nozzle} onClose={vi.fn()} />)

    expect(await screen.findByRole('button', { name: /Meter replaced/ })).toHaveAttribute('aria-pressed', 'true')
    expect(screen.getByRole('button', { name: /Meter reset to 0/ })).toBeInTheDocument()
    expect(screen.queryByText(/custom/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/₹/)).not.toBeInTheDocument()
  })

  it('shows the litres dispensed after the last shift closed as the old meter final reading is typed', async () => {
    const user = userEvent.setup()
    renderWithProviders(<AdjustReadingPanel pumpId={6} nozzle={nozzle} onClose={vi.fn()} />)

    await user.click(await screen.findByRole('button', { name: /Meter reset to 0/ }))
    expect(figure('Last closed reading')).toBe('1,000 L')
    expect(figure('Next shift starts at')).toBe('0 L')
    expect(figure('Dispensed after the last shift closed')).toBe('—')

    await user.type(screen.getByRole('spinbutton', { name: "Old meter's final reading" }), '1012.5')

    expect(figure('Dispensed after the last shift closed')).toBe('12.5 L')
  })

  it('sends an owner replacement with the new start, maximum and the dip check of the nozzle tank', async () => {
    const user = userEvent.setup()
    renderWithProviders(<AdjustReadingPanel pumpId={6} nozzle={nozzle} onClose={vi.fn()} />)

    await user.type(await screen.findByRole('spinbutton', { name: "Old meter's final reading" }), '1000')
    await user.type(screen.getByRole('spinbutton', { name: "New meter's start reading" }), '500')
    await user.type(screen.getByRole('spinbutton', { name: /New meter's maximum/ }), '999999.999')
    await user.type(screen.getByRole('spinbutton', { name: 'Dipstick reading' }), '5000')
    await user.type(screen.getByRole('textbox', { name: 'Reason' }), 'Meter replaced after fault')
    await user.click(screen.getByRole('button', { name: 'Save meter replacement' }))

    expect(dipApi.recordAdjustment).toHaveBeenCalledWith(6, 21, {
      adjustmentType: 'METER_REPLACED',
      oldMeterFinalReading: 1000,
      newMeterStartReading: 500,
      newMeterMaxValue: 999999.999,
      reason: 'Meter replaced after fault',
      dipCheck: { tankId: 4, measuredQuantity: 5000, checkedByUserId: undefined, notes: undefined, nozzleReadings: [] },
    })
  })

  it('lets a manager ask for a reset, which is sent to the owner for approval', async () => {
    signInAs('MANAGER')
    vi.mocked(dipApi.recordAdjustment).mockResolvedValue(pending)
    const user = userEvent.setup()
    renderWithProviders(<AdjustReadingPanel pumpId={6} nozzle={nozzle} onClose={vi.fn()} />)

    await user.click(await screen.findByRole('button', { name: /Meter reset to 0/ }))
    await user.type(screen.getByRole('spinbutton', { name: "Old meter's final reading" }), '1012.5')
    await user.type(screen.getByRole('spinbutton', { name: 'Dipstick reading' }), '4987.5')
    await user.type(screen.getByRole('textbox', { name: 'Reason' }), 'Meter serviced')
    await user.click(screen.getByRole('button', { name: 'Ask for approval' }))

    expect(dipApi.recordAdjustment).toHaveBeenCalledWith(6, 21, expect.objectContaining({
      adjustmentType: 'RESET', oldMeterFinalReading: 1012.5, reason: 'Meter serviced',
    }))
    expect(vi.mocked(dipApi.recordAdjustment).mock.calls[0][2]).not.toHaveProperty('newMeterStartReading')
    expect(useToastStore.getState().toasts.map(toast => toast.message)).toContain('Sent to owner for approval')
  })

  it('keeps the request back until the dip is entered', async () => {
    const user = userEvent.setup()
    renderWithProviders(<AdjustReadingPanel pumpId={6} nozzle={nozzle} onClose={vi.fn()} />)

    expect(await screen.findByRole('button', { name: 'Save meter replacement' })).toBeDisabled()
    await user.type(screen.getByRole('spinbutton', { name: 'Dipstick reading' }), '5000')
    expect(screen.getByRole('button', { name: 'Save meter replacement' })).toBeEnabled()
  })

  it('refuses an old meter final reading below the last closed reading without calling the server', async () => {
    const user = userEvent.setup()
    renderWithProviders(<AdjustReadingPanel pumpId={6} nozzle={nozzle} onClose={vi.fn()} />)

    await user.click(await screen.findByRole('button', { name: /Meter reset to 0/ }))
    await user.type(screen.getByRole('spinbutton', { name: "Old meter's final reading" }), '990')
    await user.type(screen.getByRole('spinbutton', { name: 'Dipstick reading' }), '5000')
    await user.type(screen.getByRole('textbox', { name: 'Reason' }), 'Typo')
    await user.click(screen.getByRole('button', { name: 'Reset to zero' }))

    expect(screen.getByRole('alert')).toHaveTextContent("The old meter's final reading cannot be below its last closed reading 1,000 L.")
    expect(dipApi.recordAdjustment).not.toHaveBeenCalled()
  })

  it('asks for a tank link before a nozzle without a tank can be adjusted', async () => {
    renderWithProviders(<AdjustReadingPanel pumpId={6} nozzle={{ ...nozzle, tankId: null }} onClose={vi.fn()} />)

    expect(await screen.findByRole('alert')).toHaveTextContent('This nozzle is not linked to a tank')
    expect(screen.queryByRole('button', { name: 'Save meter replacement' })).not.toBeInTheDocument()
  })

  it('lists recent adjustments with the litres dispensed after the last close and the dip result', async () => {
    vi.mocked(dipApi.getAdjustments).mockResolvedValue([pending])
    renderWithProviders(<AdjustReadingPanel pumpId={6} nozzle={nozzle} onClose={vi.fn()} />)

    expect(await screen.findByText('Pending approval')).toBeInTheDocument()
    expect(screen.getByText('Meter reset to 0 · Old meter ended at 1,012.5 · next shift from 0')).toBeInTheDocument()
    expect(screen.getByText('12.5 L dispensed after the last shift closed')).toBeInTheDocument()
    expect(screen.getByText('Dip: 4,987.5 L measured, 5,000 L expected, −12.5 L variance')).toBeInTheDocument()
  })
})
