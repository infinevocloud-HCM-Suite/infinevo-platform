-- Migration: V287__fnf_review_fixes.sql
-- Description: W-90 full and final settlement, fixes from the independent read. New columns only.
--   payroll.fnf_settlement.unpaid_salary_month — set when a settlement that held the last salary is
--     cancelled after the monthly run was locked without the employee: nobody pays that month, so the
--     screen warns. YYYY-MM.
--   payroll.fnf_settlement.exit_month_run_tds — the TDS the monthly run of the exit month had deducted
--     when the settlement was approved. The final tax was worked out net of it, so that run keeps this
--     amount when it is computed again and deducts nothing more.
--   payroll.gratuity_settlement.paid_amount — the gratuity actually paid by the settlement (HR may
--     change the drafted amount). NULL until paid.

ALTER TABLE payroll.fnf_settlement
    ADD COLUMN IF NOT EXISTS unpaid_salary_month VARCHAR(7)
        CHECK (unpaid_salary_month IS NULL OR unpaid_salary_month ~ '^[0-9]{4}-(0[1-9]|1[0-2])$'),
    ADD COLUMN IF NOT EXISTS exit_month_run_tds NUMERIC(14,2)
        CHECK (exit_month_run_tds IS NULL OR exit_month_run_tds >= 0);

ALTER TABLE payroll.gratuity_settlement
    ADD COLUMN IF NOT EXISTS paid_amount NUMERIC(14,2) CHECK (paid_amount IS NULL OR paid_amount >= 0);

COMMENT ON COLUMN payroll.employee_payrun.skip_reason IS
    'Why the employee is SKIPPED: NO_SALARY, NO_BANK_DETAILS, HELD_FOR_SETTLEMENT (W-90.3: the exit month is paid by the full and final settlement) or SETTLED (W-90: the final settlement is approved or paid and the period starts after the last working day).';
