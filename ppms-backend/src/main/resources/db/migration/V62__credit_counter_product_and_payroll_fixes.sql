-- Credit, counter-product and payroll fixes. New enum values cannot be used in the transaction that adds them, so no
-- statement below names them.

-- 1. A correction of the stock left in a counter-product lot is audit-logged.
ALTER TYPE audit_action ADD VALUE IF NOT EXISTS 'ANCILLARY_LOT_CORRECTED';
