-- Migration: V301__employee_earning_up_to_amount.sql
-- Description: W-124.2 "Up to ₹X, based on performance" on a variable earning line. Nullable; no
-- backfill (no line has a note today). The amount HR pays for one payout lives in the payouts JSON
-- (payAmount, payPeriod), so it needs no column.

ALTER TABLE payroll.employee_earning
    ADD COLUMN up_to_amount NUMERIC(19, 4);

COMMENT ON COLUMN payroll.employee_earning.up_to_amount IS
    'W-124.2: the most a variable line can pay in a year, shown as "Up to ₹X, based on performance"; null = no note';
