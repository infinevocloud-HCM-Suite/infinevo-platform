-- Migration: V307__payee_bills.sql
-- Schema: payroll, reference, core
-- Purpose: W-125.7 payee bills with TDS.
--   1. payroll.payee_bill: one bill for one payee - amounts, TDS worked out on approval, status, payment.
--      Also carries W-125.9's timesheet columns (source, period, quantity, unit, rate), so W-125.9 adds no
--      migration (W-125.9 §4 "What this part assumes from W-125.7").
--   2. payroll.payee_bill_line: one or more lines per bill; a fixed-fee bill has one LUMP_SUM line.
--   3. payroll.payee_tds_deduction: the deduction ledger - one row per taxed piece of an approved bill, and one
--      per bill left untaxed below the threshold. Ids are stable: W-125.10's challan allocation points at them.
--      Insert, supersede and cancel only: app_user may not DELETE.
--   4. Actions payroll.payee_bill.manage and payroll.payee_bill.approve, granted to platform-admin, tenant-admin
--      and payroll-officer - not hr (founder, 2026-12-05); new tenants through a trigger, existing tenants by a
--      backfill (core/V302__letter_templates.sql:121-181).
-- Expand only: the previous release reads none of this.
-- ${...} is safe here: Flyway placeholder replacement has been off since W-20.1.

-- ─────────────────────────────────────────────────────────────────────────────
-- 1. Bills
-- ─────────────────────────────────────────────────────────────────────────────
CREATE TABLE payroll.payee_bill (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES core.tenant(tenant_id),
    -- Checked against the caller's tenant in PayeeBillService before the insert: a plain FK is not
    -- tenant-scoped (as payroll/V225__tds_challans.sql:60-61).
    payee_id UUID NOT NULL REFERENCES payroll.payee(id),
    kind_code VARCHAR(32) NOT NULL REFERENCES reference.tds_payment_kind(code),
    source VARCHAR(10) NOT NULL DEFAULT 'FIXED_FEE',
    invoice_number VARCHAR(50) NULL,
    -- The day the expense is booked. Bills before 2026-04-01 belong to the 1961 Act (26Q) and are refused.
    credit_date DATE NOT NULL,
    financial_year VARCHAR(9) NOT NULL CHECK (financial_year ~ '^[0-9]{4}-[0-9]{4}$'),
    description VARCHAR(500) NULL,
    taxable_amount NUMERIC(19,4) NOT NULL,
    gst_amount NUMERIC(19,4) NOT NULL DEFAULT 0,
    gst_shown_separately BOOLEAN NOT NULL DEFAULT true,
    -- Previewed on a draft, fixed on approval (W-125.7 §3).
    tds_base NUMERIC(19,4) NOT NULL DEFAULT 0,
    tds_amount NUMERIC(19,4) NOT NULL DEFAULT 0,
    -- True once this bill crossed the threshold and was taxed on its own approval.
    tds_applied BOOLEAN NOT NULL DEFAULT false,
    -- Set on an earlier untaxed bill when a later bill's catch-up taxed it, so it is never taxed twice.
    caught_up_by_bill_id UUID NULL REFERENCES payroll.payee_bill(id),
    recovery_applied NUMERIC(19,4) NOT NULL DEFAULT 0,
    recovery_carried NUMERIC(19,4) NOT NULL DEFAULT 0,
    net_payable NUMERIC(19,4) NOT NULL DEFAULT 0,
    status VARCHAR(10) NOT NULL DEFAULT 'DRAFT',
    approved_by VARCHAR(100) NULL,
    approved_at TIMESTAMPTZ NULL,
    paid_on DATE NULL,
    payment_mode VARCHAR(16) NULL,
    payment_reference VARCHAR(64) NULL,
    cancelled_by VARCHAR(100) NULL,
    cancelled_at TIMESTAMPTZ NULL,
    cancelled_reason VARCHAR(500) NULL,
    -- W-125.9: a TIMESHEET bill's period, hours or days, unit and the payee's rate copied when the bill was made.
    -- A fixed-fee bill may set the period.
    period_from DATE NULL,
    period_to DATE NULL,
    quantity NUMERIC(12,2) NULL,
    unit VARCHAR(10) NULL,
    rate NUMERIC(19,4) NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT 'system',
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by VARCHAR(100) NOT NULL DEFAULT 'system',
    CONSTRAINT ck_payee_bill_source CHECK (source IN ('FIXED_FEE', 'TIMESHEET', 'OPENING')),
    CONSTRAINT ck_payee_bill_credit_date CHECK (credit_date >= DATE '2026-04-01'),
    CONSTRAINT ck_payee_bill_amounts CHECK (
        taxable_amount >= 0 AND gst_amount >= 0 AND tds_base >= 0 AND tds_amount >= 0
        AND recovery_applied >= 0 AND recovery_carried >= 0 AND net_payable >= 0),
    CONSTRAINT ck_payee_bill_status CHECK (status IN ('DRAFT', 'APPROVED', 'PAID', 'CANCELLED')),
    CONSTRAINT ck_payee_bill_payment_mode CHECK (
        payment_mode IS NULL OR payment_mode IN ('BANK_TRANSFER', 'CHEQUE', 'CASH', 'UPI')),
    CONSTRAINT ck_payee_bill_unit CHECK (unit IS NULL OR unit IN ('HOUR', 'DAY', 'MONTH', 'LUMP_SUM')),
    CONSTRAINT ck_payee_bill_quantity_rate CHECK ((quantity IS NULL OR quantity >= 0) AND (rate IS NULL OR rate >= 0)),
    CONSTRAINT ck_payee_bill_period CHECK (period_from IS NULL OR period_to IS NULL OR period_to >= period_from),
    CONSTRAINT ck_payee_bill_timesheet_shape CHECK (
        source <> 'TIMESHEET'
        OR (period_from IS NOT NULL AND period_to IS NOT NULL AND quantity IS NOT NULL
            AND unit IS NOT NULL AND rate IS NOT NULL)),
    CONSTRAINT ck_payee_bill_not_self_caught_up CHECK (caught_up_by_bill_id IS NULL OR caught_up_by_bill_id <> id)
);

-- One live bill per payee invoice number. Every index leads with tenant_id (DEBT-018).
CREATE UNIQUE INDEX uk_payee_bill_tenant_payee_invoice
    ON payroll.payee_bill (tenant_id, payee_id, invoice_number)
    WHERE invoice_number IS NOT NULL AND status <> 'CANCELLED';
-- Year to date per payee, kind and year (the threshold test, W-125.7 §3).
CREATE INDEX idx_payee_bill_tenant_payee_kind_fy
    ON payroll.payee_bill (tenant_id, payee_id, kind_code, financial_year);
-- W-125.9's overlap check: timesheet bills of a payee whose period overlaps [from, to].
CREATE INDEX idx_payee_bill_tenant_payee_period_from
    ON payroll.payee_bill (tenant_id, payee_id, period_from);
CREATE INDEX idx_payee_bill_tenant_status_credit_date
    ON payroll.payee_bill (tenant_id, status, credit_date DESC);
CREATE INDEX idx_payee_bill_tenant_caught_up_by
    ON payroll.payee_bill (tenant_id, caught_up_by_bill_id);
-- Foreign key looked up alone (README rule 5).
CREATE INDEX idx_payee_bill_tenant_kind ON payroll.payee_bill (tenant_id, kind_code);

ALTER TABLE payroll.payee_bill ENABLE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation ON payroll.payee_bill
    USING (
      tenant_id = CASE
        WHEN current_setting('app.current_tenant_id', true) IS NULL THEN NULL
        WHEN current_setting('app.current_tenant_id', true) = '' THEN NULL
        ELSE current_setting('app.current_tenant_id', true)::uuid
      END
    );

GRANT SELECT, INSERT, UPDATE, DELETE ON payroll.payee_bill TO app_user;

-- ─────────────────────────────────────────────────────────────────────────────
-- 2. Bill lines (editable only while the bill is a draft; PayeeBillService enforces it)
-- ─────────────────────────────────────────────────────────────────────────────
CREATE TABLE payroll.payee_bill_line (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES core.tenant(tenant_id),
    bill_id UUID NOT NULL REFERENCES payroll.payee_bill(id) ON DELETE CASCADE,
    line_no INT NOT NULL,
    description VARCHAR(500) NOT NULL,
    quantity NUMERIC(12,2) NOT NULL,
    unit VARCHAR(10) NOT NULL,
    rate NUMERIC(19,4) NOT NULL,
    amount NUMERIC(19,4) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT 'system',
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by VARCHAR(100) NOT NULL DEFAULT 'system',
    CONSTRAINT ck_payee_bill_line_no CHECK (line_no >= 1),
    CONSTRAINT ck_payee_bill_line_unit CHECK (unit IN ('HOUR', 'DAY', 'MONTH', 'LUMP_SUM')),
    CONSTRAINT ck_payee_bill_line_amounts CHECK (quantity >= 0 AND rate >= 0 AND amount >= 0)
);

-- Also covers the bill_id foreign key.
CREATE UNIQUE INDEX uk_payee_bill_line_tenant_bill_line
    ON payroll.payee_bill_line (tenant_id, bill_id, line_no);

ALTER TABLE payroll.payee_bill_line ENABLE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation ON payroll.payee_bill_line
    USING (
      tenant_id = CASE
        WHEN current_setting('app.current_tenant_id', true) IS NULL THEN NULL
        WHEN current_setting('app.current_tenant_id', true) = '' THEN NULL
        ELSE current_setting('app.current_tenant_id', true)::uuid
      END
    );

GRANT SELECT, INSERT, UPDATE, DELETE ON payroll.payee_bill_line TO app_user;

-- ─────────────────────────────────────────────────────────────────────────────
-- 3. Deduction ledger
-- ─────────────────────────────────────────────────────────────────────────────
CREATE TABLE payroll.payee_tds_deduction (
    -- Stable: never re-used or rewritten. payroll.tds_challan_payee_allocation.deduction_id (V308) points here.
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES core.tenant(tenant_id),
    -- The bill whose approval wrote the row.
    bill_id UUID NOT NULL REFERENCES payroll.payee_bill(id),
    -- The bill whose amount is taxed: the same bill, or an earlier one for a catch-up row.
    taxed_bill_id UUID NOT NULL REFERENCES payroll.payee_bill(id),
    payee_id UUID NOT NULL REFERENCES payroll.payee(id),
    kind_code VARCHAR(32) NOT NULL REFERENCES reference.tds_payment_kind(code),
    financial_year VARCHAR(9) NOT NULL CHECK (financial_year ~ '^[0-9]{4}-[0-9]{4}$'),
    quarter VARCHAR(2) NOT NULL CHECK (quarter IN ('Q1', 'Q2', 'Q3', 'Q4')),
    deduction_date DATE NOT NULL,
    -- Amount paid or credited, excluding GST shown separately.
    amount NUMERIC(19,4) NOT NULL,
    rate_percent NUMERIC(5,2) NOT NULL,
    tds_amount NUMERIC(19,4) NOT NULL,
    rate_reason VARCHAR(16) NOT NULL,
    certificate_id UUID NULL REFERENCES payroll.payee_tds_certificate(id),
    pan_snapshot CHAR(10) NULL,
    is_catch_up BOOLEAN NOT NULL DEFAULT false,
    -- A BELOW_THRESHOLD row later taxed by a catch-up points at the catch-up row; it is kept, not deleted.
    superseded_by UUID NULL REFERENCES payroll.payee_tds_deduction(id),
    source VARCHAR(8) NOT NULL DEFAULT 'BILL',
    cancelled_at TIMESTAMPTZ NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT 'system',
    CONSTRAINT ck_payee_tds_deduction_amounts CHECK (amount >= 0 AND tds_amount >= 0),
    CONSTRAINT ck_payee_tds_deduction_rate CHECK (rate_percent BETWEEN 0 AND 100),
    CONSTRAINT ck_payee_tds_deduction_reason CHECK (
        rate_reason IN ('COMPANY', 'PAYEE', 'CERTIFICATE', 'NO_PAN', 'BELOW_THRESHOLD')),
    CONSTRAINT ck_payee_tds_deduction_certificate CHECK ((rate_reason = 'CERTIFICATE') = (certificate_id IS NOT NULL)),
    CONSTRAINT ck_payee_tds_deduction_source CHECK (source IN ('BILL', 'OPENING')),
    CONSTRAINT ck_payee_tds_deduction_not_self_superseded CHECK (superseded_by IS NULL OR superseded_by <> id)
);

-- Every index leads with tenant_id (DEBT-018).
CREATE INDEX idx_payee_tds_deduction_tenant_fy_quarter
    ON payroll.payee_tds_deduction (tenant_id, financial_year, quarter);
CREATE INDEX idx_payee_tds_deduction_tenant_payee_kind_fy
    ON payroll.payee_tds_deduction (tenant_id, payee_id, kind_code, financial_year);
CREATE INDEX idx_payee_tds_deduction_tenant_certificate
    ON payroll.payee_tds_deduction (tenant_id, certificate_id);
CREATE INDEX idx_payee_tds_deduction_tenant_bill
    ON payroll.payee_tds_deduction (tenant_id, bill_id);
-- Foreign keys looked up alone (README rule 5).
CREATE INDEX idx_payee_tds_deduction_tenant_taxed_bill
    ON payroll.payee_tds_deduction (tenant_id, taxed_bill_id);
CREATE INDEX idx_payee_tds_deduction_tenant_superseded_by
    ON payroll.payee_tds_deduction (tenant_id, superseded_by);
CREATE INDEX idx_payee_tds_deduction_tenant_kind
    ON payroll.payee_tds_deduction (tenant_id, kind_code);

ALTER TABLE payroll.payee_tds_deduction ENABLE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation ON payroll.payee_tds_deduction
    USING (
      tenant_id = CASE
        WHEN current_setting('app.current_tenant_id', true) IS NULL THEN NULL
        WHEN current_setting('app.current_tenant_id', true) = '' THEN NULL
        ELSE current_setting('app.current_tenant_id', true)::uuid
      END
    );

-- Insert, supersede (superseded_by) and cancel (cancelled_at) only: a ledger row is never deleted, so its id
-- stays valid for the challan allocation. A REVOKE and not only a narrower GRANT: ALTER DEFAULT PRIVILEGES
-- (infra/postgres/03-grants.sql:29) already gave app_user DELETE (core/V008__audit_log.sql:38-44).
GRANT SELECT, INSERT, UPDATE ON payroll.payee_tds_deduction TO app_user;
REVOKE DELETE, TRUNCATE ON payroll.payee_tds_deduction FROM app_user;

-- ─────────────────────────────────────────────────────────────────────────────
-- 4. Actions and grants (core/V302__letter_templates.sql:121-181). Not hr (founder, 2026-12-05): HR reads
--    bills through payroll.payee.read (V306).
-- ─────────────────────────────────────────────────────────────────────────────
INSERT INTO reference.action (code, name, module, description) VALUES
    ('payroll.payee_bill.manage', 'Manage payee bills', 'payroll', 'Create and edit payee bills, record opening entries, mark bills paid and cancel them'),
    ('payroll.payee_bill.approve', 'Approve payee bills', 'payroll', 'Approve a payee bill, which fixes its TDS and writes the deduction ledger')
ON CONFLICT (code) DO NOTHING;

CREATE OR REPLACE FUNCTION core.grant_payee_bill_actions(p_tenant_id UUID)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    IF p_tenant_id = '00000000-0000-0000-0000-000000000001'::uuid THEN
        RETURN;
    END IF;

    INSERT INTO core.role_action (tenant_id, role_id, action_code)
    SELECT p_tenant_id, r.id, grants.action_code
    FROM (VALUES
        ('platform-admin', 'payroll.payee_bill.manage'),
        ('tenant-admin', 'payroll.payee_bill.manage'),
        ('payroll-officer', 'payroll.payee_bill.manage'),
        ('platform-admin', 'payroll.payee_bill.approve'),
        ('tenant-admin', 'payroll.payee_bill.approve'),
        ('payroll-officer', 'payroll.payee_bill.approve')
    ) AS grants (role_code, action_code)
    JOIN core.role r
        ON r.tenant_id = p_tenant_id
       AND r.code = grants.role_code
       AND r.is_system
    ON CONFLICT (tenant_id, role_id, action_code) DO NOTHING;
END;
$$;

REVOKE EXECUTE ON FUNCTION core.grant_payee_bill_actions(UUID) FROM PUBLIC;

CREATE OR REPLACE FUNCTION core.tenant_grant_payee_bill_actions()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    PERFORM core.grant_payee_bill_actions(NEW.tenant_id);
    RETURN NEW;
END;
$$;

REVOKE EXECUTE ON FUNCTION core.tenant_grant_payee_bill_actions() FROM PUBLIC;

-- Its name sorts after tenant_seed_system_roles, so it fires once the roles exist.
DROP TRIGGER IF EXISTS tenant_seed_system_roles_payee_bills ON core.tenant;
CREATE TRIGGER tenant_seed_system_roles_payee_bills
    AFTER INSERT ON core.tenant
    FOR EACH ROW
    EXECUTE FUNCTION core.tenant_grant_payee_bill_actions();

SELECT core.grant_payee_bill_actions(t.tenant_id) FROM core.tenant t;
