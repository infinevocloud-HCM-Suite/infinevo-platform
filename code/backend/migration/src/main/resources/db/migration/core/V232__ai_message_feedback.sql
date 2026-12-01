-- Migration: V232__ai_message_feedback.sql
-- Schema: core
-- Purpose: W-114.25 a thumbs up or down on one AI helper answer - core.ai_message_feedback - and the counts the
--          platform admin reads, core.ai_feedback_counts(uuid).
--
-- Expand only: one new table and one new function; the previous release reads neither. A rating is deleted with its
-- message by the foreign key, so the 30-day sweep (V230) and retention_user need no change: they delete messages
-- and the database removes the ratings, as it already removes the messages of a session (V200).
-- No text column: a rating is UP or DOWN and, for DOWN only, one of three reason codes.

-- 1. The table. user_id is the rater, always the owner of the chat (the service checks the session before it writes).
CREATE TABLE core.ai_message_feedback (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES core.tenant(tenant_id),
    message_id UUID NOT NULL REFERENCES core.ai_message(id) ON DELETE CASCADE,
    user_id UUID NOT NULL,
    rating VARCHAR(8) NOT NULL CHECK (rating IN ('UP', 'DOWN')),
    reason_code VARCHAR(24) NULL CHECK (reason_code IN ('WRONG_FIGURE', 'DID_NOT_ANSWER', 'OTHER')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_ai_message_feedback_reason_needs_down CHECK (reason_code IS NULL OR rating = 'DOWN')
);

-- 2. One rating per message, and the conflict target of the upsert. Leads with tenant_id (DEBT-018).
CREATE UNIQUE INDEX uk_ai_message_feedback_tenant_message ON core.ai_message_feedback (tenant_id, message_id);

-- The cascade from core.ai_message looks ratings up by message_id alone, so this one index does not lead with
-- tenant_id: it indexes the foreign key (README rule 5), as V117 and V118 do. Keep it in any DEBT-018 sweep.
CREATE INDEX idx_ai_message_feedback_message ON core.ai_message_feedback (message_id);

-- 3. Row-level security, the standard policy (V200:65-74).
ALTER TABLE core.ai_message_feedback ENABLE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation ON core.ai_message_feedback
    USING (
      tenant_id = CASE
        WHEN current_setting('app.current_tenant_id', true) IS NULL THEN NULL
        WHEN current_setting('app.current_tenant_id', true) = '' THEN NULL
        ELSE current_setting('app.current_tenant_id', true)::uuid
      END
    );

-- 4. Grants (V200:89-91).
GRANT SELECT, INSERT, UPDATE, DELETE ON core.ai_message_feedback TO app_user;

-- 5. Counts for platform staff, across tenants, on the pattern of core.set_subscription_ai (V192). Numbers only:
--    no message id, no user id, no text. One row for a tenant that exists, with zeros when nothing is rated;
--    no row for an unknown tenant. The endpoint that calls it is platform-tenant only.
CREATE FUNCTION core.ai_feedback_counts(p_tenant_id uuid)
RETURNS TABLE (
    up bigint,
    down bigint,
    down_wrong_figure bigint,
    down_did_not_answer bigint,
    down_other bigint,
    down_no_reason bigint
)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = pg_catalog, pg_temp
AS $$
    SELECT
        count(*) FILTER (WHERE f.rating = 'UP'),
        count(*) FILTER (WHERE f.rating = 'DOWN'),
        count(*) FILTER (WHERE f.rating = 'DOWN' AND f.reason_code = 'WRONG_FIGURE'),
        count(*) FILTER (WHERE f.rating = 'DOWN' AND f.reason_code = 'DID_NOT_ANSWER'),
        count(*) FILTER (WHERE f.rating = 'DOWN' AND f.reason_code = 'OTHER'),
        count(*) FILTER (WHERE f.rating = 'DOWN' AND f.reason_code IS NULL)
    FROM core.tenant t
    LEFT JOIN core.ai_message_feedback f ON f.tenant_id = t.tenant_id
    WHERE t.tenant_id = p_tenant_id
    GROUP BY t.tenant_id;
$$;

REVOKE EXECUTE ON FUNCTION core.ai_feedback_counts(uuid) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION core.ai_feedback_counts(uuid) TO app_user;
