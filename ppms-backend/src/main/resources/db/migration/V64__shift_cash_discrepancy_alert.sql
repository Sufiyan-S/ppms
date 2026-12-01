-- A shift closed short or excess by more than this many rupees notifies the owner, admin and manager. The new enum
-- value cannot be used in the transaction that adds it, so no statement below names it.

-- 1. Every existing pump gets the ₹10 default from the column default; the check is added once all rows hold it.
ALTER TABLE pump_locations
    ADD COLUMN shift_discrepancy_alert_threshold NUMERIC(12,2) NOT NULL DEFAULT 10.00;

ALTER TABLE pump_locations
    ADD CONSTRAINT chk_pump_shift_discrepancy_alert_threshold_not_negative CHECK (shift_discrepancy_alert_threshold >= 0);

-- 2. The alert itself.
ALTER TYPE notification_type ADD VALUE IF NOT EXISTS 'SHIFT_CASH_DISCREPANCY';
