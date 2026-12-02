-- Migration: V289__exit_permissions.sql
-- Description: W-103.1 seed the five exit actions, grant them, and seed the EXIT approval definition:
--   hrms.exit.read       -> platform-admin, tenant-admin, hr
--   hrms.exit.manage     -> platform-admin, tenant-admin, hr
--   hrms.exit.approve    -> manager (and the two admin roles, which hold every tenant action)
--   hrms.exit.read_own   -> employee (and the two admin roles)
--   hrms.exit.submit_own -> employee (and the two admin roles)
--   EXIT approval: one REPORTING_MANAGER step, as WORK_FROM_HOME's first step (V186). HR confirms on the exit page,
--   not through the engine.

-- 1. Seed reference.action
INSERT INTO reference.action (code, name, module, description) VALUES
    ('hrms.exit.read', 'View exits', 'hrms', 'List and open every employee exit'),
    ('hrms.exit.manage', 'Manage exits', 'hrms', 'Record and confirm exits, change the last working day, cancel, mark as left, tick the clearance, open the letters and edit the exit settings'),
    ('hrms.exit.approve', 'Agree team exits', 'hrms', 'Agree the last working day of a direct report who resigns, and tick the clearance items a manager may tick'),
    ('hrms.exit.read_own', 'View own exit', 'hrms', 'See your own resignation or exit and your letters'),
    ('hrms.exit.submit_own', 'Resign', 'hrms', 'Submit and withdraw your own resignation')
ON CONFLICT (code) DO NOTHING;

-- 2. Grants and the approval definition for one tenant
CREATE OR REPLACE FUNCTION core.grant_exit_actions(p_tenant_id UUID)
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
        ('platform-admin', 'hrms.exit.read'),
        ('tenant-admin', 'hrms.exit.read'),
        ('hr', 'hrms.exit.read'),
        ('platform-admin', 'hrms.exit.manage'),
        ('tenant-admin', 'hrms.exit.manage'),
        ('hr', 'hrms.exit.manage'),
        ('manager', 'hrms.exit.approve'),
        ('employee', 'hrms.exit.read_own'),
        ('employee', 'hrms.exit.submit_own'),
        -- The two admin roles hold every action of a tenant: a new tenant gets them from seed_system_roles,
        -- so an existing tenant must get them here (PreExistingTenantCatalogueIT).
        ('platform-admin', 'hrms.exit.approve'),
        ('tenant-admin', 'hrms.exit.approve'),
        ('platform-admin', 'hrms.exit.read_own'),
        ('tenant-admin', 'hrms.exit.read_own'),
        ('platform-admin', 'hrms.exit.submit_own'),
        ('tenant-admin', 'hrms.exit.submit_own')
    ) AS grants (role_code, action_code)
    JOIN core.role r
        ON r.tenant_id = p_tenant_id
       AND r.code = grants.role_code
       AND r.is_system
    ON CONFLICT (tenant_id, role_id, action_code) DO NOTHING;

    INSERT INTO core.approval_definition (
        tenant_id, flow_type, step_ordering, steps, comment_scope, is_active, effective_from, created_by, updated_by
    ) VALUES (
        p_tenant_id,
        'EXIT',
        'SEQUENTIAL',
        '[
            {"kind": "REPORTING_MANAGER", "assignee": null, "escalate_after_days": 3, "per_item": false}
        ]'::jsonb,
        'PER_STEP',
        true,
        '2024-01-01',
        'system',
        'system'
    ) ON CONFLICT (tenant_id, flow_type, effective_from) DO NOTHING;
END;
$$;

REVOKE EXECUTE ON FUNCTION core.grant_exit_actions(UUID) FROM PUBLIC;

-- 3. Trigger for new tenants. Its name sorts after tenant_seed_system_roles, so it fires once the roles exist.
CREATE OR REPLACE FUNCTION core.tenant_grant_exit_actions()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    PERFORM core.grant_exit_actions(NEW.tenant_id);
    RETURN NEW;
END;
$$;

REVOKE EXECUTE ON FUNCTION core.tenant_grant_exit_actions() FROM PUBLIC;

DROP TRIGGER IF EXISTS tenant_seed_system_roles_hrms_exit ON core.tenant;
CREATE TRIGGER tenant_seed_system_roles_hrms_exit
    AFTER INSERT ON core.tenant
    FOR EACH ROW
    EXECUTE FUNCTION core.tenant_grant_exit_actions();

-- 4. Backfill existing non-platform tenants
SELECT core.grant_exit_actions(t.tenant_id) FROM core.tenant t;
