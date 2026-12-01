import { apiErrorCode } from '../../../utils/apiError'

/** The server refused litres on a nozzle above what its tank holds until they are confirmed. */
export function isLargeLitresRefusal(err: unknown): boolean {
  return apiErrorCode(err) === 'SHIFT_LITRES_ABOVE_TANK_CAPACITY'
}
