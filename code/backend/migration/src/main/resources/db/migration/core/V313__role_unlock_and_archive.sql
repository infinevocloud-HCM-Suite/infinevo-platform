-- Migration: V313__role_unlock_and_archive.sql
-- Description: W-126.1 unlock operational roles (hr, manager, payroll-officer, finance) and add archived_at

-- 1. Soft-archive support on core.role.
ALTER TABLE core.role
    ADD COLUMN archived_at TIMESTAMPTZ NULL;

-- 2. Flip operational roles to configurable across all existing tenants.
--    Only platform-admin, tenant-admin, and employee remain protected (is_system = true).
UPDATE core.role
SET is_system = false
WHERE code IN ('hr', 'manager', 'payroll-officer', 'finance')
  AND is_system = true;

-- 3. Replace core.seed_system_roles (preserving V158 action grants and platform-tenant scope)
--    so new tenants seed the four operational roles with is_system = false.
CREATE OR REPLACE FUNCTION core.seed_system_roles(p_tenant_id UUID)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    INSERT INTO core.role (tenant_id, code, name, is_system)
    VALUES
        (p_tenant_id, 'platform-admin', 'Platform administrator', true),
        (p_tenant_id, 'tenant-admin', 'Tenant administrator', true),
        (p_tenant_id, 'hr', 'HR', false),
        (p_tenant_id, 'manager', 'Manager', false),
        (p_tenant_id, 'payroll-officer', 'Payroll officer', false),
        (p_tenant_id, 'finance', 'Finance', false),
        (p_tenant_id, 'employee', 'Employee', true)
    ON CONFLICT (tenant_id, code) DO NOTHING;

    INSERT INTO core.role_action (tenant_id, role_id, action_code)
    SELECT p_tenant_id, r.id, grants.action_code
    FROM (
        SELECT 'platform-admin'::VARCHAR AS role_code, a.code AS action_code
        FROM reference.action a
        WHERE a.code <> 'core.tenant.provision'
        UNION ALL
        SELECT 'tenant-admin', a.code
        FROM reference.action a
        WHERE a.code <> 'core.tenant.provision'
        UNION ALL
        SELECT v.role_code, v.action_code
        FROM (VALUES
            ('hr', 'core.tenant.read'),
            ('hr', 'core.user.read'),
            ('hr', 'core.role.read'),
            ('hr', 'core.employee.read'),
            ('hr', 'core.employee.create'),
            ('hr', 'core.employee.update'),
            ('hr', 'core.employee.delete'),
            ('hr', 'core.employee.export'),
            ('hr', 'core.employee_identification.read'),
            ('hr', 'core.employee_identification.update'),
            ('hr', 'core.employee_bank.read'),
            ('hr', 'core.employee_bank.update'),
            ('hr', 'core.org.read'),
            ('hr', 'core.org.manage'),
            ('hr', 'core.audit.read'),
            ('hr', 'core.leave.read'),
            ('hr', 'core.leave.approve'),
            ('hr', 'core.leave_type.manage'),
            ('hr', 'core.leave_balance.manage'),
            ('hr', 'core.attendance.read'),
            ('hr', 'core.attendance.manage'),
            ('hr', 'core.attendance.export'),
            ('hr', 'core.overtime.read'),
            ('hr', 'hrms.timesheet.read'),
            ('hr', 'hrms.timesheet.approve'),
            ('hr', 'hrms.timesheet.export'),
            ('hr', 'core.holiday.read'),
            ('hr', 'core.holiday.manage'),

            ('hr', 'hrms.project.read'),
            ('hr', 'hrms.project.manage'),
            ('hr', 'core.approval.decide'),

            ('manager', 'core.employee.read_team'),
            ('manager', 'core.org.read'),
            ('manager', 'core.leave.read_team'),
            ('manager', 'core.leave.approve'),
            ('manager', 'core.attendance.read_team'),
            ('manager', 'hrms.timesheet.read_team'),
            ('manager', 'hrms.timesheet.approve'),
            ('manager', 'core.holiday.read'),

            ('manager', 'hrms.project.read_team'),
            ('manager', 'hrms.project.manage'),
            ('manager', 'core.approval.decide'),

            ('payroll-officer', 'core.employee.read'),
            ('payroll-officer', 'core.employee_identification.read'),
            ('payroll-officer', 'core.employee_bank.read'),
            ('payroll-officer', 'core.org.read'),
            ('payroll-officer', 'core.attendance.read'),
            ('payroll-officer', 'core.overtime.read'),
            ('payroll-officer', 'core.leave.read'),
            ('payroll-officer', 'payroll.settings.manage'),
            ('payroll-officer', 'payroll.structure.read'),
            ('payroll-officer', 'payroll.structure.manage'),
            ('payroll-officer', 'payroll.salary.read'),
            ('payroll-officer', 'payroll.salary.manage'),
            ('payroll-officer', 'payroll.run.read'),
            ('payroll-officer', 'payroll.run.execute'),
            ('payroll-officer', 'payroll.payslip.read'),
            ('payroll-officer', 'payroll.payslip.publish'),
            ('payroll-officer', 'payroll.tax_declaration.read'),
            ('payroll-officer', 'payroll.tax_declaration.verify'),
            ('payroll-officer', 'payroll.statutory_report.read'),
            ('payroll-officer', 'payroll.statutory_report.generate'),
            ('payroll-officer', 'payroll.bank_file.export'),
            ('payroll-officer', 'payroll.report.export'),
            ('payroll-officer', 'payroll.fbp.read'),
            ('payroll-officer', 'payroll.reimbursement_claim.read'),
            ('payroll-officer', 'payroll.employee_deduction.read'),
            ('payroll-officer', 'payroll.employee_deduction.manage'),

            ('finance', 'core.org.read'),
            ('finance', 'payroll.structure.read'),
            ('finance', 'payroll.salary.read'),
            ('finance', 'payroll.run.read'),
            ('finance', 'payroll.run.approve'),
            ('finance', 'payroll.payslip.read'),
            ('finance', 'payroll.statutory_report.read'),
            ('finance', 'payroll.bank_file.export'),
            ('finance', 'payroll.report.export'),
            ('finance', 'payroll.reimbursement_claim.read'),
            ('finance', 'payroll.employee_deduction.read'),

            ('employee', 'core.employee.read_own'),
            ('employee', 'core.employee.update_own'),
            ('employee', 'core.org.read'),
            ('employee', 'core.leave.apply'),
            ('employee', 'core.leave.read_own'),
            ('employee', 'hrms.attendance.mark'),
            ('employee', 'core.attendance.read_own'),
            ('employee', 'hrms.timesheet.submit'),
            ('employee', 'hrms.timesheet.read_own'),
            ('employee', 'core.holiday.read'),
            ('employee', 'payroll.payslip.read_own'),
            ('employee', 'payroll.tax_declaration.submit'),
            ('employee', 'payroll.tax_declaration.read_own'),
            ('employee', 'payroll.fbp.read_own'),
            ('employee', 'payroll.fbp.declare_own'),
            ('employee', 'payroll.reimbursement_claim.read_own'),
            ('employee', 'payroll.reimbursement_claim.submit_own'),
            ('employee', 'payroll.employee_deduction.read_own'),
            ('employee', 'hrms.project.read_own'),
            ('employee', 'hrms.overtime.request')
        ) AS v (role_code, action_code)
    ) AS grants
    JOIN core.role r
        ON r.tenant_id = p_tenant_id
       AND r.code = grants.role_code
       AND (r.is_system OR r.code IN ('hr', 'manager', 'payroll-officer', 'finance'))
    -- D-33: the platform tenant keeps platform actions only.
    WHERE p_tenant_id <> '00000000-0000-0000-0000-000000000001'::uuid
       OR grants.action_code LIKE 'core.tenant.%'
       OR grants.action_code IN ('core.audit.read', 'core.user.manage')
    ON CONFLICT (tenant_id, role_id, action_code) DO NOTHING;
END;
$$;

REVOKE EXECUTE ON FUNCTION core.seed_system_roles(UUID) FROM PUBLIC;

-- 4. Keep downstream tenant_seed_* triggers (which join on r.is_system) working when a new tenant
--    is inserted: mark the four operational roles is_system = true during tenant_seed_system_roles,
--    then flip them back to is_system = false in zz_tenant_unlock_operational_roles at the end.
CREATE OR REPLACE FUNCTION core.tenant_seed_system_roles()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    PERFORM core.seed_system_roles(NEW.tenant_id);
    UPDATE core.role
    SET is_system = true
    WHERE tenant_id = NEW.tenant_id
      AND code IN ('hr', 'manager', 'payroll-officer', 'finance');
    RETURN NEW;
END;
$$;

REVOKE EXECUTE ON FUNCTION core.tenant_seed_system_roles() FROM PUBLIC;

CREATE OR REPLACE FUNCTION core.tenant_unlock_operational_roles()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    UPDATE core.role
    SET is_system = false
    WHERE tenant_id = NEW.tenant_id
      AND code IN ('hr', 'manager', 'payroll-officer', 'finance');
    RETURN NEW;
END;
$$;

REVOKE EXECUTE ON FUNCTION core.tenant_unlock_operational_roles() FROM PUBLIC;

DROP TRIGGER IF EXISTS zz_tenant_unlock_operational_roles ON core.tenant;
CREATE TRIGGER zz_tenant_unlock_operational_roles
    AFTER INSERT ON core.tenant
    FOR EACH ROW
    EXECUTE FUNCTION core.tenant_unlock_operational_roles();

-- 5. Keep standalone backfill helpers (V170, V171) working when invoked after the four operational
--    roles have been unlocked (is_system = false).
CREATE OR REPLACE FUNCTION core.grant_lop_policy_actions(p_tenant_id UUID)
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
        ('payroll-officer', 'core.lop_policy.read'),
        ('payroll-officer', 'core.lop_policy.manage')
    ) AS grants (role_code, action_code)
    JOIN core.role r
        ON r.tenant_id = p_tenant_id
       AND r.code = grants.role_code
       AND (r.is_system OR r.code = 'payroll-officer')
       AND r.archived_at IS NULL
    ON CONFLICT (tenant_id, role_id, action_code) DO NOTHING;
END;
$$;

REVOKE EXECUTE ON FUNCTION core.grant_lop_policy_actions(UUID) FROM PUBLIC;

CREATE OR REPLACE FUNCTION core.grant_employee_read_own_actions(p_tenant_id UUID)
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
        ('hr', 'core.employee.read_own'),
        ('manager', 'core.employee.read_own'),
        ('payroll-officer', 'core.employee.read_own'),
        ('finance', 'core.employee.read_own')
    ) AS grants (role_code, action_code)
    JOIN core.role r
        ON r.tenant_id = p_tenant_id
       AND r.code = grants.role_code
       AND (r.is_system OR r.code IN ('hr', 'manager', 'payroll-officer', 'finance'))
       AND r.archived_at IS NULL
    ON CONFLICT (tenant_id, role_id, action_code) DO NOTHING;
END;
$$;

REVOKE EXECUTE ON FUNCTION core.grant_employee_read_own_actions(UUID) FROM PUBLIC;
