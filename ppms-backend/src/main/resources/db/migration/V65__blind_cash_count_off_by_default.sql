ALTER TABLE pump_locations ALTER COLUMN blind_cash_count SET DEFAULT FALSE;

UPDATE pump_locations SET blind_cash_count = FALSE WHERE blind_cash_count;
