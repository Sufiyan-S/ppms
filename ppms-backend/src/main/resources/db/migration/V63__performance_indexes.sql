-- Indexes for the Attention list, the day close and the reports that read one pump's records by date or status.

-- Expiring documents (AttentionService.addDocuments).
CREATE INDEX IF NOT EXISTS idx_pump_documents_pump_expiry ON pump_documents (pump_id, expiry_date);

-- Open, overdue and auto-closed shifts per pump (ShiftRepository.countOpenShiftsByPumpAndStatus and the open-shift lookups).
CREATE INDEX IF NOT EXISTS idx_shifts_pump_open_status ON shifts (pump_id, status)
    WHERE status IN ('OPEN', 'OPEN_OVERDUE', 'AUTO_CLOSED_OVERDUE');

-- Unresolved discrepancies per pump (ShiftRepository.findUnresolvedShortagesByPumpId).
CREATE INDEX IF NOT EXISTS idx_shifts_pump_pending_discrepancy ON shifts (pump_id)
    WHERE status IN ('CLOSED_DISCREPANCY_PENDING', 'CLOSED_DISCREPANCY_PENDING_APPROVAL');

-- Cash recovered on a day (ShiftRepository.sumCashRecoveriesOnDate).
CREATE INDEX IF NOT EXISTS idx_shifts_pump_cash_recovered ON shifts (pump_id, cash_recovered_at)
    WHERE cash_recovered_at IS NOT NULL;

-- Credit payments waiting for approval, oldest first (CreditPaymentRepository.findPendingApprovalByPumpId).
CREATE INDEX IF NOT EXISTS idx_cpay_pump_pending ON credit_payments (pump_id, created_at)
    WHERE payment_approval_status = 'PENDING_APPROVAL';

-- Credit payments of a day or a date range (CreditPaymentRepository.sumAmountByPumpIdAndDate and the range sums).
CREATE INDEX IF NOT EXISTS idx_cpay_pump_payment_date ON credit_payments (pump_id, payment_date);

-- Expenses waiting for approval (PumpExpenseRepository count, sum and oldest-first list by PENDING_APPROVAL).
CREATE INDEX IF NOT EXISTS idx_expense_pump_pending ON pump_expenses (pump_id, created_at)
    WHERE approval_status = 'PENDING_APPROVAL';

-- Readings of a tank's open shifts (ShiftFuelReadingRepository.findOpenShiftReadingsByTankId).
CREATE INDEX IF NOT EXISTS idx_sfr_tank ON shift_fuel_readings (tank_id);
