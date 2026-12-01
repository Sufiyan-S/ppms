import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { ancillaryApi } from '../../api/ancillaryApi'
import type { AncillaryProduct } from '../../api/ancillaryApi'
import { renderWithProviders } from '../../test/renderWithProviders'
import { SetPriceDialog } from './SetPriceDialog'

vi.mock('../../api/ancillaryApi', () => ({ ancillaryApi: { getPriceHistory: vi.fn(), setPrice: vi.fn() } }))

const product = {
  id: 9, pumpId: 1, name: 'Engine Oil', brand: 'Castrol', variant: null, packageSize: 1, unitOfMeasure: 'LITRE',
  currentStockUnits: 12, lowStockThreshold: null, hsnCode: '2710', status: 'ACTIVE', fifoCostPricePerUnit: 300,
  activeFifoLots: [
    { remainingQuantity: 2, originalQuantity: 10, costPricePerUnit: 300 },
    { remainingQuantity: 10, originalQuantity: 10, costPricePerUnit: 340 },
  ],
  currentSellingPricePerUnit: 450, soldTodayUnits: 0, soldTodayAmount: 0, displayName: 'Castrol Engine Oil — 1 LITRE',
  createdAt: '2026-01-01', updatedAt: '2026-01-01',
} as AncillaryProduct

describe('SetPriceDialog', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.mocked(ancillaryApi.getPriceHistory).mockResolvedValue([])
    vi.mocked(ancillaryApi.setPrice).mockResolvedValue({
      id: 1, productId: 9, pumpId: 1, pricePerUnit: 320, effectiveFrom: '2026-11-20T00:00:00+05:30', setByUserId: 5,
    } as never)
  })

  it('warns, without blocking, when the price is below the newest stock cost and sends the day it applies from', async () => {
    const user = userEvent.setup()
    renderWithProviders(<SetPriceDialog pumpId={1} product={product} onClose={vi.fn()} />)
    const dialog = await screen.findByRole('dialog')

    await user.type(within(dialog).getByLabelText('New price per unit'), '320')
    expect(within(dialog).getByRole('status')).toHaveTextContent('below the newest stock')
    await user.type(within(dialog).getByLabelText('Effective from (optional)'), '2026-11-20')
    await user.click(within(dialog).getByRole('button', { name: 'Save price' }))

    expect(ancillaryApi.setPrice).toHaveBeenCalledWith(1, 9, { pricePerUnit: 320, effectiveFrom: '2026-11-20' })
  })

  it('shows no warning for a price above the newest stock cost and sends no day when none is picked', async () => {
    const user = userEvent.setup()
    renderWithProviders(<SetPriceDialog pumpId={1} product={product} onClose={vi.fn()} />)
    const dialog = await screen.findByRole('dialog')

    await user.type(within(dialog).getByLabelText('New price per unit'), '480')
    expect(within(dialog).queryByRole('status')).not.toBeInTheDocument()
    await user.click(within(dialog).getByRole('button', { name: 'Save price' }))

    expect(ancillaryApi.setPrice).toHaveBeenCalledWith(1, 9, { pricePerUnit: 480, effectiveFrom: undefined })
  })
})
