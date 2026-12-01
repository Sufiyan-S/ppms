import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { inventoryApi } from '../../api/inventoryApi'
import type { OpenShiftNozzle, TankStock } from '../../api/inventoryApi'
import { userApi } from '../../api/userApi'
import { useToastStore } from '../../store/toastStore'
import { renderWithProviders } from '../../test/renderWithProviders'
import { DipCheckModal } from './DipCheckModal'

vi.mock('../../api/inventoryApi', () => ({
  inventoryApi: { getOpenShiftNozzles: vi.fn(), recordDipCheck: vi.fn() },
}))
vi.mock('../../api/userApi', () => ({ userApi: { getStaff: vi.fn() } }))

const tank: TankStock = {
  tankId: 1, tankIdentifier: 'T1', fuelType: 'PETROL', capacity: 10_000, currentStock: 1_000,
  stockPercentage: 10, lowStock: true, dipTolerance: 50, pumpId: 6,
}

const openNozzle: OpenShiftNozzle = {
  shiftId: 9, nozzleId: 21, nozzleNumber: 1, duName: 'DU-1', fuelType: 'PETROL',
  openingReading: 1000, maxMeterValue: 99_999_999.999,
}

async function nozzleField(label: string) {
  return within(await screen.findByRole('group', { name: 'Nozzle #1 · DU-1' })).getByLabelText(label)
}

function figure(label: string) {
  return screen.getByText(label, { selector: 'dt' }).nextElementSibling as HTMLElement
}

describe('DipCheckModal', () => {
  beforeEach(() => {
    vi.mocked(userApi.getStaff).mockResolvedValue([])
    vi.mocked(inventoryApi.recordDipCheck).mockResolvedValue({} as never)
    useToastStore.setState({ toasts: [] })
  })

  it('asks for the meter reading of each nozzle on an open shift and takes its sales off the expected stock', async () => {
    vi.mocked(inventoryApi.getOpenShiftNozzles).mockResolvedValue([openNozzle])
    const user = userEvent.setup()
    renderWithProviders(<DipCheckModal pumpId={6} tank={tank} onClose={vi.fn()} />)

    const reading = await nozzleField('Meter reading')
    expect(reading).toHaveAccessibleDescription('Opened at 1,000')
    await user.click(reading)
    await user.paste('1030')
    await user.click(screen.getByLabelText('Dipstick reading'))
    await user.paste('965')

    await user.click(screen.getByRole('button', { name: 'Save dip check' }))
    expect(inventoryApi.recordDipCheck).toHaveBeenCalledWith(6, {
      tankId: 1, measuredQuantity: 965, checkedByUserId: undefined, notes: undefined,
      nozzleReadings: [{ nozzleId: 21, meterReading: 1030 }],
    })
    await waitFor(() => expect(useToastStore.getState().toasts).toEqual([
      expect.objectContaining({ message: 'Dip check saved for T1', variant: 'success' }),
    ]))
  })

  it('works out the expected stock and the variance as readings are typed, and flags a shortage beyond tolerance', async () => {
    vi.mocked(inventoryApi.getOpenShiftNozzles).mockResolvedValue([openNozzle])
    const user = userEvent.setup()
    renderWithProviders(<DipCheckModal pumpId={6} tank={tank} onClose={vi.fn()} />)

    const reading = await nozzleField('Meter reading')
    expect(figure('Book stock now')).toHaveTextContent('1,000.00 L')
    expect(figure('Expected in tank')).toHaveTextContent('—')
    expect(figure('Variance')).toHaveTextContent('—')

    await user.click(reading)
    await user.paste('1030')
    await user.click(screen.getByLabelText('Dipstick reading'))
    await user.paste('965')

    expect(figure('Sold on open shifts')).toHaveTextContent('30.00 L')
    expect(figure('Expected in tank')).toHaveTextContent('970.00 L')
    expect(figure('Measured by dip')).toHaveTextContent('965.00 L')
    expect(figure('Variance')).toHaveTextContent('−5.00 L')
    expect(figure('Variance')).toHaveTextContent('Within tolerance')

    await user.clear(screen.getByLabelText('Dipstick reading'))
    await user.click(screen.getByLabelText('Dipstick reading'))
    await user.paste('900')
    expect(figure('Variance')).toHaveTextContent('−70.00 L')
    expect(figure('Variance')).toHaveTextContent('Shortage detected')
  })

  it('keeps Save unavailable and says what is still needed until the dip and meter readings are in', async () => {
    vi.mocked(inventoryApi.getOpenShiftNozzles).mockResolvedValue([openNozzle])
    const user = userEvent.setup()
    renderWithProviders(<DipCheckModal pumpId={6} tank={tank} onClose={vi.fn()} />)

    await nozzleField('Meter reading')
    const save = screen.getByRole('button', { name: 'Save dip check' })
    expect(save).toBeDisabled()
    expect(save).toHaveAccessibleDescription(/Still needed\s*Dipstick reading\s*Meter reading for 1 nozzle/)

    await user.click(screen.getByLabelText('Dipstick reading'))
    await user.paste('965')
    expect(save).toHaveAccessibleDescription(/Meter reading for 1 nozzle/)

    await user.click(await nozzleField('Meter reading'))
    await user.paste('1030')
    expect(save).toBeEnabled()
    expect(save).not.toHaveAccessibleDescription()
  })

  it('asks to confirm a dip whose variance is beyond the tank tolerance before saving it', async () => {
    vi.mocked(inventoryApi.getOpenShiftNozzles).mockResolvedValue([])
    vi.mocked(inventoryApi.recordDipCheck).mockResolvedValue({} as never)
    const user = userEvent.setup()
    renderWithProviders(<DipCheckModal pumpId={6} tank={tank} onClose={vi.fn()} />)

    await user.click(await screen.findByLabelText('Dipstick reading'))
    await user.paste('900')
    const save = screen.getByRole('button', { name: 'Save dip check' })
    expect(save).toBeDisabled()
    expect(save).toHaveAccessibleDescription(/Confirm the dip reading/)

    await user.click(screen.getByLabelText('I measured again and 900 L is right'))
    expect(save).toBeEnabled()
    await user.click(save)
    await vi.waitFor(() => expect(inventoryApi.recordDipCheck).toHaveBeenCalled())
  })

  it('takes test litres poured back since the shift opened off the sales and sends them', async () => {
    vi.mocked(inventoryApi.getOpenShiftNozzles).mockResolvedValue([openNozzle])
    vi.mocked(inventoryApi.recordDipCheck).mockResolvedValue({} as never)
    const user = userEvent.setup()
    renderWithProviders(<DipCheckModal pumpId={6} tank={tank} onClose={vi.fn()} />)

    await user.click(await nozzleField('Meter reading'))
    await user.paste('1030')
    await user.click(await nozzleField('Test litres (optional)'))
    await user.paste('5')
    await user.click(screen.getByLabelText('Dipstick reading'))
    await user.paste('975')

    expect(figure('Sold on open shifts')).toHaveTextContent('25.00 L')
    await user.click(screen.getByRole('button', { name: 'Save dip check' }))
    await vi.waitFor(() => expect(inventoryApi.recordDipCheck).toHaveBeenCalledWith(6, expect.objectContaining({
      nozzleReadings: [{ nozzleId: openNozzle.nozzleId, meterReading: 1030, testLitres: 5 }],
    })))
  })

  it('has no date to choose, because a dip check is always for today', async () => {
    vi.mocked(inventoryApi.getOpenShiftNozzles).mockResolvedValue([])
    renderWithProviders(<DipCheckModal pumpId={6} tank={tank} onClose={vi.fn()} />)

    expect(await screen.findByText(/Recorded for today/)).toBeInTheDocument()
    expect(screen.queryByLabelText('Check date')).not.toBeInTheDocument()
    expect(screen.queryByText('Current meter readings')).not.toBeInTheDocument()
  })
})
