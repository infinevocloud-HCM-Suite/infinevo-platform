-- Migration: V308__tds_form_140.sql
-- Schema: payroll
-- Purpose: W-125.10 Form 140 (was 26Q) beside Form 138 on the quarterly TDS return.
--   1. payroll.tds_challan gains form ('138' or '140'); every existing challan is 138.
--   2. payroll.tds_return gains form; the unique key becomes (tenant_id, form, financial_year, quarter), so a
--      quarter is filed for Form 138 and Form 140 separately. The wider index is built before the narrower
--      uk_tds_return_quarter (payroll/V225__tds_challans.sql:96) is dropped.
--   3. payroll.tds_challan_payee_allocation: a Form 140 challan allocated to rows of W-125.7's deduction ledger
--      (payroll.payee_tds_deduction, V307), the shape of payroll.tds_challan_allocation (V225:45-81).
-- Expand: columns added with a default; the previous release never writes a 140 row.
-- ${...} is safe here: Flyway placeholder replacement has been off since W-20.1.

-- ─────────────────────────────────────────────────────────────────────────────
-- 1. Challans per form (existing tenant_id + RLS, V225:34-43)
-- ─────────────────────────────────────────────────────────────────────────────
ALTER TABLE payroll.tds_challan
    ADD COLUMN form VARCHAR(3) NOT NULL DEFAULT '138';

ALTER TABLE payroll.tds_challan
    ADD CONSTRAINT ck_tds_challan_form CHECK (form IN ('138', '140'));

CREATE INDEX idx_tds_challan_tenant_form_fy_quarter
    ON payroll.tds_challan (tenant_id, form, financial_year, quarter);

-- ─────────────────────────────────────────────────────────────────────────────
-- 2. Filed returns per form (existing tenant_id + RLS, V225:98-107)
-- ─────────────────────────────────────────────────────────────────────────────
ALTER TABLE payroll.tds_return
    ADD COLUMN form VARCHAR(3) NOT NULL DEFAULT '138';

ALTER TABLE payroll.tds_return
    ADD CONSTRAINT ck_tds_return_form CHECK (form IN ('138', '140'));

CREATE UNIQUE INDEX uk_tds_return_form_quarter
    ON payroll.tds_return (tenant_id, form, financial_year, quarter);

DROP INDEX payroll.uk_tds_return_quarter;

-- ─────────────────────────────────────────────────────────────────────────────
-- 3. Form 140 challan allocation to the deduction ledger
-- ─────────────────────────────────────────────────────────────────────────────
CREATE TABLE payroll.tds_challan_payee_allocation (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES core.tenant(tenant_id),
    challan_id UUID NOT NULL REFERENCES payroll.tds_challan(id) ON DELETE CASCADE,
    deduction_id UUID NOT NULL REFERENCES payroll.payee_tds_deduction(id),
    allocated_tax NUMERIC(14,2) NOT NULL CHECK (allocated_tax >= 0),
    allocated_surcharge NUMERIC(14,2) NOT NULL DEFAULT 0.00 CHECK (allocated_surcharge >= 0),
    allocated_cess NUMERIC(14,2) NOT NULL DEFAULT 0.00 CHECK (allocated_cess >= 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT 'system',
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by VARCHAR(100) NOT NULL DEFAULT 'system'
);

-- deduction_id is checked against the caller's tenant in PayeeAllocationService before the insert: a plain FK
-- is not tenant-scoped (as V225:60-61). That the challan is form 140 is checked there too.

-- Also covers the challan_id foreign key. Both indexes lead with tenant_id (DEBT-018).
CREATE UNIQUE INDEX uk_tds_challan_payee_alloc_challan_deduction
    ON payroll.tds_challan_payee_allocation (tenant_id, challan_id, deduction_id);

CREATE INDEX idx_tds_challan_payee_alloc_deduction
    ON payroll.tds_challan_payee_allocation (tenant_id, deduction_id);

ALTER TABLE payroll.tds_challan_payee_allocation ENABLE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation ON payroll.tds_challan_payee_allocation
    USING (
      tenant_id = CASE
        WHEN current_setting('app.current_tenant_id', true) IS NULL THEN NULL
        WHEN current_setting('app.current_tenant_id', true) = '' THEN NULL
        ELSE current_setting('app.current_tenant_id', true)::uuid
      END
    );

GRANT SELECT, INSERT, UPDATE, DELETE ON payroll.tds_challan_payee_allocation TO app_user;
