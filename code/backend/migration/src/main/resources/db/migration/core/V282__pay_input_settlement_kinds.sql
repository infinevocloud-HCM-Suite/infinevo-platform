-- Migration: V282__pay_input_settlement_kinds.sql
-- Description: W-90.3 - two more kinds on core.pay_input, for a full and final settlement run only:
--   EXEMPT_PAYOUT  an earning that is not taxable (the tax-free part of gratuity or leave encashment)
--   TAX_DEDUCTION  income tax deducted; the pay run writes it as a TAX line with code TDS
-- Both are amount-only and always tagged to a run (run_ref); PayInputServiceImpl and the HTTP
-- controller hold that rule, the CHECK only widens the vocabulary.
-- Expand only: one CHECK replaced by a wider one, no row touched.

-- V031 declared the CHECK inline, so Postgres named it pay_input_kind_check.
ALTER TABLE core.pay_input DROP CONSTRAINT pay_input_kind_check;
ALTER TABLE core.pay_input
    ADD CONSTRAINT ck_pay_input_kind CHECK (kind IN (
        'LOP_DAYS', 'OVERTIME', 'REIMBURSEMENT', 'AD_HOC_DEDUCTION', 'ONE_TIME_PAYOUT',
        'EXEMPT_PAYOUT', 'TAX_DEDUCTION'));
