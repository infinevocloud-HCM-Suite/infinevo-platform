-- Migration: V305__tds_payment_kinds.sql
-- Schema: reference
-- Purpose: W-125.5 the payment kinds paid outside salary and their suggested TDS values (national law, no tenant_id,
--   D-08). The company's own values, the history and the action are payroll/V305.1__tds_payee_rates.sql.
--   1. reference.tds_payment_kind: the five kinds with their s.393(1) Table serial number and sub-item.
--   2. reference.tds_payment_kind_rule: suggested rate, threshold rule, thresholds and no-PAN rate per kind, dated by
--      effective_from so a later Finance Act adds a row instead of editing code. Seeded from 2026-04-01.
-- Its own script in reference/, not part of the payroll script the spec names: the CI gates judge every table
-- created under core/, hrms/ and payroll/ for tenant_id and RLS, and a reference table carries neither.
-- Expand only: the previous release reads none of this.

-- ─────────────────────────────────────────────────────────────────────────────
-- 1. Payment kinds (reference/V004__reference_tax_masters.sql precedent: national data, no tenant_id)
-- ─────────────────────────────────────────────────────────────────────────────
CREATE TABLE reference.tds_payment_kind (
    code VARCHAR(32) PRIMARY KEY,
    name VARCHAR(128) NOT NULL,
    -- Income-tax Act 2025 section the kind falls under, s.393(1).
    act_section VARCHAR(16) NOT NULL,
    -- Table serial number and sub-item of s.393(1), shown only as a label (W-125.5 §9).
    table_sl_no VARCHAR(16) NOT NULL,
    sub_item VARCHAR(16) NULL,
    sort_order INT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_tds_payment_kind_code CHECK (code ~ '^[A-Z][A-Z_]*$')
);

CREATE TABLE reference.tds_payment_kind_rule (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    kind_code VARCHAR(32) NOT NULL REFERENCES reference.tds_payment_kind(code),
    effective_from DATE NOT NULL,
    effective_to DATE NULL,
    suggested_rate NUMERIC(5,2) NOT NULL,
    threshold_rule VARCHAR(16) NOT NULL,
    single_bill_threshold NUMERIC(19,4) NULL,
    annual_threshold NUMERIC(19,4) NULL,
    no_pan_rate NUMERIC(5,2) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_tds_payment_kind_rule_kind_from UNIQUE (kind_code, effective_from),
    CONSTRAINT ck_tds_payment_kind_rule_dates CHECK (effective_to IS NULL OR effective_to >= effective_from),
    CONSTRAINT ck_tds_payment_kind_rule_rates CHECK (
        suggested_rate BETWEEN 0 AND 100 AND no_pan_rate BETWEEN 0 AND 100),
    CONSTRAINT ck_tds_payment_kind_rule_threshold_rule CHECK (threshold_rule IN ('NONE', 'ANNUAL', 'SINGLE_OR_ANNUAL')),
    CONSTRAINT ck_tds_payment_kind_rule_thresholds CHECK (
        (single_bill_threshold IS NULL OR single_bill_threshold >= 0)
        AND (annual_threshold IS NULL OR annual_threshold >= 0)),
    -- The thresholds a rule needs are there, and a rule carries none it does not use.
    CONSTRAINT ck_tds_payment_kind_rule_threshold_shape CHECK (
        (threshold_rule = 'NONE' AND single_bill_threshold IS NULL AND annual_threshold IS NULL)
        OR (threshold_rule = 'ANNUAL' AND single_bill_threshold IS NULL AND annual_threshold IS NOT NULL)
        OR (threshold_rule = 'SINGLE_OR_ANNUAL' AND single_bill_threshold IS NOT NULL AND annual_threshold IS NOT NULL))
);

-- Seed (W-125.5 §2 "Payment kinds seeded"; research notes tds_law_2026.md:51-61).
-- Manpower supply sits under the contractor kinds: the Finance Act 2026 made it "work" (tds_law_2026.md:202,212).
INSERT INTO reference.tds_payment_kind (code, name, act_section, table_sl_no, sub_item, sort_order) VALUES
    ('PROFESSIONAL_FEES', 'Professional fees', '393(1)', '6(iii)', 'D(b)', 10),
    ('TECHNICAL_FEES', 'Technical services, call centre', '393(1)', '6(iii)', 'D(a)', 20),
    ('CONTRACTOR_INDIVIDUAL', 'Contractor – individual or HUF (incl. manpower supply)', '393(1)', '6(i)', 'D(a)', 30),
    ('CONTRACTOR_OTHER', 'Contractor – firm, company, others (incl. manpower supply)', '393(1)', '6(i)', 'D(b)', 40),
    ('DIRECTOR_FEES', 'Director sitting fees (not salary)', '393(1)', '6(iii)', 'D(b)', 50)
ON CONFLICT (code) DO NOTHING;

INSERT INTO reference.tds_payment_kind_rule
    (kind_code, effective_from, suggested_rate, threshold_rule, single_bill_threshold, annual_threshold, no_pan_rate)
VALUES
    ('PROFESSIONAL_FEES', DATE '2026-04-01', 10.00, 'ANNUAL', NULL, 50000.0000, 20.00),
    ('TECHNICAL_FEES', DATE '2026-04-01', 2.00, 'ANNUAL', NULL, 50000.0000, 20.00),
    ('CONTRACTOR_INDIVIDUAL', DATE '2026-04-01', 1.00, 'SINGLE_OR_ANNUAL', 30000.0000, 100000.0000, 20.00),
    ('CONTRACTOR_OTHER', DATE '2026-04-01', 2.00, 'SINGLE_OR_ANNUAL', 30000.0000, 100000.0000, 20.00),
    ('DIRECTOR_FEES', DATE '2026-04-01', 10.00, 'NONE', NULL, NULL, 20.00)
ON CONFLICT (kind_code, effective_from) DO NOTHING;

-- Default privileges (infra/postgres/03-grants.sql:32) already give app_user SELECT on new reference tables;
-- named here so the script states what the application may do.
GRANT SELECT ON reference.tds_payment_kind TO app_user;
GRANT SELECT ON reference.tds_payment_kind_rule TO app_user;
