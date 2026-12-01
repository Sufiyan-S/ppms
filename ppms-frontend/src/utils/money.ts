/** Rounds half away from zero, like the backend's RoundingMode.HALF_UP. */
function roundHalfUp(value: number, decimals: number): number {
  const factor = 10 ** decimals
  const scaled = Math.abs(value) * factor
  // The small epsilon stops values like 1.005 (stored as 1.00499…) from rounding down.
  const rounded = Math.round(scaled + 1e-9) / factor
  return value < 0 ? -rounded : rounded
}

/** Rupees rounded to whole paise. */
export function roundToPaise(rupees: number): number {
  return roundHalfUp(rupees, 2)
}

/** Whole paise as an integer, so totals can be compared without floating-point drift. */
export function toPaise(rupees: number): number {
  return Math.round(roundToPaise(rupees) * 100)
}

/** Litres (or kg) rounded to the 3 decimals the meter readings are stored with. */
export function roundToMillilitres(units: number): number {
  return roundHalfUp(units, 3)
}

/** A lower reading is a rollover only from this fraction of the meter's maximum or above ... */
const ROLLOVER_START_FRACTION = 0.99
/** ... to a reading below this fraction of it. */
const ROLLOVER_END_FRACTION = 0.01
/** The maximum is the last value the meter shows, so wrapping from it to 0.000 dispenses one 0.001 meter unit. */
const ONE_METER_UNIT = 0.001

/** Mirrors the backend: a meter wraps to zero only from the top of its range to just above zero. */
export function canRollOver(startReading: number, endReading: number, maxMeterValue: number): boolean {
  return startReading >= maxMeterValue * ROLLOVER_START_FRACTION && endReading < maxMeterValue * ROLLOVER_END_FRACTION
}

/**
 * Units sold on a nozzle, mirroring the backend. Returns null when the closing reading is below the opening one and
 * that is not a rollover.
 */
export function unitsSold(startReading: number, endReading: number, maxMeterValue: number | null): number | null {
  if (endReading >= startReading) return roundToMillilitres(endReading - startReading)
  if (maxMeterValue != null && canRollOver(startReading, endReading, maxMeterValue)) {
    return roundToMillilitres(maxMeterValue - startReading + endReading + ONE_METER_UNIT)
  }
  return null
}
