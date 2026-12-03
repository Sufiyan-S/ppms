import client from './client'
import type { RecordDipCheckRequest } from './inventoryApi'

/** CUSTOM_READING appears only on adjustments recorded before resets and replacements were the only kinds. */
export type AdjustmentType = 'RESET' | 'METER_REPLACED' | 'CUSTOM_READING'

export interface NozzleReadingAdjustment {
  id: number
  pumpId: number
  nozzleId: number
  adjustmentType: AdjustmentType
  fuelType: string
  previousReading: number
  /** The reading the next shift starts from: 0 after a reset, the new meter's start after a replacement. */
  newReading: number
  /** The old meter's reading when it was taken off; null on older adjustments. */
  oldMeterFinalReading: number | null
  /** Litres the old meter ran past the last closed shift; null on older adjustments. */
  dispensedAfterLastClose: number | null
  /** The new meter's maximum, when a replacement set one. */
  newMeterMaxValue: number | null
  dipCheckId: number | null
  reason: string
  recordedByUserId: number
  createdAt: string
  /** PENDING_APPROVAL: a manager's adjustment waiting for an Owner or Admin; the nozzle is unchanged until then. */
  status: MeterAdjustmentStatus
  reviewedByUserId: number | null
  reviewedAt: string | null
  reviewReason: string | null
}

export type MeterAdjustmentStatus = 'APPLIED' | 'PENDING_APPROVAL' | 'REJECTED'

/** The dip check of the nozzle's tank taken with a meter adjustment. variance is measured less expected. */
export interface AdjustmentDipCheck {
  id: number
  tankIdentifier: string | null
  measuredQuantity: number
  expectedStock: number
  variance: number
  dipTolerance: number | null
  status: 'WITHIN_TOLERANCE' | 'PENDING_REVIEW' | 'REVIEWED'
}

/** An adjustment in the nozzle's history, with its dip check; null on adjustments recorded before dip checks were asked for. */
export interface NozzleReadingAdjustmentWithDip extends NozzleReadingAdjustment {
  dipCheck: AdjustmentDipCheck | null
}

export interface RecordAdjustmentRequest {
  adjustmentType: 'RESET' | 'METER_REPLACED'
  oldMeterFinalReading: number
  /** Required for METER_REPLACED; a reset always starts at 0. */
  newMeterStartReading?: number
  newMeterMaxValue?: number
  reason: string
  dipCheck: RecordDipCheckRequest
}

export interface FuelDipEntry {
  id: number
  pumpId: number
  /** Null on entries recorded before drained fuel left tank stock. */
  tankId: number | null
  fuelType: string
  litresRemoved: number
  /** Average purchase cost per litre of the fuel drawn (selling price on older entries). */
  pricePerUnit: number
  /** Purchase cost of the fuel lost (selling value on older entries). */
  monetaryLoss: number
  reason: string
  dipDate: string       // YYYY-MM-DD
  recordedByUserId: number
  createdAt: string
}

export const dipApi = {

  // ── Meter reading adjustments ─────────────────────────────────────────────

  /** The dip check of the nozzle's tank is recorded with the adjustment, in the same request. */
  recordAdjustment: (pumpId: number, nozzleId: number, request: RecordAdjustmentRequest) =>
    client.post<NozzleReadingAdjustment>(`/pumps/${pumpId}/nozzles/${nozzleId}/reading-adjustments`, request)
      .then(r => r.data),

  getAdjustments: (pumpId: number, nozzleId: number) =>
    client.get<NozzleReadingAdjustmentWithDip[]>(`/pumps/${pumpId}/nozzles/${nozzleId}/reading-adjustments`).then(r => r.data),

  // ── Fuel dip entries ──────────────────────────────────────────────────────

  recordDip: (pumpId: number, tankId: number, litresRemoved: number, reason: string, dipDate?: string) =>
    client.post<FuelDipEntry>(
      `/pumps/${pumpId}/fuel-dips`,
      { tankId, litresRemoved, reason, dipDate }
    ).then(r => r.data),

  getDips: (pumpId: number) =>
    client.get<FuelDipEntry[]>(`/pumps/${pumpId}/fuel-dips`).then(r => r.data),
}
