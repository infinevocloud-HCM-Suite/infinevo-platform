-- Migration: V292__performance_review_cycles.sql
-- Description: W-106.1 performance review cycles, self-review and manager rating on a fixed 1-5 scale.
--   hrms.performance_cycle  - HR creates a cycle (DRAFT), activates it (ACTIVE) and closes it (CLOSED, final).
--   hrms.performance_review - one per active employee of a cycle, made at activation. The employee self-reviews,
--                             then the assigned manager (or HR) rates. manager_id is null when the employee has no
--                             primary reporting line; it is never the employee.
--   Four hrms.performance.* actions, granted per tenant, with the new-tenant trigger and the backfill (as V289):
--     hrms.performance.manage      -> platform-admin, tenant-admin, hr
--     hrms.performance.review_team -> manager, hr (HR rates reviews with no manager), and the two admin roles
--     hrms.performance.read_own    -> employee, and the two admin roles
--     hrms.performance.update_own  -> employee, and the two admin roles
--   Built from krushna's V202 and V204 on feature/krushna-specs, merged into one script: the rating scale is fixed at
--   5, so there is no scale column, and manager_id is nullable from the start. No money columns.

CREATE TABLE hrms.performance_cycle (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES core.tenant(tenant_id),
    name VARCHAR(150) NOT NULL,
    period_start DATE NOT NULL,
    period_end DATE NOT NULL,
    self_review_deadline DATE NOT NULL,
    manager_review_deadline DATE NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT', 'ACTIVE', 'CLOSED')),
    activated_at TIMESTAMPTZ,
    closed_at TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT 'system',
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by VARCHAR(100) NOT NULL DEFAULT 'system',
    CONSTRAINT ck_performance_cycle_period CHECK (period_end >= period_start),
    CONSTRAINT ck_performance_cycle_deadlines CHECK (self_review_deadline <= manager_review_deadline),
    CONSTRAINT uk_performance_cycle_tenant_id UNIQUE (tenant_id, id)
);

CREATE INDEX idx_performance_cycle_tenant_period
    ON hrms.performance_cycle (tenant_id, period_start DESC, period_end DESC);

ALTER TABLE hrms.performance_cycle ENABLE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation ON hrms.performance_cycle
    USING (
      tenant_id = CASE
        WHEN current_setting('app.current_tenant_id', true) IS NULL THEN NULL
        WHEN current_setting('app.current_tenant_id', true) = '' THEN NULL
        ELSE current_setting('app.current_tenant_id', true)::uuid
      END
    );

CREATE TABLE hrms.performance_review (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES core.tenant(tenant_id),
    cycle_id UUID NOT NULL,
    employee_id UUID NOT NULL REFERENCES core.employee(id),
    -- The rater: the primary reporting manager on the day the cycle was activated, or whom HR assigned. Null when
    -- there is none; HR rates such a review.
    manager_id UUID REFERENCES core.employee(id),
    self_rating INTEGER CHECK (self_rating IS NULL OR self_rating BETWEEN 1 AND 5),
    self_comments VARCHAR(4000),
    self_submitted_at TIMESTAMPTZ,
    manager_rating INTEGER CHECK (manager_rating IS NULL OR manager_rating BETWEEN 1 AND 5),
    manager_comments VARCHAR(4000),
    manager_submitted_at TIMESTAMPTZ,
    -- Who rated: the account subject, as every audit column; the response names the person.
    rated_by VARCHAR(100),
    status VARCHAR(30) NOT NULL DEFAULT 'PENDING_SELF_REVIEW'
        CHECK (status IN ('PENDING_SELF_REVIEW', 'PENDING_MANAGER_REVIEW', 'COMPLETED')),
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT 'system',
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by VARCHAR(100) NOT NULL DEFAULT 'system',
    CONSTRAINT fk_performance_review_cycle
        FOREIGN KEY (tenant_id, cycle_id) REFERENCES hrms.performance_cycle (tenant_id, id),
    CONSTRAINT ck_performance_review_not_own_manager CHECK (manager_id IS NULL OR manager_id <> employee_id),
    CONSTRAINT ck_performance_review_completed CHECK (status <> 'COMPLETED' OR manager_rating IS NOT NULL)
);

CREATE UNIQUE INDEX uk_performance_review_tenant_cycle_employee
    ON hrms.performance_review (tenant_id, cycle_id, employee_id);

CREATE INDEX idx_performance_review_tenant_manager
    ON hrms.performance_review (tenant_id, manager_id, status);

CREATE INDEX idx_performance_review_tenant_employee
    ON hrms.performance_review (tenant_id, employee_id);

ALTER TABLE hrms.performance_review ENABLE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation ON hrms.performance_review
    USING (
      tenant_id = CASE
        WHEN current_setting('app.current_tenant_id', true) IS NULL THEN NULL
        WHEN current_setting('app.current_tenant_id', true) = '' THEN NULL
        ELSE current_setting('app.current_tenant_id', true)::uuid
      END
    );

-- 1. Seed reference.action
INSERT INTO reference.action (code, name, module, description) VALUES
    ('hrms.performance.manage', 'Manage review cycles', 'hrms', 'Create, activate and close performance review cycles, change their deadlines, assign a review''s manager and rate any review but your own'),
    ('hrms.performance.review_team', 'Rate team reviews', 'hrms', 'See your direct reports'' performance reviews and rate them after their self-review'),
    ('hrms.performance.read_own', 'View own reviews', 'hrms', 'See your own performance reviews, and your manager''s rating once it is given'),
    ('hrms.performance.update_own', 'Write own self-review', 'hrms', 'Submit your self-review and self-rating')
ON CONFLICT (code) DO NOTHING;

-- 2. Grants for one tenant
CREATE OR REPLACE FUNCTION core.grant_performance_actions(p_tenant_id UUID)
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
        ('platform-admin', 'hrms.performance.manage'),
        ('tenant-admin', 'hrms.performance.manage'),
        ('hr', 'hrms.performance.manage'),
        ('manager', 'hrms.performance.review_team'),
        ('hr', 'hrms.performance.review_team'),
        ('employee', 'hrms.performance.read_own'),
        ('employee', 'hrms.performance.update_own'),
        -- The two admin roles hold every action of a tenant: a new tenant gets them from seed_system_roles,
        -- so an existing tenant must get them here (PreExistingTenantCatalogueIT).
        ('platform-admin', 'hrms.performance.review_team'),
        ('tenant-admin', 'hrms.performance.review_team'),
        ('platform-admin', 'hrms.performance.read_own'),
        ('tenant-admin', 'hrms.performance.read_own'),
        ('platform-admin', 'hrms.performance.update_own'),
        ('tenant-admin', 'hrms.performance.update_own')
    ) AS grants (role_code, action_code)
    JOIN core.role r
        ON r.tenant_id = p_tenant_id
       AND r.code = grants.role_code
       AND r.is_system
    ON CONFLICT (tenant_id, role_id, action_code) DO NOTHING;
END;
$$;

REVOKE EXECUTE ON FUNCTION core.grant_performance_actions(UUID) FROM PUBLIC;

-- 3. Trigger for new tenants. Its name sorts after tenant_seed_system_roles, so it fires once the roles exist.
CREATE OR REPLACE FUNCTION core.tenant_grant_performance_actions()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    PERFORM core.grant_performance_actions(NEW.tenant_id);
    RETURN NEW;
END;
$$;

REVOKE EXECUTE ON FUNCTION core.tenant_grant_performance_actions() FROM PUBLIC;

DROP TRIGGER IF EXISTS tenant_seed_system_roles_hrms_performance ON core.tenant;
CREATE TRIGGER tenant_seed_system_roles_hrms_performance
    AFTER INSERT ON core.tenant
    FOR EACH ROW
    EXECUTE FUNCTION core.tenant_grant_performance_actions();

-- 4. Backfill existing non-platform tenants
SELECT core.grant_performance_actions(t.tenant_id) FROM core.tenant t;
