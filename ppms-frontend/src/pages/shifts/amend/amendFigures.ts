import type { FuelReading, Shift } from '../../../types/shift'
import { roundToMillilitres, roundToPaise, toPaise } from '../../../utils/money'
import { amountOf as amountOfParts, pricedParts } from '../../../utils/priceSegments'
import type { PricedPart } from '../../../utils/priceSegments'
import { isTestLitresValid, parseTestLitres, withoutTestLitres } from '../../../utils/testLitres'

export interface AmendDraft {
  endReadings: Record<number, string>
  /** Test litres poured back into the tank per nozzle; empty means none. */
  testLitres: Record<number, string>
  cashCollected: string
  upiCollected: string
  cardCollected: string
  fleetCardCollected: string
}

export interface ShiftFigures {
  litresSold: number
  amountDue: number
  totalCollected: number
  /** Collected minus due: below zero is short, above zero is over. */
  difference: number
  /** The difference is within the pump's rounding tolerance, so the shift closes balanced. */
  withinRounding: boolean
}

const OPEN_STATUSES = new Set(['OPEN', 'OPEN_OVERDUE', 'AUTO_CLOSED_OVERDUE'])
const SETTLED_WITH_MONEY = new Set(['CASH_RECOVERY', 'SALARY_DEDUCTION'])

/** Owners and admins correct a closed shift, unless its discrepancy was already settled with money. */
export function canAmendShift(shift: Shift, role: string | undefined): boolean {
  return (role === 'OWNER' || role === 'ADMIN')
    && !OPEN_STATUSES.has(shift.status)
    && !SETTLED_WITH_MONEY.has(shift.discrepancyResolution ?? '')
}

export function bagCashOf(shift: Shift): number {
  return (shift.cashCollected ?? 0) - (shift.cashDropped ?? 0)
}

function amountOf(value: string): number {
  const amount = Number(value)
  return Number.isFinite(amount) ? amount : 0
}

interface AmendedSale {
  /** Null when the closing reading is below the opening one and the meter did not roll over. */
  parts: PricedPart[] | null
  meterLitres: number
  testLitres: number
  testLitresInvalid: boolean
}

/** One nozzle's litres priced per price segment, less its test litres, as the server works out an amendment. */
function amendedSale(reading: FuelReading, draft: AmendDraft): AmendedSale {
  const endText = draft.endReadings[reading.nozzleId] ?? ''
  const meterParts = endText.trim() !== '' && Number(endText) >= 0 ? pricedParts(reading, Number(endText)) : []
  const meterLitres = roundToMillilitres((meterParts ?? []).reduce((sum, part) => sum + part.units, 0))
  const testLitres = parseTestLitres(draft.testLitres[reading.nozzleId])
  const testLitresInvalid = meterParts !== null && !isTestLitresValid(testLitres, meterLitres)
  const parts = meterParts === null || testLitresInvalid ? meterParts : withoutTestLitres(meterParts, testLitres)
  return { parts, meterLitres, testLitres, testLitresInvalid }
}

export function draftOf(shift: Shift): AmendDraft {
  return {
    endReadings: Object.fromEntries(shift.fuelReadings.map((reading) => [reading.nozzleId, String(reading.endReading ?? '')])),
    testLitres: Object.fromEntries(shift.fuelReadings
      .filter((reading) => (reading.testLitres ?? 0) > 0)
      .map((reading) => [reading.nozzleId, String(reading.testLitres)])),
    cashCollected: String(roundToPaise(bagCashOf(shift))),
    upiCollected: String(shift.upiCollected ?? 0),
    cardCollected: String(shift.cardCollected ?? 0),
    fleetCardCollected: String(shift.fleetCardCollected ?? 0),
  }
}

export function currentFigures(shift: Shift): ShiftFigures {
  const litresSold = shift.fuelReadings.reduce((sum, reading) => sum + (reading.unitsSold ?? 0), 0)
  const amountDue = shift.totalAmountDue ?? 0
  const totalCollected = roundToPaise((shift.cashCollected ?? 0) + (shift.upiCollected ?? 0) + (shift.cardCollected ?? 0)
    + (shift.fleetCardCollected ?? 0) + (shift.creditTotal ?? 0))
  const difference = roundToPaise(totalCollected - amountDue)
  return { litresSold, amountDue, totalCollected, difference, withinRounding: difference === 0 }
}

/** Mirrors the server: litres priced per price segment less test litres, the due rounded once, the tolerance applied. */
export function amendedFigures(shift: Shift, draft: AmendDraft, roundingTolerance = 0): ShiftFigures {
  let litresSold = 0
  let due = 0
  for (const reading of shift.fuelReadings) {
    const parts = amendedSale(reading, draft).parts ?? []
    litresSold += parts.reduce((sum, part) => sum + part.units, 0)
    due += amountOfParts(parts)
  }
  const amountDue = roundToPaise(due)
  const totalCollected = roundToPaise(amountOf(draft.cashCollected) + (shift.cashDropped ?? 0) + amountOf(draft.upiCollected)
    + amountOf(draft.cardCollected) + amountOf(draft.fleetCardCollected) + (shift.creditTotal ?? 0))
  const difference = roundToPaise(totalCollected - amountDue)
  return {
    litresSold: roundToMillilitres(litresSold), amountDue, totalCollected, difference,
    withinRounding: Math.abs(toPaise(difference)) <= toPaise(roundingTolerance),
  }
}

/** The names of fields still empty or below zero; the form cannot be sent until there are none. */
export function invalidFields(shift: Shift, draft: AmendDraft): string[] {
  const values: [string, string][] = [
    ...shift.fuelReadings.map((reading): [string, string] => [`reading-${reading.nozzleId}`, draft.endReadings[reading.nozzleId] ?? '']),
    ['cashCollected', draft.cashCollected],
    ['upiCollected', draft.upiCollected],
    ['cardCollected', draft.cardCollected],
    ['fleetCardCollected', draft.fleetCardCollected],
  ]
  const blankOrNegative = values.filter(([, value]) => value.trim() === '' || !(Number(value) >= 0)).map(([name]) => name)
  const belowOpening = shift.fuelReadings
    .filter((reading) => amendedSale(reading, draft).parts === null)
    .map((reading) => `reading-${reading.nozzleId}`)
  const testLitresWrong = shift.fuelReadings
    .filter((reading) => amendedSale(reading, draft).testLitresInvalid)
    .map((reading) => `testLitres-${reading.nozzleId}`)
  return [...new Set([...blankOrNegative, ...belowOpening, ...testLitresWrong])]
}
