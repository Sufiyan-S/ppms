import { screen } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { inventoryApi } from '../../api/inventoryApi'
import type { InventoryLotDetail, TankStock } from '../../api/inventoryApi'
import { renderWithProviders } from '../../test/renderWithProviders'
import { FuelLotsDialog } from './FuelLotsDialog'

vi.mock('../../api/inventoryApi', () => ({
  inventoryApi: { getActiveTankLots: vi.fn() },
}))

const tank = { tankId: 3, tankIdentifier: 'T1', fuelType: 'PETROL', currentStock: 400 } as TankStock

const lot: InventoryLotDetail = {
  id: 1, tankerDeliveryId: 7, deliveryDate: '2026-11-20T00:00:00+05:30', invoiceReference: 'INV-7',
  costPricePerUnit: 91.5, remainingQuantity: 400, originalQuantity: 1000, isDipAdjustment: false,
  status: 'ACTIVE', createdAt: '2026-11-20T09:00:00+05:30',
}

describe('FuelLotsDialog', () => {
  beforeEach(() => {
    vi.mocked(inventoryApi.getActiveTankLots).mockResolvedValue([lot])
  })

  it('shows each lot cost to a role that may see cost', async () => {
    renderWithProviders(<FuelLotsDialog pumpId={6} tank={tank} canViewCost onClose={() => {}} />)

    expect(await screen.findByText('INV-7')).toBeInTheDocument()
    expect(screen.getByRole('columnheader', { name: 'Cost price/L' })).toBeInTheDocument()
  })

  it('leaves the cost column out for a role that may not see cost', async () => {
    renderWithProviders(<FuelLotsDialog pumpId={6} tank={tank} canViewCost={false} onClose={() => {}} />)

    expect(await screen.findByText('INV-7')).toBeInTheDocument()
    expect(screen.queryByRole('columnheader', { name: 'Cost price/L' })).not.toBeInTheDocument()
    expect(screen.getByRole('columnheader', { name: 'Remaining (L)' })).toBeInTheDocument()
  })
})
