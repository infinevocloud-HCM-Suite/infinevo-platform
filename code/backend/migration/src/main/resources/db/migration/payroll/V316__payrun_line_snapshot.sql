-- Migration: V316__payrun_line_snapshot.sql
-- Schema: payroll
-- Purpose: W-114.36 "What changed?" — store the one previous compute's pay lines per run so a
--   recompute can compare line by line against the compute before it.

CREATE TABLE payroll.payrun_line_snapshot (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES core.tenant(tenant_id),
    payrun_id UUID NOT NULL REFERENCES payroll.payrun(id) ON DELETE CASCADE,
    employee_id UUID NOT NULL,
    compute_attempt INT NOT NULL,
    line_kind VARCHAR(16) NOT NULL,
    component_code VARCHAR(64) NOT NULL,
    component_name VARCHAR(120) NOT NULL,
    amount NUMERIC(19,4) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_payrun_line_snapshot_tenant_run_emp
    ON payroll.payrun_line_snapshot (tenant_id, payrun_id, employee_id);

ALTER TABLE payroll.payrun_line_snapshot ENABLE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation ON payroll.payrun_line_snapshot
    USING (
      tenant_id = CASE
        WHEN current_setting('app.current_tenant_id', true) IS NULL THEN NULL
        WHEN current_setting('app.current_tenant_id', true) = '' THEN NULL
        ELSE current_setting('app.current_tenant_id', true)::uuid
      END
    );

GRANT SELECT, INSERT, DELETE ON payroll.payrun_line_snapshot TO app_user;
