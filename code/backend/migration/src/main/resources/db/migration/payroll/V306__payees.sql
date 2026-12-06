-- Migration: V306__payees.sql
-- Schema: payroll, reference, core
-- Purpose: W-125.6 payees - consultants, contractors and directors paid outside the pay run.
--   1. payroll.payee: LINKED (points at a core.employee whose name, PAN and bank stay on the employee record)
--      or OUTSIDE (holds its own legal name, PAN, bank, address). Bank columns copy core.employee_bank
--      (core/V019__employee_bank.sql:4-18) and its transfer_type (core/V260__employee_bank_transfer_type_and_narration.sql:10-16),
--      and keep the names bank_account_number and ifsc_code, which the audit writer redacts
--      (shared/audit/AuditWriter.java:58,74-75).
--   2. payroll.payee_tds_certificate: lower-deduction certificates (Form 128 / s.395) per payee and kind.
--   3. Actions payroll.payee.read and payroll.payee.manage, granted to platform-admin, tenant-admin,
--      payroll-officer and hr; new tenants through a trigger, existing tenants by a backfill (core/V302:121-181).
-- Expand only: the previous release reads none of this.
-- ${...} is safe here: Flyway placeholder replacement has been off since W-20.1.

-- ─────────────────────────────────────────────────────────────────────────────
-- 1. Payee
-- ─────────────────────────────────────────────────────────────────────────────
CREATE TABLE payroll.payee (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES core.tenant(tenant_id),
    payee_type VARCHAR(8) NOT NULL,
    -- LINKED only. Checked against the caller's tenant in PayeeService before the insert: a plain FK is
    -- not tenant-scoped (as payroll/V225__tds_challans.sql:60-61).
    employee_id UUID NULL REFERENCES core.employee(id),
    legal_name VARCHAR(200) NULL,
    constitution VARCHAR(12) NOT NULL DEFAULT 'INDIVIDUAL',
    pan CHAR(10) NULL CHECK (pan ~ '^[A-Z]{5}[0-9]{4}[A-Z]$'),
    -- "PAN not linked with Aadhaar": the no-PAN rate applies (W-125.7).
    pan_inoperative BOOLEAN NOT NULL DEFAULT false,
    gstin VARCHAR(15) NULL CHECK (gstin ~ '^[0-9A-Z]{15}$'),
    email VARCHAR(254) NULL,
    phone VARCHAR(20) NULL,
    address VARCHAR(500) NULL,
    default_kind_code VARCHAR(32) NOT NULL REFERENCES reference.tds_payment_kind(code),
    own_rate_percent NUMERIC(5,2) NULL,
    own_rate_reason VARCHAR(500) NULL,
    fee_basis VARCHAR(8) NULL,
    fee_rate NUMERIC(19,4) NULL,
    -- OUTSIDE only. A LINKED payee is paid to the employee's own bank (core.employee_bank).
    payment_mode VARCHAR(32) NULL,
    account_holder_name VARCHAR(100) NULL,
    bank_name VARCHAR(128) NULL,
    ifsc_code VARCHAR(20) NULL,
    -- Text, never numeric: a numeric column loses leading zeros (core/V019__employee_bank.sql:23-25).
    bank_account_number VARCHAR(64) NULL,
    bank_account_type VARCHAR(32) NULL,
    transfer_type VARCHAR(16) NULL,
    status VARCHAR(8) NOT NULL DEFAULT 'ACTIVE',
    -- May be in the future: W-125.13 sets it ahead for a planned conversion; bills up to it stay allowed.
    closed_on DATE NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT 'system',
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by VARCHAR(100) NOT NULL DEFAULT 'system',
    CONSTRAINT ck_payee_type CHECK (payee_type IN ('LINKED', 'OUTSIDE')),
    CONSTRAINT ck_payee_constitution CHECK (constitution IN ('INDIVIDUAL', 'HUF', 'FIRM', 'COMPANY', 'OTHER')),
    -- LINKED: the employee is set, always an individual, and PAN and bank live on the employee record only.
    -- OUTSIDE: no employee, and a legal name.
    CONSTRAINT ck_payee_linked_shape CHECK (
        (payee_type = 'LINKED'
            AND employee_id IS NOT NULL
            AND constitution = 'INDIVIDUAL'
            AND pan IS NULL
            AND payment_mode IS NULL AND account_holder_name IS NULL AND bank_name IS NULL
            AND ifsc_code IS NULL AND bank_account_number IS NULL AND bank_account_type IS NULL
            AND transfer_type IS NULL)
        OR (payee_type = 'OUTSIDE' AND employee_id IS NULL AND legal_name IS NOT NULL)),
    CONSTRAINT ck_payee_own_rate CHECK (own_rate_percent IS NULL OR own_rate_percent BETWEEN 0 AND 100),
    CONSTRAINT ck_payee_fee_basis CHECK (fee_basis IS NULL OR fee_basis IN ('FIXED', 'HOURLY', 'DAILY', 'MONTHLY')),
    CONSTRAINT ck_payee_fee_rate CHECK (fee_rate IS NULL OR fee_rate >= 0),
    -- A fee rate is a basis and an amount, both or neither.
    CONSTRAINT ck_payee_fee_pair CHECK ((fee_basis IS NULL) = (fee_rate IS NULL)),
    CONSTRAINT ck_payee_transfer_type CHECK (transfer_type IS NULL OR transfer_type IN ('FT', 'IMPS', 'NEFT', 'RTGS')),
    CONSTRAINT ck_payee_status CHECK (status IN ('ACTIVE', 'CLOSED')),
    CONSTRAINT ck_payee_closed_on CHECK (status <> 'CLOSED' OR closed_on IS NOT NULL)
);

-- One open payee per employee (W-125.6 §4). Every index leads with tenant_id (DEBT-018).
CREATE UNIQUE INDEX uk_payee_tenant_employee_open
    ON payroll.payee (tenant_id, employee_id) WHERE status = 'ACTIVE';
CREATE INDEX idx_payee_tenant_status ON payroll.payee (tenant_id, status);
CREATE INDEX idx_payee_tenant_pan ON payroll.payee (tenant_id, pan);
CREATE INDEX idx_payee_tenant_employee ON payroll.payee (tenant_id, employee_id);
-- Foreign key looked up alone (README rule 5).
CREATE INDEX idx_payee_tenant_default_kind ON payroll.payee (tenant_id, default_kind_code);

ALTER TABLE payroll.payee ENABLE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation ON payroll.payee
    USING (
      tenant_id = CASE
        WHEN current_setting('app.current_tenant_id', true) IS NULL THEN NULL
        WHEN current_setting('app.current_tenant_id', true) = '' THEN NULL
        ELSE current_setting('app.current_tenant_id', true)::uuid
      END
    );

GRANT SELECT, INSERT, UPDATE, DELETE ON payroll.payee TO app_user;

-- ─────────────────────────────────────────────────────────────────────────────
-- 2. Lower-deduction certificates
-- ─────────────────────────────────────────────────────────────────────────────
CREATE TABLE payroll.payee_tds_certificate (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES core.tenant(tenant_id),
    payee_id UUID NOT NULL REFERENCES payroll.payee(id),
    certificate_number VARCHAR(32) NOT NULL,
    kind_code VARCHAR(32) NOT NULL REFERENCES reference.tds_payment_kind(code),
    -- 0 allowed: a nil-deduction certificate.
    rate_percent NUMERIC(5,2) NOT NULL,
    valid_from DATE NOT NULL,
    valid_to DATE NOT NULL,
    amount_limit NUMERIC(19,4) NOT NULL,
    retired_at TIMESTAMPTZ NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT 'system',
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by VARCHAR(100) NOT NULL DEFAULT 'system',
    CONSTRAINT ck_payee_tds_certificate_rate CHECK (rate_percent BETWEEN 0 AND 100),
    CONSTRAINT ck_payee_tds_certificate_dates CHECK (valid_to >= valid_from),
    CONSTRAINT ck_payee_tds_certificate_limit CHECK (amount_limit >= 0)
);

-- Overlapping periods for one kind are refused by PayeeService; this index serves that lookup.
CREATE INDEX idx_payee_tds_certificate_tenant_payee_kind_from
    ON payroll.payee_tds_certificate (tenant_id, payee_id, kind_code, valid_from);
-- Foreign key looked up alone (README rule 5).
CREATE INDEX idx_payee_tds_certificate_tenant_kind
    ON payroll.payee_tds_certificate (tenant_id, kind_code);

ALTER TABLE payroll.payee_tds_certificate ENABLE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation ON payroll.payee_tds_certificate
    USING (
      tenant_id = CASE
        WHEN current_setting('app.current_tenant_id', true) IS NULL THEN NULL
        WHEN current_setting('app.current_tenant_id', true) = '' THEN NULL
        ELSE current_setting('app.current_tenant_id', true)::uuid
      END
    );

GRANT SELECT, INSERT, UPDATE, DELETE ON payroll.payee_tds_certificate TO app_user;

-- ─────────────────────────────────────────────────────────────────────────────
-- 3. Actions and grants (core/V302__letter_templates.sql:121-181)
-- ─────────────────────────────────────────────────────────────────────────────
INSERT INTO reference.action (code, name, module, description) VALUES
    ('payroll.payee.read', 'View payees', 'payroll', 'List and open consultants, contractors and directors paid outside the pay run, their certificates and bills'),
    ('payroll.payee.manage', 'Manage payees', 'payroll', 'Add, edit, close and reopen payees and their lower-deduction certificates')
ON CONFLICT (code) DO NOTHING;

CREATE OR REPLACE FUNCTION core.grant_payee_actions(p_tenant_id UUID)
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
        ('platform-admin', 'payroll.payee.read'),
        ('tenant-admin', 'payroll.payee.read'),
        ('payroll-officer', 'payroll.payee.read'),
        ('hr', 'payroll.payee.read'),
        ('platform-admin', 'payroll.payee.manage'),
        ('tenant-admin', 'payroll.payee.manage'),
        ('payroll-officer', 'payroll.payee.manage'),
        ('hr', 'payroll.payee.manage')
    ) AS grants (role_code, action_code)
    JOIN core.role r
        ON r.tenant_id = p_tenant_id
       AND r.code = grants.role_code
       AND r.is_system
    ON CONFLICT (tenant_id, role_id, action_code) DO NOTHING;
END;
$$;

REVOKE EXECUTE ON FUNCTION core.grant_payee_actions(UUID) FROM PUBLIC;

CREATE OR REPLACE FUNCTION core.tenant_grant_payee_actions()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    PERFORM core.grant_payee_actions(NEW.tenant_id);
    RETURN NEW;
END;
$$;

REVOKE EXECUTE ON FUNCTION core.tenant_grant_payee_actions() FROM PUBLIC;

-- Its name sorts after tenant_seed_system_roles, so it fires once the roles exist.
DROP TRIGGER IF EXISTS tenant_seed_system_roles_payees ON core.tenant;
CREATE TRIGGER tenant_seed_system_roles_payees
    AFTER INSERT ON core.tenant
    FOR EACH ROW
    EXECUTE FUNCTION core.tenant_grant_payee_actions();

SELECT core.grant_payee_actions(t.tenant_id) FROM core.tenant t;
