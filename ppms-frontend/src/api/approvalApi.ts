import client from './client'
import type { AdjustmentDipCheck, AdjustmentType } from './dipApi'

export type ApprovalKind = 'EXPENSE' | 'CREDIT_PAYMENT' | 'METER_ADJUSTMENT'

export interface ApprovalItem {
  kind: ApprovalKind
  id: number
  /** Null for a meter adjustment, which carries no money. */
  amount: number | null
  /** Expense date, or the date a credit payment was received (YYYY-MM-DD). */
  itemDate: string
  submittedByName: string | null
  submittedAt: string | null
  /** Expense category, or the fuel type of a meter adjustment; null for a credit payment. */
  category: string | null
  clientId: number | null
  clientName: string | null
  note: string | null
  /** Litres a meter adjustment found dispensed after the last shift closed; null for other kinds. */
  litres: number | null
  /** The nozzle a meter adjustment is for; null for other kinds. */
  nozzleLabel: string | null
  /** A meter adjustment's type and readings; null for other kinds. newReading is where the next shift starts. */
  adjustmentType: AdjustmentType | null
  previousReading: number | null
  oldMeterFinalReading: number | null
  newReading: number | null
  newMeterMaxValue: number | null
  /** The dip check taken with a meter adjustment; null for other kinds and older adjustments. */
  dipCheck: AdjustmentDipCheck | null
  /** Why the current user cannot decide this item; null when they can. */
  blockedReason: string | null
  blockedReasonCode: string | null
  blockedReasonParams: Record<string, unknown>
}

export interface ApprovalItemKey {
  kind: ApprovalKind
  id: number
}

export interface ApprovalDecisionResult {
  succeeded: number
  failed: number
  results: Array<ApprovalItemKey & { succeeded: boolean; message: string | null; code: string | null; params: Record<string, unknown> | null }>
}

export const approvalApi = {
  getPending: (pumpId: number) =>
    client.get<ApprovalItem[]>(`/pumps/${pumpId}/approvals`).then(r => r.data),

  decide: (pumpId: number, items: ApprovalItemKey[], action: 'APPROVED' | 'REJECTED', reason?: string) =>
    client.post<ApprovalDecisionResult>(`/pumps/${pumpId}/approvals/decisions`, { items, action, reason })
      .then(r => r.data),
}
