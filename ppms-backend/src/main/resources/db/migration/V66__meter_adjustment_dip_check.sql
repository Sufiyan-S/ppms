-- A meter adjustment is now a reset or a replaced meter, recorded with the old meter's final reading and a dip check
-- of the nozzle's tank taken in the same request; it no longer moves tank stock. Adjustments recorded before this have
-- none of the new values, so every new column stays nullable. The new enum values cannot be used in the transaction
-- that adds them, so no statement below names them.

-- 1. The old meter's final reading, the litres it counted after the last shift closed, a replaced meter's maximum,
--    and the dip check taken with the adjustment. Columns first, then their constraints.
ALTER TABLE nozzle_reading_adjustments
    ADD COLUMN old_meter_final_reading    NUMERIC(14, 3),
    ADD COLUMN dispensed_after_last_close NUMERIC(14, 3),
    ADD COLUMN new_meter_max_value        NUMERIC(14, 3),
    ADD COLUMN dip_check_id               BIGINT;

ALTER TABLE nozzle_reading_adjustments
    ADD CONSTRAINT fk_nra_dip_check FOREIGN KEY (dip_check_id) REFERENCES dip_checks (id),
    ADD CONSTRAINT chk_nra_dispensed_after_last_close_not_negative
        CHECK (dispensed_after_last_close IS NULL OR dispensed_after_last_close >= 0),
    ADD CONSTRAINT chk_nra_new_meter_max_value_positive CHECK (new_meter_max_value IS NULL OR new_meter_max_value > 0);

-- 2. Owner and admin alerts: a manager's meter adjustment to approve, and a dip check beyond its tank's tolerance.
ALTER TYPE notification_type ADD VALUE IF NOT EXISTS 'METER_ADJUSTMENT_REQUESTED';
ALTER TYPE notification_type ADD VALUE IF NOT EXISTS 'DIP_CHECK_VARIANCE';
