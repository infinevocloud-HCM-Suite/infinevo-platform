-- Migration: V318__tenant_admin_without_money.sql
-- Schema: reference, core
-- Description: W-128.3 the tenant admin is an IT admin, not the owner. The seeded tenant-admin role holds no money
--              action. He can still give himself a payroll or finance role; that is the logged step (W-128.1), not
--              something this script blocks.
--
-- What this script does, in this order (the order matters, see step 2 and 3):
--   1. reference.action.is_money marks the money actions, now and for every action a later script adds.
--   2. Existing tenants: a carry-over role holds the money actions tenant-admin held, and every user who holds
--      tenant-admin is given it. Nobody loses access on the day. The company removes it from whoever is IT only.
--   3. The money actions are removed from the seeded tenant-admin role.
--   4. A guard drops any later grant of a money action to the seeded tenant-admin role.
--   5. A bootstrap session (platform staff, before the tenant has a user) keeps every money action.

-- ─────────────────────────────────────────────────────────────────────────────
-- 1. Which actions are money
--    Every payroll action except employee self-service (the *_own codes and payroll.tax_declaration.submit),
--    plus bank details and pay inputs in core. One function holds the rule so the column and the trigger agree.
-- ─────────────────────────────────────────────────────────────────────────────
ALTER TABLE reference.action
    ADD COLUMN is_money BOOLEAN NOT NULL DEFAULT false;

CREATE OR REPLACE FUNCTION core.is_money_action_code(p_code text)
RETURNS boolean
LANGUAGE sql
IMMUTABLE
SET search_path = pg_catalog, pg_temp
AS $$
    SELECT (
               p_code LIKE 'payroll.%'
               AND p_code NOT LIKE '%\_own' ESCAPE '\'
               AND p_code <> 'payroll.tax_declaration.submit'
           )
        OR p_code IN (
               'core.employee_bank.read',
               'core.employee_bank.update',
               'core.pay_input.read',
               'core.pay_input.write',
               'core.pay_input.lock'
           );
$$;

REVOKE EXECUTE ON FUNCTION core.is_money_action_code(text) FROM PUBLIC;

UPDATE reference.action
   SET is_money = true,
       updated_at = CURRENT_TIMESTAMP,
       updated_by = 'V318'
 WHERE core.is_money_action_code(code);

-- A later script that adds a payroll action does not have to remember the flag: the rule sets it. A script may
-- still set is_money = true itself for an action the rule does not name; the trigger never clears it.
CREATE OR REPLACE FUNCTION core.action_default_is_money()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    IF core.is_money_action_code(NEW.code::text) THEN
        NEW.is_money := true;
    END IF;
    RETURN NEW;
END;
$$;

REVOKE EXECUTE ON FUNCTION core.action_default_is_money() FROM PUBLIC;

CREATE TRIGGER action_default_is_money
    BEFORE INSERT ON reference.action
    FOR EACH ROW
    EXECUTE FUNCTION core.action_default_is_money();

-- ─────────────────────────────────────────────────────────────────────────────
-- 2. Existing tenants keep what they have, through a carry-over role
--    Only where somebody holds tenant-admin and tenant-admin holds a money action. The platform tenant's
--    tenant-admin holds none (V158), so it gets no such role. The role is an ordinary editable one (W-126.1).
--    This runs BEFORE step 3: after it the grants to copy are gone.
-- ─────────────────────────────────────────────────────────────────────────────
INSERT INTO core.role (tenant_id, code, name, is_system, created_by, updated_by)
SELECT DISTINCT r.tenant_id,
       'admin-money-access',
       'Payroll and finance access (from tenant admin)',
       false,
       'V318',
       'V318'
  FROM core.role r
 WHERE r.code = 'tenant-admin'
   AND r.is_system
   AND EXISTS (
       SELECT 1 FROM core.user_role ur
        WHERE ur.tenant_id = r.tenant_id AND ur.role_id = r.id
   )
   AND EXISTS (
       SELECT 1
         FROM core.role_action ra
         JOIN reference.action a ON a.code = ra.action_code AND a.is_money
        WHERE ra.tenant_id = r.tenant_id AND ra.role_id = r.id
   )
ON CONFLICT (tenant_id, code) DO NOTHING;

INSERT INTO core.role_action (tenant_id, role_id, action_code, created_by, updated_by)
SELECT c.tenant_id, c.id, ra.action_code, 'V318', 'V318'
  FROM core.role c
  JOIN core.role r
    ON r.tenant_id = c.tenant_id
   AND r.code = 'tenant-admin'
   AND r.is_system
  JOIN core.role_action ra
    ON ra.tenant_id = r.tenant_id
   AND ra.role_id = r.id
  JOIN reference.action a
    ON a.code = ra.action_code
   AND a.is_money
 WHERE c.code = 'admin-money-access'
   AND c.created_by = 'V318'
ON CONFLICT (tenant_id, role_id, action_code) DO NOTHING;

INSERT INTO core.user_role (tenant_id, user_account_id, role_id, created_by, updated_by)
SELECT c.tenant_id, ur.user_account_id, c.id, 'V318', 'V318'
  FROM core.role c
  JOIN core.role r
    ON r.tenant_id = c.tenant_id
   AND r.code = 'tenant-admin'
   AND r.is_system
  JOIN core.user_role ur
    ON ur.tenant_id = r.tenant_id
   AND ur.role_id = r.id
 WHERE c.code = 'admin-money-access'
   AND c.created_by = 'V318'
ON CONFLICT (tenant_id, user_account_id, role_id) DO NOTHING;

-- ─────────────────────────────────────────────────────────────────────────────
-- 3. tenant-admin loses the money actions
-- ─────────────────────────────────────────────────────────────────────────────
DELETE FROM core.role_action ra
 USING core.role r, reference.action a
 WHERE r.tenant_id = ra.tenant_id
   AND r.id = ra.role_id
   AND r.code = 'tenant-admin'
   AND r.is_system
   AND a.code = ra.action_code
   AND a.is_money;

-- ─────────────────────────────────────────────────────────────────────────────
-- 4. The guard
--    core.seed_system_roles grants every catalogue code to tenant-admin, and some forty later scripts grant
--    their own actions to it by name for every new tenant. Rewriting each is forty chances to miss one, and
--    the next ticket would add a forty-first. So the rule lives here, once: a money action granted to the
--    seeded tenant-admin role is dropped. Dropped, not refused, so that seeding a tenant still succeeds -
--    the same choice V083 made for core.tenant.impersonate.
--    The application cannot reach this: tenant-admin is a locked role, RoleServiceImpl refuses to edit it.
-- ─────────────────────────────────────────────────────────────────────────────
CREATE OR REPLACE FUNCTION core.restrict_tenant_admin_money_grant()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    IF EXISTS (
           SELECT 1
             FROM reference.action a
            WHERE a.code = NEW.action_code
              AND a.is_money
       )
       AND EXISTS (
           SELECT 1
             FROM core.role r
            WHERE r.id = NEW.role_id
              AND r.tenant_id = NEW.tenant_id
              AND r.code = 'tenant-admin'
              AND r.is_system
       ) THEN
        RETURN NULL;
    END IF;
    RETURN NEW;
END;
$$;

REVOKE EXECUTE ON FUNCTION core.restrict_tenant_admin_money_grant() FROM PUBLIC;

CREATE TRIGGER role_action_restrict_tenant_admin_money
    BEFORE INSERT OR UPDATE ON core.role_action
    FOR EACH ROW
    EXECUTE FUNCTION core.restrict_tenant_admin_money_grant();

-- ─────────────────────────────────────────────────────────────────────────────
-- 5. Bootstrap sessions keep every money action
--    The one current copy of core.resolve_impersonation: it replaces V164's, and the only change is the
--    bootstrap branch.
-- ─────────────────────────────────────────────────────────────────────────────
CREATE OR REPLACE FUNCTION core.resolve_impersonation(
    p_session_id uuid,
    p_platform_user_id uuid
)
RETURNS TABLE (
    session_id uuid,
    tenant_id uuid,
    platform_user_id uuid,
    target_user_account_id uuid,
    target_email text,
    action_codes text[]
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, pg_temp
AS $$
DECLARE
    v_session record;
    v_target_email text := NULL;
    v_action_codes text[] := ARRAY[]::text[];
BEGIN
    SELECT s.id, s.tenant_id, s.platform_user_id, s.target_user_account_id
    INTO v_session
    FROM core.impersonation_session s
    WHERE s.id = p_session_id
      AND s.platform_user_id = p_platform_user_id
      AND s.ended_at IS NULL
      AND s.expires_at > CURRENT_TIMESTAMP;

    IF NOT FOUND THEN
        RETURN;
    END IF;

    IF v_session.target_user_account_id IS NOT NULL THEN
        SELECT ua.email INTO v_target_email
        FROM core.user_account ua
        WHERE ua.tenant_id = v_session.tenant_id
          AND ua.id = v_session.target_user_account_id;

        -- W-73.4: a disabled target account holds no action
        SELECT coalesce(array_agg(DISTINCT ra.action_code::text ORDER BY ra.action_code::text), ARRAY[]::text[])
        INTO v_action_codes
        FROM core.user_role ur
        JOIN core.role_action ra
          ON ra.tenant_id = ur.tenant_id
         AND ra.role_id = ur.role_id
        JOIN core.user_account ua
          ON ua.tenant_id = ur.tenant_id
         AND ua.id = ur.user_account_id
         AND ua.status = 'ACTIVE'
        WHERE ur.tenant_id = v_session.tenant_id
          AND ur.user_account_id = v_session.target_user_account_id;
    ELSE
        -- Bootstrap session: the action codes of the tenant-admin role, plus every money action (W-128.3).
        -- tenant-admin no longer holds money actions, and platform staff setting up a new customer still
        -- have to set up its payroll before the customer has a user of its own.
        SELECT coalesce(array_agg(DISTINCT codes.action_code ORDER BY codes.action_code), ARRAY[]::text[])
        INTO v_action_codes
        FROM (
            SELECT ra.action_code::text AS action_code
            FROM core.role r
            JOIN core.role_action ra
              ON ra.tenant_id = r.tenant_id
             AND ra.role_id = r.id
            WHERE r.tenant_id = v_session.tenant_id
              AND r.code = 'tenant-admin'
              AND r.is_system
            UNION
            SELECT a.code::text
            FROM reference.action a
            WHERE a.is_money
        ) AS codes;
    END IF;

    RETURN QUERY
    SELECT
        v_session.id,
        v_session.tenant_id,
        v_session.platform_user_id,
        v_session.target_user_account_id,
        v_target_email,
        v_action_codes;
END;
$$;

REVOKE EXECUTE ON FUNCTION core.resolve_impersonation(uuid, uuid) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION core.resolve_impersonation(uuid, uuid) TO app_user;
