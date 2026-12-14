-- Migration: V315__approval_step_role_queue.sql
-- Description: W-126.5 Role approval steps go to every holder of the role (assignee_role_id queue on core.approval_step)

ALTER TABLE core.approval_step
    ADD COLUMN assignee_role_id UUID NULL;

ALTER TABLE core.approval_step
    ADD CONSTRAINT fk_approval_step_assignee_role
    FOREIGN KEY (tenant_id, assignee_role_id) REFERENCES core.role (tenant_id, id);

CREATE INDEX idx_approval_step_role_pending
    ON core.approval_step (tenant_id, assignee_role_id, decision);

ALTER TABLE core.approval_step
    ADD CONSTRAINT chk_approval_step_pending_single_assignee
    CHECK (NOT (decision IS NULL AND assignee_employee_id IS NOT NULL AND assignee_role_id IS NOT NULL));
