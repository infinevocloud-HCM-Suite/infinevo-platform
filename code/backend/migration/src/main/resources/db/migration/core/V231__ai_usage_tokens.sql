-- Migration: V231__ai_usage_tokens.sql
-- Schema: core
-- Purpose: W-114.24 token totals per tenant and calendar month on core.ai_usage, beside the request count; the
--          tenant list and overview report them so the platform admin sees this month's tokens and estimated cost.
--
-- Expand only: three columns with a default of 0; the previous release never reads them, and its row mapper ignores
-- the extra OUT columns, which are added at the end. No new table, so the table's tenant_id, policy and unique index
-- (V192) stay as they are. app_user already holds UPDATE on core.ai_usage and still may not DELETE (V192 step 7).

-- 1. The token totals. Whole numbers; cost is worked out when read and never stored.
ALTER TABLE core.ai_usage
    ADD COLUMN input_tokens BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN output_tokens BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN cached_input_tokens BIGINT NOT NULL DEFAULT 0;

ALTER TABLE core.ai_usage
    ADD CONSTRAINT ck_ai_usage_input_tokens CHECK (input_tokens >= 0),
    ADD CONSTRAINT ck_ai_usage_output_tokens CHECK (output_tokens >= 0),
    ADD CONSTRAINT ck_ai_usage_cached_input_tokens CHECK (cached_input_tokens >= 0);

-- 2. The tenant list reports the three totals. The OUT columns change, which CREATE OR REPLACE cannot do, so each
--    function is dropped first, as V192 did. Rebuilt from V192, the newest definition; this month's usage row is now
--    one LEFT JOIN instead of a sub-select, so the count and the three totals come from the same row.
DROP FUNCTION IF EXISTS core.get_tenant_overview(uuid);
DROP FUNCTION IF EXISTS core.list_tenants();

CREATE FUNCTION core.list_tenants()
RETURNS TABLE (
    tenant_id uuid,
    name text,
    country_code char(2),
    timezone varchar(64),
    status varchar(16),
    modules text[],
    created_at timestamptz,
    current_period_end date,
    user_count bigint,
    admin_invitation_email varchar(255),
    admin_invitation_status text,
    employee_count bigint,
    employee_limit integer,
    plan varchar(16),
    support_plan varchar(16),
    ai_enabled boolean,
    ai_monthly_request_cap integer,
    ai_usage_this_month integer,
    ai_input_tokens_this_month bigint,
    ai_output_tokens_this_month bigint,
    ai_cached_input_tokens_this_month bigint
)
LANGUAGE sql
SECURITY DEFINER
SET search_path = pg_catalog, pg_temp
AS $$
    SELECT
        t.tenant_id,
        t.name,
        t.country_code,
        t.timezone,
        s.status,
        coalesce(
            (
                SELECT array_agg(sm.module::text ORDER BY sm.module)
                FROM core.subscription_module sm
                WHERE sm.tenant_id = t.tenant_id
                  AND sm.revoked_on IS NULL
            ),
            ARRAY[]::text[]
        ) AS modules,
        t.created_at,
        s.current_period_end,
        (
            SELECT count(*)::bigint
            FROM core.user_account ua
            WHERE ua.tenant_id = t.tenant_id
        ) AS user_count,
        ai.email AS admin_invitation_email,
        coalesce(ai.state, 'NONE') AS admin_invitation_status,
        (
            SELECT count(*)::bigint
            FROM core.employee e
            WHERE e.tenant_id = t.tenant_id
              AND e.is_deleted = false
              AND e.status <> 'TERMINATED'
        ) AS employee_count,
        s.employee_limit,
        s.plan,
        s.support_plan,
        coalesce(s.ai_enabled, false) AS ai_enabled,
        s.ai_monthly_request_cap,
        coalesce(au.request_count, 0) AS ai_usage_this_month,
        coalesce(au.input_tokens, 0) AS ai_input_tokens_this_month,
        coalesce(au.output_tokens, 0) AS ai_output_tokens_this_month,
        coalesce(au.cached_input_tokens, 0) AS ai_cached_input_tokens_this_month
    FROM core.tenant t
    LEFT JOIN core.subscription s ON s.tenant_id = t.tenant_id
    LEFT JOIN core.ai_usage au
      ON au.tenant_id = t.tenant_id
     AND au.usage_month = date_trunc('month', now() AT TIME ZONE 'UTC')::date
    LEFT JOIN LATERAL (
        SELECT
            ui.email,
            CASE WHEN ui.status = 'ACCEPTED' THEN 'ACCEPTED' ELSE 'PENDING' END AS state
        FROM core.user_invitation ui
        JOIN core.user_invitation_role uir
          ON uir.tenant_id = ui.tenant_id
         AND uir.invitation_id = ui.id
        JOIN core.role r
          ON r.tenant_id = uir.tenant_id
         AND r.id = uir.role_id
         AND r.code = 'tenant-admin'
        WHERE ui.tenant_id = t.tenant_id
          AND (ui.status = 'ACCEPTED' OR (ui.status = 'PENDING' AND ui.expires_at > now()))
        ORDER BY (ui.status = 'ACCEPTED') DESC, ui.created_at DESC
        LIMIT 1
    ) ai ON true
    ORDER BY t.name;
$$;

REVOKE EXECUTE ON FUNCTION core.list_tenants() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION core.list_tenants() TO app_user;

CREATE FUNCTION core.get_tenant_overview(p_tenant_id uuid)
RETURNS TABLE (
    tenant_id uuid,
    name text,
    country_code char(2),
    timezone varchar(64),
    status varchar(16),
    modules text[],
    created_at timestamptz,
    current_period_end date,
    user_count bigint,
    admin_invitation_email varchar(255),
    admin_invitation_status text,
    employee_count bigint,
    employee_limit integer,
    plan varchar(16),
    support_plan varchar(16),
    ai_enabled boolean,
    ai_monthly_request_cap integer,
    ai_usage_this_month integer,
    ai_input_tokens_this_month bigint,
    ai_output_tokens_this_month bigint,
    ai_cached_input_tokens_this_month bigint
)
LANGUAGE sql
SECURITY DEFINER
SET search_path = pg_catalog, pg_temp
AS $$
    SELECT
        lt.tenant_id,
        lt.name,
        lt.country_code,
        lt.timezone,
        lt.status,
        lt.modules,
        lt.created_at,
        lt.current_period_end,
        lt.user_count,
        lt.admin_invitation_email,
        lt.admin_invitation_status,
        lt.employee_count,
        lt.employee_limit,
        lt.plan,
        lt.support_plan,
        lt.ai_enabled,
        lt.ai_monthly_request_cap,
        lt.ai_usage_this_month,
        lt.ai_input_tokens_this_month,
        lt.ai_output_tokens_this_month,
        lt.ai_cached_input_tokens_this_month
    FROM core.list_tenants() lt
    WHERE lt.tenant_id = p_tenant_id;
$$;

REVOKE EXECUTE ON FUNCTION core.get_tenant_overview(uuid) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION core.get_tenant_overview(uuid) TO app_user;
