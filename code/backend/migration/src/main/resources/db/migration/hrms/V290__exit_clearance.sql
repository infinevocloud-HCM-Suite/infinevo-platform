-- Migration: V290__exit_clearance.sql
-- Description: W-103.2 the clearance checklist and the exit settings.
--   hrms.exit_setting        one row per tenant: who signs the letters (name blank prints no name line; title HR).
--   hrms.exit_checklist_item the company's own list of clearance items, edited on the Exit settings screen. An item in
--                            use is switched off, never deleted. The six defaults carry a fixed code (W-111 reads
--                            ASSETS_RETURNED).
--   hrms.exit_clearance      the items copied onto one exit when HR confirms it: a snapshot, so a later change to the
--                            list does not touch an exit already confirmed.
--   The defaults are seeded by a function, a trigger for new tenants and a backfill, as V175 and V284 do.

CREATE TABLE hrms.exit_setting (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES core.tenant(tenant_id),
    signatory_name VARCHAR(100),
    signatory_title VARCHAR(100) NOT NULL DEFAULT 'HR',
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT 'system',
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by VARCHAR(100) NOT NULL DEFAULT 'system',
    CONSTRAINT uk_exit_setting_tenant UNIQUE (tenant_id)
);

ALTER TABLE hrms.exit_setting ENABLE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation ON hrms.exit_setting
    USING (
      tenant_id = CASE
        WHEN current_setting('app.current_tenant_id', true) IS NULL THEN NULL
        WHEN current_setting('app.current_tenant_id', true) = '' THEN NULL
        ELSE current_setting('app.current_tenant_id', true)::uuid
      END
    );

CREATE TABLE hrms.exit_checklist_item (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES core.tenant(tenant_id),
    -- Fixed for the six defaults; null for an item the company adds.
    code VARCHAR(40),
    title VARCHAR(120) NOT NULL,
    description VARCHAR(500),
    is_manager_tickable BOOLEAN NOT NULL DEFAULT false,
    is_active BOOLEAN NOT NULL DEFAULT true,
    sort_order INTEGER NOT NULL DEFAULT 0,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT 'system',
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by VARCHAR(100) NOT NULL DEFAULT 'system'
);

CREATE UNIQUE INDEX uk_exit_checklist_item_code
    ON hrms.exit_checklist_item (tenant_id, code)
    WHERE code IS NOT NULL;

CREATE INDEX idx_exit_checklist_item_tenant_order
    ON hrms.exit_checklist_item (tenant_id, sort_order);

ALTER TABLE hrms.exit_checklist_item ENABLE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation ON hrms.exit_checklist_item
    USING (
      tenant_id = CASE
        WHEN current_setting('app.current_tenant_id', true) IS NULL THEN NULL
        WHEN current_setting('app.current_tenant_id', true) = '' THEN NULL
        ELSE current_setting('app.current_tenant_id', true)::uuid
      END
    );

CREATE TABLE hrms.exit_clearance (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES core.tenant(tenant_id),
    exit_id UUID NOT NULL,
    checklist_item_id UUID REFERENCES hrms.exit_checklist_item(id) ON DELETE SET NULL,
    code VARCHAR(40),
    title VARCHAR(120) NOT NULL,
    is_manager_tickable BOOLEAN NOT NULL DEFAULT false,
    sort_order INTEGER NOT NULL DEFAULT 0,
    status VARCHAR(10) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'DONE', 'WAIVED')),
    -- A note when ticked; the reason when waived (required then).
    note VARCHAR(500),
    done_by VARCHAR(100),
    done_at TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT 'system',
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by VARCHAR(100) NOT NULL DEFAULT 'system',
    CONSTRAINT ck_exit_clearance_waiver_reason CHECK (status <> 'WAIVED' OR note IS NOT NULL),
    -- Same-tenant by construction: the exit must belong to the tenant this row is in.
    CONSTRAINT exit_clearance_exit_fkey
        FOREIGN KEY (tenant_id, exit_id) REFERENCES hrms.employee_exit (tenant_id, id) ON DELETE CASCADE
);

CREATE INDEX idx_exit_clearance_exit
    ON hrms.exit_clearance (tenant_id, exit_id, sort_order);

ALTER TABLE hrms.exit_clearance ENABLE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation ON hrms.exit_clearance
    USING (
      tenant_id = CASE
        WHEN current_setting('app.current_tenant_id', true) IS NULL THEN NULL
        WHEN current_setting('app.current_tenant_id', true) = '' THEN NULL
        ELSE current_setting('app.current_tenant_id', true)::uuid
      END
    );

-- The defaults for one tenant: the signatory row and the six items.
CREATE OR REPLACE FUNCTION hrms.seed_exit_defaults(p_tenant_id UUID)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    IF p_tenant_id = '00000000-0000-0000-0000-000000000001'::uuid THEN
        RETURN;
    END IF;

    INSERT INTO hrms.exit_setting (tenant_id) VALUES (p_tenant_id)
    ON CONFLICT (tenant_id) DO NOTHING;

    INSERT INTO hrms.exit_checklist_item (tenant_id, code, title, is_manager_tickable, sort_order)
    SELECT p_tenant_id, d.code, d.title, d.manager, d.sort_order
    FROM (VALUES
        ('ASSETS_RETURNED', 'Company assets returned', false, 10),
        ('ID_CARD_RETURNED', 'ID card returned', false, 20),
        ('ADVANCES_CLEARED', 'Advances and loans cleared', false, 30),
        ('ACCESS_REMOVED', 'System access removed', false, 40),
        ('HANDOVER_DONE', 'Work handed over', true, 50),
        ('EXIT_INTERVIEW', 'Exit interview held', false, 60)
    ) AS d (code, title, manager, sort_order)
    WHERE NOT EXISTS (
        SELECT 1 FROM hrms.exit_checklist_item i WHERE i.tenant_id = p_tenant_id AND i.code = d.code
    );
END;
$$;

REVOKE EXECUTE ON FUNCTION hrms.seed_exit_defaults(UUID) FROM PUBLIC;

CREATE OR REPLACE FUNCTION hrms.tenant_seed_exit_defaults()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    PERFORM hrms.seed_exit_defaults(NEW.tenant_id);
    RETURN NEW;
END;
$$;

REVOKE EXECUTE ON FUNCTION hrms.tenant_seed_exit_defaults() FROM PUBLIC;

DROP TRIGGER IF EXISTS tenant_seed_exit_defaults ON core.tenant;
CREATE TRIGGER tenant_seed_exit_defaults
    AFTER INSERT ON core.tenant
    FOR EACH ROW
    EXECUTE FUNCTION hrms.tenant_seed_exit_defaults();

-- Backfill every existing non-platform tenant.
SELECT hrms.seed_exit_defaults(t.tenant_id) FROM core.tenant t;
