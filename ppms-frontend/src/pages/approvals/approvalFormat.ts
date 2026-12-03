import type { ApprovalItem } from '../../api/approvalApi'
import { codeLabel } from '../../constants/labels'
import { translateKey } from '../../i18n'
import { formatNumberIn } from '../../i18n/format'
import { formatCurrency, formatLitres, formatWithSign } from '../../utils/format'

export function approvalKey(item: Pick<ApprovalItem, 'kind' | 'id'>) {
  return `${item.kind}-${item.id}`
}

/** How long an item has waited, in the largest whole unit: "3 days", "5 hours", "just now". */
export function waitingFor(submittedAt: string | null, now: number): string {
  if (!submittedAt) return '—'
  const minutes = Math.floor((now - new Date(submittedAt).getTime()) / 60_000)
  if (minutes < 60) return minutes < 1 ? translateKey('approvals:waiting.justNow') : translateKey('approvals:waiting.minutes', { count: minutes })
  const hours = Math.floor(minutes / 60)
  if (hours < 24) return translateKey('approvals:waiting.hours', { count: hours })
  const days = Math.floor(hours / 24)
  return translateKey('approvals:waiting.days', { count: days })
}

export type KindFilter = 'all' | 'expenses' | 'payments' | 'meter'

export const KIND_FILTERS: KindFilter[] = ['all', 'expenses', 'payments', 'meter']

const KIND_OF_FILTER: Record<Exclude<KindFilter, 'all'>, ApprovalItem['kind']> = {
  expenses: 'EXPENSE',
  payments: 'CREDIT_PAYMENT',
  meter: 'METER_ADJUSTMENT',
}

export function kindFilterOf(value: string | null): KindFilter {
  return value === 'expenses' || value === 'payments' || value === 'meter' ? value : 'all'
}

export function matchesKind(item: ApprovalItem, filter: KindFilter) {
  return filter === 'all' || item.kind === KIND_OF_FILTER[filter]
}

/** An expense's category, a payment's client, or a meter adjustment's nozzle and type. */
export function itemName(item: ApprovalItem): string {
  if (item.kind === 'EXPENSE') return codeLabel(item.category ?? '')
  if (item.kind === 'METER_ADJUSTMENT') {
    return translateKey('approvals:table.meterItem', {
      nozzle: item.nozzleLabel ?? '—', fuel: codeLabel(item.category ?? ''), type: codeLabel(item.adjustmentType ?? ''),
    })
  }
  return item.clientName ?? translateKey('approvals:table.clientNumber', { id: item.clientId })
}

/** The money an item moves; empty for a meter adjustment, which moves none. */
export function amountText(item: ApprovalItem): string {
  return item.amount === null ? '' : formatCurrency(item.amount)
}

function meterReading(value: number) {
  return formatNumberIn(value, { maximumFractionDigits: 3 })
}

/** A meter adjustment's litres dispensed after the last close, its readings and its dip check; empty for other kinds. */
export function meterDetails(item: ApprovalItem): string[] {
  if (item.kind !== 'METER_ADJUSTMENT') return []
  const lines: string[] = []
  if (item.litres !== null) {
    lines.push(translateKey('approvals:meter.dispensed', { litres: formatLitres(item.litres) }))
  }
  if (item.oldMeterFinalReading !== null && item.newReading !== null) {
    lines.push(translateKey(item.newMeterMaxValue === null ? 'approvals:meter.readings' : 'approvals:meter.readingsWithMax', {
      oldFinal: meterReading(item.oldMeterFinalReading),
      newStart: meterReading(item.newReading),
      max: item.newMeterMaxValue === null ? '' : meterReading(item.newMeterMaxValue),
    }))
  }
  if (item.dipCheck) {
    lines.push(translateKey('approvals:meter.dip', {
      tank: item.dipCheck.tankIdentifier ?? '—',
      measured: formatLitres(item.dipCheck.measuredQuantity),
      expected: formatLitres(item.dipCheck.expectedStock),
      variance: formatWithSign(item.dipCheck.variance, formatLitres),
    }))
  }
  return lines
}

const OUTCOME_NAME_KEY: Record<ApprovalItem['kind'], string> = {
  EXPENSE: 'approvals:outcome.expenseName',
  CREDIT_PAYMENT: 'approvals:outcome.paymentName',
  METER_ADJUSTMENT: 'approvals:outcome.meterName',
}

export function outcomeName(item: ApprovalItem): string {
  return translateKey(OUTCOME_NAME_KEY[item.kind], { amount: amountText(item) })
}
