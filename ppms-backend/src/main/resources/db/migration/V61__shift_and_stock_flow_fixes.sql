-- Shift and stock flow fixes: the time a tanker unloaded and the time a drain left the tank (so wet-stock
-- reconciliation places them between the day's dips), test litres given with a dip check, a delivery's shortage on the
-- balance sheet fuel line, and the dated cost adjustment a supplier's credit note posts for fuel already used.

-- 1. Unload time. Deliveries entered on their own day keep the old placement at their entry time; deliveries entered
--    later keep the start of their day.
ALTER TABLE tanker_deliveries ADD COLUMN unloaded_at TIMESTAMPTZ;

UPDATE tanker_deliveries
SET unloaded_at = CASE
        WHEN created_at IS NOT NULL
             AND (created_at AT TIME ZONE 'Asia/Kolkata')::date = (delivery_date AT TIME ZONE 'Asia/Kolkata')::date
        THEN created_at
        ELSE delivery_date
    END;

ALTER TABLE tanker_deliveries ALTER COLUMN unloaded_at SET NOT NULL;

-- 2. Drain time. A drain can only be recorded on its own day, so the time it was entered is when it left the tank.
ALTER TABLE fuel_dip_entries ADD COLUMN drained_at TIMESTAMPTZ;

UPDATE fuel_dip_entries SET drained_at = created_at;

ALTER TABLE fuel_dip_entries ALTER COLUMN drained_at SET NOT NULL;

CREATE INDEX idx_fuel_dip_entries_pump_drained_at ON fuel_dip_entries (pump_id, drained_at);

-- 3. Test litres poured back since the shift opened, given with a dip check's meter reading.
ALTER TABLE dip_check_nozzle_readings
    ADD COLUMN test_litres NUMERIC(10,2) NOT NULL DEFAULT 0,
    ADD CONSTRAINT chk_dcnr_test_litres_not_negative CHECK (test_litres >= 0);

-- 4. Delivered litres on a fuel line are what reached the tank; the litres the invoice claimed beyond that are kept apart.
ALTER TABLE bs_fuel_lines
    ADD COLUMN delivery_shortage_litres NUMERIC(14,3) NOT NULL DEFAULT 0,
    ADD CONSTRAINT chk_bs_fuel_line_delivery_shortage_not_negative CHECK (delivery_shortage_litres >= 0);

-- 5. A credit note's share for litres already used from the lot, dated on the credit note so closed days stay as they
--    are. The amount is negative: it lowers that day's cost of goods.
CREATE TABLE fuel_cost_adjustments (
    id                  BIGSERIAL       PRIMARY KEY,
    pump_id             BIGINT          NOT NULL,
    fuel_type           fuel_type       NOT NULL,
    tank_id             BIGINT,
    shortage_claim_id   BIGINT          NOT NULL,
    adjustment_date     DATE            NOT NULL,
    litres              NUMERIC(14,3)   NOT NULL,
    amount              NUMERIC(14,2)   NOT NULL,
    created_at          TIMESTAMPTZ     NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_fca_pump FOREIGN KEY (pump_id) REFERENCES pump_locations (id),
    CONSTRAINT fk_fca_tank FOREIGN KEY (tank_id) REFERENCES underground_tanks (id),
    CONSTRAINT fk_fca_shortage_claim FOREIGN KEY (shortage_claim_id) REFERENCES shortage_claims (id),
    CONSTRAINT uq_fca_shortage_claim UNIQUE (shortage_claim_id),
    CONSTRAINT chk_fca_litres_positive CHECK (litres > 0)
);

CREATE INDEX idx_fca_pump_date ON fuel_cost_adjustments (pump_id, adjustment_date);
