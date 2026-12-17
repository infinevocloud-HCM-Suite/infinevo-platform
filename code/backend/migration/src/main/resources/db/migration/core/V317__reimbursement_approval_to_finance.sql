-- Migration: V317__reimbursement_approval_to_finance.sql
-- Description: W-129.2 a reimbursement claim goes to the finance role for approval, not to tenant-admin. The tenant
--              admin becomes an IT admin who holds no money permission (W-129.3), so he must not be the one who
--              approves a claim's amount. New tenants get it from the seed function below; an existing tenant gets it
--              only where its definition is still the untouched seed and it has an active finance user. No table.

-- Seed function for a tenant's default approval definitions (all seven flows). The one current copy: it replaces
-- V145's, and the only change is the REIMBURSEMENT assignee. A later ticket edits this list, not V145's.
CREATE OR REPLACE FUNCTION core.seed_approval_definitions(p_tenant_id UUID)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    -- 1. LEAVE: strict two-stage ladder (sequential, manager then HR)
    INSERT INTO core.approval_definition (
        tenant_id, flow_type, step_ordering, steps, comment_scope, is_active, effective_from, created_by, updated_by
    ) VALUES (
        p_tenant_id,
        'LEAVE',
        'SEQUENTIAL',
        '[
            {"kind": "REPORTING_MANAGER", "assignee": null, "escalate_after_days": 3, "per_item": false},
            {"kind": "ROLE", "assignee": "hr", "escalate_after_days": 3, "per_item": false}
        ]'::jsonb,
        'PER_STEP',
        true,
        '2024-01-01',
        'system',
        'system'
    ) ON CONFLICT (tenant_id, flow_type, effective_from) DO NOTHING;

    -- 2. OVERTIME: permissive two-stage set (any order)
    INSERT INTO core.approval_definition (
        tenant_id, flow_type, step_ordering, steps, comment_scope, is_active, effective_from, created_by, updated_by
    ) VALUES (
        p_tenant_id,
        'OVERTIME',
        'ANY_ORDER',
        '[
            {"kind": "REPORTING_MANAGER", "assignee": null, "escalate_after_days": 3, "per_item": false},
            {"kind": "ROLE", "assignee": "hr", "escalate_after_days": 3, "per_item": false}
        ]'::jsonb,
        'PER_STEP',
        true,
        '2024-01-01',
        'system',
        'system'
    ) ON CONFLICT (tenant_id, flow_type, effective_from) DO NOTHING;

    -- 3. REIMBURSEMENT: single finance step with approved amount (W-129.2)
    INSERT INTO core.approval_definition (
        tenant_id, flow_type, step_ordering, steps, comment_scope, is_active, effective_from, created_by, updated_by
    ) VALUES (
        p_tenant_id,
        'REIMBURSEMENT',
        'SEQUENTIAL',
        '[
            {"kind": "ROLE", "assignee": "finance", "escalate_after_days": 3, "per_item": false}
        ]'::jsonb,
        'SHARED',
        true,
        '2024-01-01',
        'system',
        'system'
    ) ON CONFLICT (tenant_id, flow_type, effective_from) DO NOTHING;

    -- 4. PROOF_OF_INVESTMENT: per-item stage then final decision
    INSERT INTO core.approval_definition (
        tenant_id, flow_type, step_ordering, steps, comment_scope, is_active, effective_from, created_by, updated_by
    ) VALUES (
        p_tenant_id,
        'PROOF_OF_INVESTMENT',
        'SEQUENTIAL',
        '[
            {"kind": "ROLE", "assignee": "hr", "escalate_after_days": 3, "per_item": true},
            {"kind": "ROLE", "assignee": "hr", "escalate_after_days": 3, "per_item": false}
        ]'::jsonb,
        'SHARED',
        true,
        '2024-01-01',
        'system',
        'system'
    ) ON CONFLICT (tenant_id, flow_type, effective_from) DO NOTHING;

    -- 5. REGULARIZATION: single step to reporting manager
    INSERT INTO core.approval_definition (
        tenant_id, flow_type, step_ordering, steps, comment_scope, is_active, effective_from, created_by, updated_by
    ) VALUES (
        p_tenant_id,
        'REGULARIZATION',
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

    -- 6. PAY_RUN: single payroll-officer step
    INSERT INTO core.approval_definition (
        tenant_id, flow_type, step_ordering, steps, comment_scope, is_active, effective_from, created_by, updated_by
    ) VALUES (
        p_tenant_id,
        'PAY_RUN',
        'SEQUENTIAL',
        '[
            {"kind": "ROLE", "assignee": "payroll-officer", "escalate_after_days": 3, "per_item": false}
        ]'::jsonb,
        'SHARED',
        true,
        '2024-01-01',
        'system',
        'system'
    ) ON CONFLICT (tenant_id, flow_type, effective_from) DO NOTHING;

    -- 7. TIMESHEET: single project-manager step
    INSERT INTO core.approval_definition (
        tenant_id, flow_type, step_ordering, steps, comment_scope, is_active, effective_from, created_by, updated_by
    ) VALUES (
        p_tenant_id,
        'TIMESHEET',
        'SEQUENTIAL',
        '[
            {"kind": "PROJECT_MANAGER", "assignee": null, "escalate_after_days": 3, "per_item": true}
        ]'::jsonb,
        'PER_STEP',
        true,
        '2024-01-01',
        'system',
        'system'
    ) ON CONFLICT (tenant_id, flow_type, effective_from) DO NOTHING;
END;
$$;

REVOKE EXECUTE ON FUNCTION core.seed_approval_definitions(UUID) FROM PUBLIC;

-- Existing tenants. A definition changes only where all of this holds:
--   * it is still the untouched seed (created by the seed, the exact seed steps);
--   * the tenant's finance role is not archived and at least one ACTIVE user holds it, so the step has somebody
--     to go to. finance already holds core.approval.decide (V174).
-- A tenant that edited its reimbursement approval keeps what it set. A tenant with no active finance user keeps
-- tenant-admin and is named in a NOTICE below.
--
-- In the same statement, the pending role steps of the instances started from those definitions move from the
-- tenant-admin queue to the finance queue (assignee_role_id, V315). A step that names a person
-- (assignee_employee_id, the pre-V315 shape) is left with that person.
WITH moved AS (
    UPDATE core.approval_definition d
       SET steps = jsonb_set(d.steps, '{0,assignee}', '"finance"'::jsonb),
           updated_at = CURRENT_TIMESTAMP,
           updated_by = 'V317'
     WHERE d.flow_type = 'REIMBURSEMENT'
       AND d.created_by = 'system'
       AND d.steps = '[{"kind": "ROLE", "assignee": "tenant-admin", "escalate_after_days": 3, "per_item": false}]'::jsonb
       AND EXISTS (
           SELECT 1
             FROM core.role f
             JOIN core.user_role ur
               ON ur.tenant_id = f.tenant_id
              AND ur.role_id = f.id
             JOIN core.user_account ua
               ON ua.tenant_id = ur.tenant_id
              AND ua.id = ur.user_account_id
              AND ua.status = 'ACTIVE'
            WHERE f.tenant_id = d.tenant_id
              AND f.code = 'finance'
              AND f.archived_at IS NULL
       )
    RETURNING d.id, d.tenant_id
)
UPDATE core.approval_step s
   SET assignee_role_id = f.id,
       updated_at = CURRENT_TIMESTAMP,
       updated_by = 'V317'
  FROM moved m
  JOIN core.approval_instance i
    ON i.tenant_id = m.tenant_id
   AND i.definition_id = m.id
   AND i.status = 'PENDING'
  JOIN core.role a
    ON a.tenant_id = m.tenant_id
   AND a.code = 'tenant-admin'
   AND a.is_system
  JOIN core.role f
    ON f.tenant_id = m.tenant_id
   AND f.code = 'finance'
 WHERE s.tenant_id = i.tenant_id
   AND s.instance_id = i.id
   AND s.decision IS NULL
   AND s.assignee_role_id = a.id;

-- Name the tenants left on tenant-admin, so whoever reads the migration log knows which companies still send claims
-- to the tenant admin. Nothing is changed here.
DO $$
DECLARE
    v_tenant uuid;
BEGIN
    FOR v_tenant IN
        SELECT DISTINCT d.tenant_id
          FROM core.approval_definition d
         WHERE d.flow_type = 'REIMBURSEMENT'
           AND d.created_by = 'system'
           AND d.steps = '[{"kind": "ROLE", "assignee": "tenant-admin", "escalate_after_days": 3, "per_item": false}]'::jsonb
    LOOP
        RAISE NOTICE 'V317: tenant % keeps tenant-admin as reimbursement approver (no active finance user)', v_tenant;
    END LOOP;
END;
$$;
