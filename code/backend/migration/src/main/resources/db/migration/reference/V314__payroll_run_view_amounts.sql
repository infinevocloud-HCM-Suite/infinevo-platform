-- Migration: V314__payroll_run_view_amounts.sql
-- Description: W-126.3 separate payroll.run.view_amounts permission from payroll.run.read (blind pay run)

-- ─────────────────────────────────────────────────────────────────────────────
-- 1. Action in reference.action
-- ─────────────────────────────────────────────────────────────────────────────
INSERT INTO reference.action (code, name, module, description) VALUES
    ('payroll.run.view_amounts', 'View pay run amounts', 'payroll',
        'See gross, deductions, tax, net pay, line items, and Excel exports on pay runs and the payroll dashboard')
ON CONFLICT (code) DO UPDATE SET
    name = EXCLUDED.name,
    description = EXCLUDED.description;

-- ─────────────────────────────────────────────────────────────────────────────
-- 2. Trigger helper for newly created tenants
--    Grants payroll.run.view_amounts to every role in the tenant that receives
--    payroll.run.read (payroll-officer, finance, tenant-admin).
-- ─────────────────────────────────────────────────────────────────────────────
CREATE OR REPLACE FUNCTION core.grant_payrun_view_amounts(p_tenant_id UUID)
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
    SELECT ra.tenant_id, ra.role_id, 'payroll.run.view_amounts'
    FROM core.role_action ra
    WHERE ra.tenant_id = p_tenant_id
      AND ra.action_code = 'payroll.run.read'
    ON CONFLICT (tenant_id, role_id, action_code) DO NOTHING;
END;
$$;

REVOKE EXECUTE ON FUNCTION core.grant_payrun_view_amounts(UUID) FROM PUBLIC;

CREATE OR REPLACE FUNCTION core.tenant_grant_payrun_view_amounts()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    PERFORM core.grant_payrun_view_amounts(NEW.tenant_id);
    RETURN NEW;
END;
$$;

REVOKE EXECUTE ON FUNCTION core.tenant_grant_payrun_view_amounts() FROM PUBLIC;

DROP TRIGGER IF EXISTS tenant_seed_system_roles_payrun_view_amounts ON core.tenant;
-- Sorts alphabetically after tenant_seed_system_roles (V022) and before zz_tenant_unlock_operational_roles (V313).
CREATE TRIGGER tenant_seed_system_roles_payrun_view_amounts
    AFTER INSERT ON core.tenant
    FOR EACH ROW
    EXECUTE FUNCTION core.tenant_grant_payrun_view_amounts();

-- ─────────────────────────────────────────────────────────────────────────────
-- 3. Backfill existing tenants: grant payroll.run.view_amounts to every role
--    that already holds payroll.run.read so current users see no behavior change.
-- ─────────────────────────────────────────────────────────────────────────────
INSERT INTO core.role_action (tenant_id, role_id, action_code)
SELECT ra.tenant_id, ra.role_id, 'payroll.run.view_amounts'
FROM core.role_action ra
WHERE ra.tenant_id <> '00000000-0000-0000-0000-000000000001'::uuid
  AND ra.action_code = 'payroll.run.read'
ON CONFLICT (tenant_id, role_id, action_code) DO NOTHING;
