-- Migration: V305.1__tds_payee_rates.sql
-- Schema: payroll, reference, core
-- Purpose: W-125.5 TDS rates for consultant and contractor payments - the company's values. The payment kinds and
--   their suggested values are reference/V305__tds_payment_kinds.sql, applied just before this script.
--   1. payroll.tds_payee_rate_setting: the company's own values per kind (a kind with no row uses the suggestion),
--      the shape of payroll.org_pt_override (V065__org_pt_override.sql:4-15).
--   2. payroll.tds_payee_rate_history: one row per save or reset, as payroll.pt_history (V067__pt_history.sql:4-16).
--      Never changed: app_user may SELECT and INSERT only.
--   3. Action payroll.tds_rate.manage, granted to platform-admin, tenant-admin, payroll-officer and hr; new tenants
--      through a trigger, existing tenants by a backfill (core/V302__letter_templates.sql:121-181).
-- Expand only: the previous release reads none of this.
-- ${...} is safe here: Flyway placeholder replacement has been off since W-20.1.

-- ─────────────────────────────────────────────────────────────────────────────
-- 1. Company values per kind
-- ─────────────────────────────────────────────────────────────────────────────
CREATE TABLE payroll.tds_payee_rate_setting (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES core.tenant(tenant_id),
    kind_code VARCHAR(32) NOT NULL REFERENCES reference.tds_payment_kind(code),
    rate_percent NUMERIC(5,2) NOT NULL,
    single_bill_threshold NUMERIC(19,4) NULL,
    annual_threshold NUMERIC(19,4) NULL,
    no_pan_rate_percent NUMERIC(5,2) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT 'system',
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by VARCHAR(100) NOT NULL DEFAULT 'system',
    CONSTRAINT ck_tds_payee_rate_setting_rates CHECK (
        rate_percent BETWEEN 0 AND 100 AND no_pan_rate_percent BETWEEN 0 AND 100),
    CONSTRAINT ck_tds_payee_rate_setting_thresholds CHECK (
        (single_bill_threshold IS NULL OR single_bill_threshold >= 0)
        AND (annual_threshold IS NULL OR annual_threshold >= 0))
);

-- One row per kind per company. Leads with tenant_id (DEBT-018) and covers the kind_code foreign key.
CREATE UNIQUE INDEX uk_tds_payee_rate_setting_tenant_kind
    ON payroll.tds_payee_rate_setting (tenant_id, kind_code);

ALTER TABLE payroll.tds_payee_rate_setting ENABLE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation ON payroll.tds_payee_rate_setting
    USING (
      tenant_id = CASE
        WHEN current_setting('app.current_tenant_id', true) IS NULL THEN NULL
        WHEN current_setting('app.current_tenant_id', true) = '' THEN NULL
        ELSE current_setting('app.current_tenant_id', true)::uuid
      END
    );

GRANT SELECT, INSERT, UPDATE, DELETE ON payroll.tds_payee_rate_setting TO app_user;

-- ─────────────────────────────────────────────────────────────────────────────
-- 2. History of every save and reset
-- ─────────────────────────────────────────────────────────────────────────────
CREATE TABLE payroll.tds_payee_rate_history (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES core.tenant(tenant_id),
    kind_code VARCHAR(32) NOT NULL REFERENCES reference.tds_payment_kind(code),
    operation VARCHAR(8) NOT NULL CHECK (operation IN ('SET', 'RESET')),
    -- The four company values before and after the change; NULL before the first save and after a reset.
    before JSONB NULL,
    after JSONB NULL,
    -- True when a rate was below the suggestion or a threshold above it; then a reason is required.
    below_suggestion BOOLEAN NOT NULL DEFAULT false,
    reason VARCHAR(500) NULL,
    changed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    changed_by UUID NOT NULL,
    CONSTRAINT ck_tds_payee_rate_history_reason CHECK (NOT below_suggestion OR reason IS NOT NULL)
);

CREATE INDEX idx_tds_payee_rate_history_tenant_kind_changed
    ON payroll.tds_payee_rate_history (tenant_id, kind_code, changed_at DESC);

ALTER TABLE payroll.tds_payee_rate_history ENABLE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation ON payroll.tds_payee_rate_history
    USING (
      tenant_id = CASE
        WHEN current_setting('app.current_tenant_id', true) IS NULL THEN NULL
        WHEN current_setting('app.current_tenant_id', true) = '' THEN NULL
        ELSE current_setting('app.current_tenant_id', true)::uuid
      END
    );

-- A history row is never changed. A REVOKE and not only a narrower GRANT: ALTER DEFAULT PRIVILEGES
-- (infra/postgres/03-grants.sql:29) already gave app_user every DML right on new payroll tables
-- (core/V008__audit_log.sql:38-44).
GRANT SELECT, INSERT ON payroll.tds_payee_rate_history TO app_user;
REVOKE UPDATE, DELETE, TRUNCATE ON payroll.tds_payee_rate_history FROM app_user;

-- ─────────────────────────────────────────────────────────────────────────────
-- 3. Action and grants (core/V302__letter_templates.sql:121-181)
-- ─────────────────────────────────────────────────────────────────────────────
INSERT INTO reference.action (code, name, module, description) VALUES
    ('payroll.tds_rate.manage', 'Manage TDS rates for payees', 'payroll', 'Set and reset the company''s TDS rates and thresholds for consultant, contractor and director payments')
ON CONFLICT (code) DO NOTHING;

CREATE OR REPLACE FUNCTION core.grant_tds_rate_actions(p_tenant_id UUID)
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
        ('platform-admin', 'payroll.tds_rate.manage'),
        ('tenant-admin', 'payroll.tds_rate.manage'),
        ('payroll-officer', 'payroll.tds_rate.manage'),
        ('hr', 'payroll.tds_rate.manage')
    ) AS grants (role_code, action_code)
    JOIN core.role r
        ON r.tenant_id = p_tenant_id
       AND r.code = grants.role_code
       AND r.is_system
    ON CONFLICT (tenant_id, role_id, action_code) DO NOTHING;
END;
$$;

REVOKE EXECUTE ON FUNCTION core.grant_tds_rate_actions(UUID) FROM PUBLIC;

CREATE OR REPLACE FUNCTION core.tenant_grant_tds_rate_actions()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    PERFORM core.grant_tds_rate_actions(NEW.tenant_id);
    RETURN NEW;
END;
$$;

REVOKE EXECUTE ON FUNCTION core.tenant_grant_tds_rate_actions() FROM PUBLIC;

-- Its name sorts after tenant_seed_system_roles, so it fires once the roles exist.
DROP TRIGGER IF EXISTS tenant_seed_system_roles_tds_rates ON core.tenant;
CREATE TRIGGER tenant_seed_system_roles_tds_rates
    AFTER INSERT ON core.tenant
    FOR EACH ROW
    EXECUTE FUNCTION core.tenant_grant_tds_rate_actions();

SELECT core.grant_tds_rate_actions(t.tenant_id) FROM core.tenant t;
