import { screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import type { BsFuelLine } from '../../api/balanceSheetApi'
import { renderWithProviders } from '../../test/renderWithProviders'
import { FuelLineRow } from './bsTableCells'

const line = {
  fuelType: 'PETROL', openingStock: 1000, closingStock: 12_000, deliveredLitres: 11_800, deliveredCost: 1_080_000,
  deliveryShortageLitres: 200, soldLitres: 800, sellingPrice: 100, expectedRevenue: 80_000, costOfGoods: 72_000,
  grossProfit: 8_000,
} as BsFuelLine

describe('FuelLineRow', () => {
  it('shows the litres that reached the tank with the shortage against the invoice apart', () => {
    renderWithProviders(<table><tbody><FuelLineRow line={line} /></tbody></table>)

    expect(screen.getByText('11,800.00 L')).toBeInTheDocument()
    expect(screen.getByText('200.00 L short of invoice')).toBeInTheDocument()
  })
})
