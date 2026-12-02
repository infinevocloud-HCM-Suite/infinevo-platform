-- Migration: V284__fnf_permissions.sql
-- Description: W-90 seed the four full and final settlement actions and grant them:
--   payroll.settlement.read     -> platform-admin, tenant-admin, payroll-officer, finance, hr
--   payroll.settlement.manage   -> platform-admin, tenant-admin, payroll-officer
--   payroll.settlement.approve  -> platform-admin, tenant-admin, finance
--   payroll.settlement.read_own -> employee (and the two admin roles, which hold every tenant action)

-- 1. Seed reference.action
INSERT INTO reference.action (code, name, module, description) VALUES
    ('payroll.settlement.read', 'View full and final settlements', 'payroll', 'List and open full and final settlements'),
    ('payroll.settlement.manage', 'Prepare full and final settlements', 'payroll', 'Start a settlement, change its lines, recalculate and cancel it'),
    ('payroll.settlement.approve', 'Approve full and final settlements', 'payroll', 'Approve a settlement, which creates its pay run'),
    ('payroll.settlement.read_own', 'View own full and final settlement', 'payroll', 'Read the statement of your own approved or paid settlement')
ON CONFLICT (code) DO NOTHING;

-- 2. Grant function for tenant roles
CREATE OR REPLACE FUNCTION core.grant_fnf_settlement_actions(p_tenant_id UUID)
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
        ('platform-admin', 'payroll.settlement.read'),
        ('tenant-admin', 'payroll.settlement.read'),
        ('payroll-officer', 'payroll.settlement.read'),
        ('finance', 'payroll.settlement.read'),
        ('hr', 'payroll.settlement.read'),
        ('platform-admin', 'payroll.settlement.manage'),
        ('tenant-admin', 'payroll.settlement.manage'),
        ('payroll-officer', 'payroll.settlement.manage'),
        ('platform-admin', 'payroll.settlement.approve'),
        ('tenant-admin', 'payroll.settlement.approve'),
        ('finance', 'payroll.settlement.approve'),
        ('employee', 'payroll.settlement.read_own'),
        -- The two admin roles hold every action of a tenant: a new tenant gets them from seed_system_roles,
        -- so an existing tenant must get them here (PreExistingTenantCatalogueIT).
        ('platform-admin', 'payroll.settlement.read_own'),
        ('tenant-admin', 'payroll.settlement.read_own')
    ) AS grants (role_code, action_code)
    JOIN core.role r
        ON r.tenant_id = p_tenant_id
       AND r.code = grants.role_code
       AND r.is_system
    ON CONFLICT (tenant_id, role_id, action_code) DO NOTHING;
END;
$$;

REVOKE EXECUTE ON FUNCTION core.grant_fnf_settlement_actions(UUID) FROM PUBLIC;

-- 3. Trigger for new tenants
CREATE OR REPLACE FUNCTION core.tenant_grant_fnf_settlement_actions()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    PERFORM core.grant_fnf_settlement_actions(NEW.tenant_id);
    RETURN NEW;
END;
$$;

REVOKE EXECUTE ON FUNCTION core.tenant_grant_fnf_settlement_actions() FROM PUBLIC;

DROP TRIGGER IF EXISTS tenant_seed_system_roles_fnf_settlement ON core.tenant;
CREATE TRIGGER tenant_seed_system_roles_fnf_settlement
    AFTER INSERT ON core.tenant
    FOR EACH ROW
    EXECUTE FUNCTION core.tenant_grant_fnf_settlement_actions();

-- 4. Backfill existing non-platform tenants
SELECT core.grant_fnf_settlement_actions(t.tenant_id) FROM core.tenant t;
