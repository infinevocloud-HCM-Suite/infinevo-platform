-- Migration: V285__payrun_final_settlement.sql
-- Description: W-90.3 - a third run_type on payroll.payrun: FINAL_SETTLEMENT, one leaver's full and
-- final settlement paid through the pay run (lock, compute, approve, pay, payslip, bank file).
--   settlement_last_day         the leaver's last working day; the employment end the run prices to
--   settlement_includes_salary  true when the exit month's salary was held out of the regular run and
--                               is paid here, with its loss of pay and statutory lines
-- Expand only: a widened CHECK, two columns (one nullable, one with a default), one CHECK. No row is
-- touched; every existing run reads settlement_includes_salary = false.

-- V061 named the CHECK ck_payrun_run_type.
ALTER TABLE payroll.payrun DROP CONSTRAINT ck_payrun_run_type;
ALTER TABLE payroll.payrun
    ADD CONSTRAINT ck_payrun_run_type CHECK (run_type IN ('REGULAR','OFF_CYCLE','FINAL_SETTLEMENT'));

ALTER TABLE payroll.payrun
    ADD COLUMN settlement_last_day DATE,
    ADD COLUMN settlement_includes_salary BOOLEAN NOT NULL DEFAULT false;

-- A settlement run always says which day it settles to; no other run carries either column.
ALTER TABLE payroll.payrun
    ADD CONSTRAINT ck_payrun_settlement_fields CHECK (
        (run_type = 'FINAL_SETTLEMENT' AND settlement_last_day IS NOT NULL)
        OR (run_type <> 'FINAL_SETTLEMENT' AND settlement_last_day IS NULL AND NOT settlement_includes_salary));

-- payroll.employee_payrun.skip_reason (V056) is VARCHAR(32) with no CHECK on its values - only the
-- "a skipped row has a reason" CHECK - so the new reason HELD_FOR_SETTLEMENT (19 characters: the
-- regular run skips an employee whose exit-month salary is held for the settlement) needs no DDL.
COMMENT ON COLUMN payroll.employee_payrun.skip_reason IS
    'NO_SALARY, NO_BANK_DETAILS, or HELD_FOR_SETTLEMENT (W-90.3: salary held for the final settlement).';
