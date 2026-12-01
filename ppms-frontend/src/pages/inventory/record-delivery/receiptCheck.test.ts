import { describe, expect, it } from 'vitest'
import type { ReceiptNozzle } from '../../../api/inventoryApi'
import {
  densityDifference, dipAfterAboveCapacity, emptyReceiptCheck, isDensityFlagged, missingReceiptFields, readingBelowShiftStart, receiptResult,
  toReceiptCheckRequest,
} from './receiptCheck'
import type { ReceiptCheckInput } from './receiptCheck'

const nozzle: ReceiptNozzle = {
  nozzleId: 5, nozzleNumber: 2, duName: null, tankId: 1, fuelType: 'DIESEL', lastReading: 480, maxMeterValue: 999_999.999,
  openShiftStartReading: 500,
}
const idleNozzle: ReceiptNozzle = { ...nozzle, nozzleId: 6, lastReading: 700, openShiftStartReading: null }

function check(overrides: Partial<ReceiptCheckInput>): ReceiptCheckInput {
  return { ...emptyReceiptCheck(), ...overrides }
}

describe('receiptResult', () => {
  it('adds the litres sold between the dips to what the dips show', () => {
    const result = receiptResult(check({ dipBefore: '2000', dipAfter: '13966', readings: { 5: { before: '500', after: '510' } } }), [nozzle], 12_000, 0.2)
    expect(result).toMatchObject({ kind: 'SHORT', soldBetweenLitres: 10, beyondTolerance: false })
    expect(result?.receivedLitres).toBeCloseTo(11_976)
  })

  it('treats a shortage exactly at the tolerance as within it and anything above as beyond it', () => {
    const atLimit = receiptResult(check({ dipBefore: '0', dipAfter: '11976' }), [], 12_000, 0.2)
    const aboveLimit = receiptResult(check({ dipBefore: '0', dipAfter: '11975.999' }), [], 12_000, 0.2)
    expect(atLimit?.beyondTolerance).toBe(false)
    expect(aboveLimit?.beyondTolerance).toBe(true)
  })

  it('reports an over-delivery and a match', () => {
    expect(receiptResult(check({ dipBefore: '0', dipAfter: '12100' }), [], 12_000, 0.2)).toMatchObject({ kind: 'OVER', beyondTolerance: true })
    expect(receiptResult(check({ dipBefore: '0', dipAfter: '12000' }), [], 12_000, 0.2)).toMatchObject({ kind: 'MATCH', beyondTolerance: false })
  })

  it('counts a meter that rolled over between the readings, the wrap to zero being one meter unit', () => {
    const rolled = { ...nozzle, openShiftStartReading: 999_990 }
    const result = receiptResult(
      check({ dipBefore: '0', dipAfter: '1000', readings: { 5: { before: '999995', after: '5' } } }), [rolled], 1_000, 0.2)
    expect(result?.soldBetweenLitres).toBeCloseTo(10)
  })

  it('does not take a lower after reading far above zero as a rollover', () => {
    const rolled = { ...nozzle, openShiftStartReading: 999_990 }
    expect(receiptResult(
      check({ dipBefore: '0', dipAfter: '1000', readings: { 5: { before: '999995', after: '500000' } } }), [rolled], 1_000, 0.2))
      .toBeNull()
  })

  it('counts nothing sold on a nozzle with no open shift', () => {
    const result = receiptResult(check({ dipBefore: '0', dipAfter: '1000' }), [idleNozzle], 1_000, 0.2)
    expect(result?.soldBetweenLitres).toBe(0)
  })

  it('waits until both dips and every reading are entered', () => {
    expect(receiptResult(check({ dipBefore: '0', dipAfter: '1000' }), [nozzle], 1_000, 0.2)).toBeNull()
    expect(receiptResult(check({ dipBefore: '0' }), [], 1_000, 0.2)).toBeNull()
  })
})

describe('missingReceiptFields', () => {
  it('names what is still blank; the before reading of a nozzle on an open shift starts empty', () => {
    expect(missingReceiptFields(emptyReceiptCheck(), [nozzle])).toEqual(['dipBefore', 'readingsBefore', 'dipAfter', 'readingsAfter'])
    expect(missingReceiptFields(emptyReceiptCheck(), [idleNozzle])).toEqual(['dipBefore', 'dipAfter'])
  })

  it('needs the before reading at or above where the open shift started', () => {
    expect(missingReceiptFields(check({ dipBefore: '0', dipAfter: '10', readings: { 5: { before: '499', after: '510' } } }), [nozzle]))
      .toEqual(['readingsBefore'])
    expect(readingBelowShiftStart(check({ readings: { 5: { before: '499' } } }), nozzle)).toBe(true)
    expect(readingBelowShiftStart(check({ readings: { 5: { before: '500' } } }), nozzle)).toBe(false)
  })
})

describe('dipAfterAboveCapacity', () => {
  it('compares the dip after unloading, what the tank physically holds, with its capacity', () => {
    expect(dipAfterAboveCapacity(check({ dipAfter: '20000' }), 20_000)).toBe(false)
    expect(dipAfterAboveCapacity(check({ dipAfter: '20000.5' }), 20_000)).toBe(true)
    expect(dipAfterAboveCapacity(check({ dipAfter: '' }), 20_000)).toBe(false)
    expect(dipAfterAboveCapacity(check({ dipAfter: '25000' }), 0)).toBe(false)
  })
})

describe('density', () => {
  it('flags only a difference above the tolerance', () => {
    expect(densityDifference(check({ observedDensity: '830.5', invoiceDensity: '826' }))).toBeCloseTo(4.5)
    expect(isDensityFlagged(4.5, 3)).toBe(true)
    expect(isDensityFlagged(-3, 3)).toBe(false)
    expect(isDensityFlagged(null, 3)).toBe(false)
    expect(densityDifference(check({ observedDensity: '830' }))).toBeNull()
  })
})

describe('toReceiptCheckRequest', () => {
  it('sends the last reading before and after for a nozzle with no open shift and leaves blank densities out', () => {
    expect(toReceiptCheckRequest(
      check({ dipBefore: '10', dipAfter: '20', readings: { 5: { before: '500', after: '501' } } }), [nozzle, idleNozzle])).toEqual({
      dipBeforeLitres: 10, dipAfterLitres: 20,
      nozzleReadings: [
        { nozzleId: 5, readingBefore: 500, readingAfter: 501 },
        { nozzleId: 6, readingBefore: 700, readingAfter: 700 },
      ],
      observedDensity: null, invoiceDensity: null,
    })
  })
})
