-- Migration: V304__employment_type_master.sql
-- Description: W-125.1 core.employment_type — the company's list of employment types, each with a
-- system nature and one default; eight seeded per company; core.employee_employment points at it by id

-- ─────────────────────────────────────────────────────────────────────────────
-- 1. The master table (columns, audit columns and RLS as V012__designation.sql)
-- ─────────────────────────────────────────────────────────────────────────────
CREATE TABLE core.employment_type (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES core.tenant(tenant_id),
    code VARCHAR(32) NOT NULL,
    name VARCHAR(128) NOT NULL,
    -- Fixed set, held in code as com.infinevo.core.org.EmploymentNature. HR picks one, never adds one.
    nature VARCHAR(24) NOT NULL DEFAULT 'EMPLOYEE',
    is_default BOOLEAN NOT NULL DEFAULT false,
    is_active BOOLEAN NOT NULL DEFAULT true,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT 'system',
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by VARCHAR(100) NOT NULL DEFAULT 'system',
    CONSTRAINT ck_employment_type_nature
        CHECK (nature IN ('EMPLOYEE', 'APPRENTICE', 'NON_EMPLOYEE', 'NON_EXEC_DIRECTOR'))
);

-- Composite indexes, tenant_id leading (DEBT-018, migration/README.md §index on tenant_id plus lookup columns).
-- code is unique WITHIN a tenant, never globally.
CREATE UNIQUE INDEX uk_employment_type_tenant_code ON core.employment_type (tenant_id, code);
CREATE INDEX idx_employment_type_tenant_is_active ON core.employment_type (tenant_id, is_active);
-- One default per company (spec §2 row 3). The service refuses a second first; this is the backstop.
CREATE UNIQUE INDEX uk_employment_type_tenant_default ON core.employment_type (tenant_id) WHERE is_default;

-- Row-level security — migration/README.md §row-level security.
ALTER TABLE core.employment_type ENABLE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation ON core.employment_type
    USING (
      tenant_id = CASE
        WHEN current_setting('app.current_tenant_id', true) IS NULL THEN NULL
        WHEN current_setting('app.current_tenant_id', true) = '' THEN NULL
        ELSE current_setting('app.current_tenant_id', true)::uuid
      END
    );

GRANT SELECT, INSERT, UPDATE, DELETE ON core.employment_type TO app_user;

-- ─────────────────────────────────────────────────────────────────────────────
-- 2. Seed: eight types per company (V089__approval_definition.sql pattern).
--    The platform tenant has no employees and gets none (V302__letter_templates.sql pattern).
-- ─────────────────────────────────────────────────────────────────────────────
CREATE OR REPLACE FUNCTION core.seed_employment_types(p_tenant_id UUID)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    IF p_tenant_id = '00000000-0000-0000-0000-000000000001'::uuid THEN
        RETURN;
    END IF;

    INSERT INTO core.employment_type (tenant_id, code, name, nature, is_default, created_by, updated_by)
    SELECT p_tenant_id, seed.code, seed.name, seed.nature, seed.is_default, 'system', 'system'
    FROM (VALUES
        ('PERMANENT', 'Permanent', 'EMPLOYEE', true),
        ('CONTRACT', 'Contract', 'EMPLOYEE', false),
        ('PART_TIME', 'Part-time', 'EMPLOYEE', false),
        ('INTERN', 'Intern', 'EMPLOYEE', false),
        ('PROBATION', 'Probation', 'EMPLOYEE', false),
        ('CONSULTANT', 'Consultant', 'NON_EMPLOYEE', false),
        ('FIXED_TERM', 'Fixed-term', 'EMPLOYEE', false),
        ('APPRENTICE', 'Apprentice', 'APPRENTICE', false)
    ) AS seed (code, name, nature, is_default)
    -- A company that already has a default (HR moved it, or this is a re-run) keeps it:
    -- PERMANENT is seeded as default only when the company has none.
    WHERE NOT (seed.is_default AND EXISTS (
        SELECT 1 FROM core.employment_type et
        WHERE et.tenant_id = p_tenant_id AND et.is_default))
    ON CONFLICT (tenant_id, code) DO NOTHING;

    -- PERMANENT skipped above because another default exists still has to be there, as non-default.
    INSERT INTO core.employment_type (tenant_id, code, name, nature, is_default, created_by, updated_by)
    VALUES (p_tenant_id, 'PERMANENT', 'Permanent', 'EMPLOYEE', false, 'system', 'system')
    ON CONFLICT (tenant_id, code) DO NOTHING;
END;
$$;

REVOKE EXECUTE ON FUNCTION core.seed_employment_types(UUID) FROM PUBLIC;

CREATE OR REPLACE FUNCTION core.tenant_seed_employment_types()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    PERFORM core.seed_employment_types(NEW.tenant_id);
    RETURN NEW;
END;
$$;

REVOKE EXECUTE ON FUNCTION core.tenant_seed_employment_types() FROM PUBLIC;

DROP TRIGGER IF EXISTS tenant_seed_employment_types ON core.tenant;
CREATE TRIGGER tenant_seed_employment_types
    AFTER INSERT ON core.tenant
    FOR EACH ROW
    EXECUTE FUNCTION core.tenant_seed_employment_types();

-- Backfill: every existing company gets the eight.
SELECT core.seed_employment_types(t.tenant_id) FROM core.tenant t;

-- ─────────────────────────────────────────────────────────────────────────────
-- 3. The employment record points at the type by id (expand step: the text column stays and is
--    still written; dropping it is a later contract ticket). Covered by V018's RLS on the table.
-- ─────────────────────────────────────────────────────────────────────────────
ALTER TABLE core.employee_employment
    ADD COLUMN employment_type_id UUID NULL REFERENCES core.employment_type(id);

CREATE INDEX idx_employee_employment_tenant_employment_type
    ON core.employee_employment (tenant_id, employment_type_id);

-- Existing rows keep their type: match the text code to the company's seeded type.
UPDATE core.employee_employment ee
SET employment_type_id = et.id
FROM core.employment_type et
WHERE et.tenant_id = ee.tenant_id
  AND et.code = ee.employment_type
  AND ee.employment_type_id IS NULL;

-- The six-value CHECK (V154__employee_profile_columns.sql:32-34) would refuse a type HR adds.
-- Widening only: every value it allowed is still allowed.
ALTER TABLE core.employee_employment DROP CONSTRAINT ck_employee_employment_type;
