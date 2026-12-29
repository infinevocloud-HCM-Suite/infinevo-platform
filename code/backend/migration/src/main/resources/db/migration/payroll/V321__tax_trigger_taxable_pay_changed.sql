-- Migration: V321__tax_trigger_taxable_pay_changed.sql
-- Description: W-128.2 a change to taxable pay (a bonus month, a scheduled earning, an off-cycle run, an
--   approved run) recalculates tax. Its trigger TAXABLE_PAY_CHANGED is added to the allowed values on
--   payroll.tax_computation and payroll.tax_recalc_failure.
-- Expand only: two CHECKs widened, no row touched. V317-V320 are taken in core and reference.

-- V104 and V222 declared the CHECKs inline, so Postgres named them <table>_trigger_check.
ALTER TABLE payroll.tax_computation DROP CONSTRAINT tax_computation_trigger_check;
ALTER TABLE payroll.tax_computation
    ADD CONSTRAINT tax_computation_trigger_check CHECK (trigger IN (
        'DECLARATION_SUBMITTED','SALARY_REVISION',
        'SALARY_DEFAULT','PROOF_VERIFIED','OFFICER','TAXABLE_PAY_CHANGED'));

ALTER TABLE payroll.tax_recalc_failure DROP CONSTRAINT tax_recalc_failure_trigger_check;
ALTER TABLE payroll.tax_recalc_failure
    ADD CONSTRAINT tax_recalc_failure_trigger_check CHECK (trigger IN (
        'DECLARATION_SUBMITTED','SALARY_REVISION',
        'SALARY_DEFAULT','PROOF_VERIFIED','OFFICER','TAXABLE_PAY_CHANGED'));
