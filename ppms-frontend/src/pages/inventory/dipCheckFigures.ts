import type { OpenShiftNozzle } from '../../api/inventoryApi'
import { unitsSold } from '../../utils/money'

/** Litres dispensed since the shift opened, following the server's meter rollover rule; null while unknown or invalid. */
export function soldSinceOpening(nozzle: OpenShiftNozzle, reading: string): number | null {
  if (reading === '') return null
  return unitsSold(nozzle.openingReading, Number(reading), nozzle.maxMeterValue)
}

export interface DipCheckFigures {
  /** Null until every open-shift nozzle has a valid reading. */
  soldOnOpenShifts: number | null
  expectedStock: number | null
  /** Measured less expected; null until both are known. */
  variance: number | null
}

/** Test litres poured back since the shift opened, as typed; empty is none and anything not a number is invalid. */
export function testLitresOf(testLitres: Record<number, string>, nozzleId: number): number {
  const text = (testLitres[nozzleId] ?? '').trim()
  return text === '' ? 0 : Number(text)
}

/** Litres sold since the shift opened less the test litres poured back; null while unknown or invalid. */
export function soldLessTestLitres(nozzle: OpenShiftNozzle, reading: string, testLitres: Record<number, string>): number | null {
  const sold = soldSinceOpening(nozzle, reading)
  const test = testLitresOf(testLitres, nozzle.nozzleId)
  if (sold === null || !(test >= 0) || test > sold) return null
  return sold - test
}

export function dipCheckFigures(
  bookStock: number, nozzles: OpenShiftNozzle[], meterReadings: Record<number, string>, measured: string,
  testLitres: Record<number, string> = {},
): DipCheckFigures {
  const soldPerNozzle = nozzles.map(n => soldLessTestLitres(n, meterReadings[n.nozzleId] ?? '', testLitres))
  if (soldPerNozzle.some(sold => sold === null)) return { soldOnOpenShifts: null, expectedStock: null, variance: null }
  const soldOnOpenShifts = soldPerNozzle.reduce<number>((sum, sold) => sum + (sold ?? 0), 0)
  const expectedStock = bookStock - soldOnOpenShifts
  return { soldOnOpenShifts, expectedStock, variance: measured === '' ? null : Number(measured) - expectedStock }
}

export type VarianceKind = 'within' | 'surplus' | 'shortage'

/** A gap smaller than the tank's tolerance is within it; a gap equal to it already counts. */
export function varianceKind(variance: number, tolerance: number): VarianceKind {
  if (Math.abs(variance) < tolerance) return 'within'
  return variance > 0 ? 'surplus' : 'shortage'
}
