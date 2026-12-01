import client, { REPORT_TIMEOUT_MS } from './client'

// ── P&L Report ────────────────────────────────────────────────────────────────

export interface LotCostLine {
  lotId: number
  tankerReference: string
  deliveryDate: string       // ISO date string (LocalDate)
  costPricePerUnit: number
  quantityConsumed: number
  lotCost: number
}

export interface ProfitLossFuelLine {
  fuelType: string
  revenue: number
  cogs: number
  grossProfit: number
  grossMarginPerLitre: number | null
  lotCostLines: LotCostLine[]
}

/** One day with closed shifts: revenue and cost of goods of that day's shifts. */
export interface ProfitLossDayLine {
  date: string
  revenue: number
  cogs: number
  grossProfit: number
}

export interface ProfitLossReport {
  pumpId: number
  from: string
  to: string
  totalShifts: number
  /** Auto-closed shifts in the range, left out until their closing readings are entered. */
  autoClosedShiftCount: number
  totalRevenue: number
  totalCogs: number
  /** Fuel revenue less fuel cost of goods. */
  grossProfit: number
  /** Counter product sales of the period, by sale date. */
  productRevenue: number
  productCost: number
  productGrossProfit: number
  /** Drains and dip check variances valued at purchase cost: negative is a loss. */
  dipNetAmount: number
  totalCashRevenue: number
  totalUpiRevenue: number
  totalCardRevenue: number
  totalFleetCardRevenue: number
  totalCreditRevenue: number
  /** Cash + UPI + card + fleet card + credit. */
  totalCollected: number
  /** Expenses approved for dates in the range. */
  approvedExpenses: number
  /** MDR plus GST on MDR deducted from settlements recorded in the range. */
  bankCharges: number
  /** Net pay of the payroll paid in the period, by its paid date. */
  payrollPaid: number
  /** Bad debt written off on credit accounts in the period. */
  badDebtWrittenOff?: number
  /** Chargebacks and refunds the bank took in the period. */
  chargebacks: number
  /** grossProfit + productGrossProfit + dipNetAmount − the costs above; the month close stores the same figure. */
  netOperatingProfit: number
  byFuelType: ProfitLossFuelLine[]
  byDay: ProfitLossDayLine[]
}

// ── Operator Duty Report ──────────────────────────────────────────────────────

export interface OperatorDutyShiftLine {
  shiftId: number
  shiftDate: string
  shiftWindow: string | null
  actualStartTime: string | null
  actualEndTime: string | null
  /** When the closing readings were really entered; actualEndTime is capped at the scheduled end. */
  closedAt: string | null
  totalAmountDue: number
  cashCollected: number
  upiCollected: number
  cardCollected: number
  creditTotal: number
  discrepancyAmount: number
  discrepancyType: string | null
  status: string
}

export interface OperatorDutyReport {
  pumpId: number
  operatorId: number
  operatorName: string
  from: string
  to: string
  totalShifts: number
  totalAmountDue: number
  totalDiscrepancy: number
  shifts: OperatorDutyShiftLine[]
}

// ── Operator Discrepancy Report ───────────────────────────────────────────────

export interface DiscrepancyLine {
  shiftId: number
  shiftDate: string
  shiftWindow: string | null
  discrepancyType: string
  discrepancyAmount: number
  discrepancyReason: string | null
  status: string
  resolution: string | null
}

export interface OperatorDiscrepancySummary {
  operatorId: number
  operatorName: string
  discrepancyShiftCount: number
  totalShortAmount: number
  totalOverAmount: number
  unresolvedCount: number
  shifts: DiscrepancyLine[]
}

export interface OperatorDiscrepancyReport {
  pumpId: number
  from: string
  to: string
  totalDiscrepancyShifts: number
  /** Auto-closed shifts in the range, left out until their closing readings are entered. */
  autoClosedShiftCount: number
  operators: OperatorDiscrepancySummary[]
}

// ── Inventory Lots Report ─────────────────────────────────────────────────────

export interface ConsumptionLine {
  id: number
  sourceType: string
  shiftId: number | null
  shiftName: string | null
  quantityConsumed: number
  costPricePerUnit: number
  totalCost: number
  consumedAt: string
}

export interface InventoryLotLine {
  lotId: number
  tankerReference: string
  fuelType: string
  deliveryDate: string
  originalQuantity: number
  remainingQuantity: number
  totalConsumed: number
  costPricePerUnit: number
  totalCogsConsumed: number
  status: string
  isDipAdjustment: boolean
  consumptions: ConsumptionLine[]
}

export interface InventoryLotsReport {
  tankId: number
  totalLots: number
  totalRemaining: number
  weightedAvgCostPerUnit: number | null
  totalStockValue: number
  lots: InventoryLotLine[]
}

// ── All-Tanks Inventory Report ────────────────────────────────────────────────

export interface TankSection {
  tankId: number
  tankIdentifier: string
  fuelType: string
  lotCount: number
  totalRemaining: number
  weightedAvgCostPerUnit: number | null
  totalStockValue: number
  lots: InventoryLotLine[]
}

export interface CrossTankSummaryLine {
  fuelType: string
  totalRemaining: number
  weightedAvgCostPerUnit: number | null
  totalStockValue: number
}

export interface AllTanksInventoryReport {
  pumpId: number
  tanks: TankSection[]
  crossTankSummary: CrossTankSummaryLine[]
}

// ── Dip P/L Report ────────────────────────────────────────────────────────────

export interface DipPlEntry {
  /** "DIP_CHECK" or "MAINTENANCE_REMOVAL" */
  type: 'DIP_CHECK' | 'MAINTENANCE_REMOVAL'
  fuelType: string
  /** Signed litres: DIP_CHECK = measuredQty − systemStock (+surplus, −shortage); MAINTENANCE_REMOVAL = litresRemoved */
  litres: number
  /** Signed monetary: negative = loss, positive = gain */
  monetaryAmount: number
  recordedAt: string
  notes: string | null
}

// ── Shifts Report ─────────────────────────────────────────────────────────────

export interface ShiftReportLine {
  id: number
  shiftDate: string
  shiftName: string | null
  status: string | null
  totalAmountDue: number
  cashCollected: number
  upiCollected: number
  cardCollected: number
  creditTotal: number
  discrepancyAmount: number | null
  discrepancyType: string | null
}

/** The closed shifts of a range, and the auto-closed ones left out until their closing readings are entered. */
export interface ShiftsReport {
  shifts: ShiftReportLine[]
  autoClosedShiftCount: number
}

// ── Expenses Report ────────────────────────────────────────────────────────────

export interface ExpenseReportLine {
  id: number
  expenseDate: string
  category: string | null
  amount: number
  description: string
  approvalStatus: string | null
}

// ── Interest Accrual Report ───────────────────────────────────────────────────

export interface InterestChargeLine {
  id: number
  periodFrom: string
  periodTo: string
  outstandingBalance: number
  rateApplied: number
  daysApplied: number
  amount: number
  source: string
}

export interface InterestAccrualClientLine {
  clientId: number
  clientName: string
  chargeCount: number
  totalInterest: number
  charges: InterestChargeLine[]
}

export interface InterestAccrualReport {
  pumpId: number
  from: string
  to: string
  totalCharges: number
  totalInterest: number
  clients: InterestAccrualClientLine[]
}

// ── API ───────────────────────────────────────────────────────────────────────

export const reportApi = {
  getProfitLoss: (pumpId: number, from: string, to: string) =>
    client.get<ProfitLossReport>(`/pumps/${pumpId}/reports/profit-loss`, { params: { from, to }, timeout: REPORT_TIMEOUT_MS }).then(r => r.data),

  getOperatorDuty: (pumpId: number, operatorId: number, from: string, to: string) =>
    client.get<OperatorDutyReport>(`/pumps/${pumpId}/reports/operator-duty`, { params: { operatorId, from, to }, timeout: REPORT_TIMEOUT_MS }).then(r => r.data),

  getOperatorDiscrepancy: (pumpId: number, from: string, to: string) =>
    client.get<OperatorDiscrepancyReport>(`/pumps/${pumpId}/reports/operator-discrepancy`, { params: { from, to }, timeout: REPORT_TIMEOUT_MS }).then(r => r.data),

  getInventoryLots: (pumpId: number, tankId: number) =>
    client.get<InventoryLotsReport>(`/pumps/${pumpId}/reports/inventory-lots`, { params: { tankId }, timeout: REPORT_TIMEOUT_MS }).then(r => r.data),

  // Every active lot plus the lots delivered between from and to
  getAllTanksInventoryLots: (pumpId: number, from: string, to: string) =>
    client.get<AllTanksInventoryReport>(`/pumps/${pumpId}/reports/inventory-lots/all`, { params: { from, to }, timeout: REPORT_TIMEOUT_MS }).then(r => r.data),

  getDipPl: (pumpId: number, from: string, to: string) =>
    client.get<DipPlEntry[]>(`/pumps/${pumpId}/reports/dip-pl`, { params: { from, to }, timeout: REPORT_TIMEOUT_MS }).then(r => r.data),

  getShiftsReport: (pumpId: number, from: string, to: string) =>
    client.get<ShiftsReport>(`/pumps/${pumpId}/reports/shifts`, { params: { from, to }, timeout: REPORT_TIMEOUT_MS }).then(r => r.data),

  getExpensesReport: (pumpId: number, from: string, to: string) =>
    client.get<ExpenseReportLine[]>(`/pumps/${pumpId}/reports/expenses`, { params: { from, to }, timeout: REPORT_TIMEOUT_MS }).then(r => r.data),

  getInterestAccrual: (pumpId: number, from: string, to: string) =>
    client.get<InterestAccrualReport>(`/pumps/${pumpId}/reports/interest-accrual`, { params: { from, to }, timeout: REPORT_TIMEOUT_MS }).then(r => r.data),
}
