import { describe, expect, it } from 'vitest'
import type { FuelReading, Shift } from '../../../types/shift'
import { amendedFigures, draftOf, invalidFields } from './amendFigures'

const reading: FuelReading = {
  nozzleId: 21, fuelType: 'PETROL', startReading: 1000, endReading: 1100, priceSnapshot: 100, unitsSold: 100,
  testLitres: 0, maxMeterValue: 99_999_999.999,
}

function shiftWith(fuelReading: FuelReading): Shift {
  return {
    id: 41, pumpId: 3, fuelReadings: [fuelReading], cashCollected: 10_000, cashDropped: 0, upiCollected: 0,
    cardCollected: 0, fleetCardCollected: 0, creditTotal: 0, totalAmountDue: 10_000,
  } as Shift
}

describe('amendedFigures', () => {
  it('prices the litres at each price the shift sold at, as the server does', () => {
    const shift = shiftWith({
      ...reading,
      priceSegments: [
        { startReading: 1000, pricePerUnit: 100, startsAt: '', unitsSold: null },
        { startReading: 1050, pricePerUnit: 102, startsAt: '', unitsSold: null },
      ],
    })

    expect(amendedFigures(shift, draftOf(shift)).amountDue).toBe(10_100)
  })

  it('takes the test litres off the litres sold and the amount due', () => {
    const shift = shiftWith(reading)
    const draft = { ...draftOf(shift), testLitres: { 21: '5' } }

    const figures = amendedFigures(shift, draft)

    expect(figures.litresSold).toBe(95)
    expect(figures.amountDue).toBe(9_500)
  })

  it('treats a difference within the rounding tolerance as balanced', () => {
    const shift = shiftWith(reading)
    const draft = { ...draftOf(shift), cashCollected: '9999.50' }

    expect(amendedFigures(shift, draft, 1).withinRounding).toBe(true)
    expect(amendedFigures(shift, draft, 0).withinRounding).toBe(false)
  })

  it('keeps the recorded test litres in the draft', () => {
    expect(draftOf(shiftWith({ ...reading, testLitres: 4 })).testLitres).toEqual({ 21: '4' })
  })
})

describe('invalidFields', () => {
  it('names a closing reading below the opening one and test litres above the meter litres', () => {
    const shift = shiftWith(reading)

    expect(invalidFields(shift, { ...draftOf(shift), endReadings: { 21: '990' } })).toContain('reading-21')
    expect(invalidFields(shift, { ...draftOf(shift), testLitres: { 21: '150' } })).toContain('testLitres-21')
  })
})
