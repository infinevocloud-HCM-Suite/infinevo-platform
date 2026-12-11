-- Migration: V305__approval_escalation_warning_and_email_tokens.sql
-- Description: Add pre-escalation warning tracking on core.approval_step and single-use email action tokens
-- for approving or rejecting pending steps from escalation warning emails.

-- 1. Track once-per-step 24h pre-escalation warning so the 15-minute EscalationSweep never spams approvers.
ALTER TABLE core.approval_step
    ADD COLUMN escalation_warning_sent_at TIMESTAMPTZ NULL;

-- 2. Single-use, tenant-scoped email action tokens (hashed, expiring, bound to one step and approver).
CREATE TABLE core.approval_email_action_token (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES core.tenant(tenant_id) ON DELETE CASCADE,
    step_id UUID NOT NULL REFERENCES core.approval_step(id) ON DELETE CASCADE,
    approver_employee_id UUID NOT NULL REFERENCES core.employee(id),
    action VARCHAR(16) NOT NULL,
    token_hash VARCHAR(64) NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    used_at TIMESTAMPTZ NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_approval_email_token_action CHECK (action IN ('APPROVE', 'REJECT'))
);

CREATE UNIQUE INDEX uk_approval_email_token_hash
    ON core.approval_email_action_token (token_hash);
CREATE INDEX idx_approval_email_token_step
    ON core.approval_email_action_token (tenant_id, step_id, used_at);

ALTER TABLE core.approval_email_action_token ENABLE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation ON core.approval_email_action_token
    USING (
      tenant_id = CASE
        WHEN current_setting('app.current_tenant_id', true) IS NULL THEN NULL
        WHEN current_setting('app.current_tenant_id', true) = '' THEN NULL
        ELSE current_setting('app.current_tenant_id', true)::uuid
      END
    );

GRANT SELECT, INSERT, UPDATE ON core.approval_email_action_token TO app_user, worker_user;
