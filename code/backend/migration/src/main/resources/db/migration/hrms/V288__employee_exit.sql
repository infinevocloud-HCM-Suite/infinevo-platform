-- Migration: V288__employee_exit.sql
-- Description: W-103.1 hrms.employee_exit: one person leaving. The employee resigns online or HR records any of the
--   five reasons; the reporting manager agrees the last working day (the EXIT approval, V289), HR confirms, and HR
--   marks the employee as left from the day after the last working day (W-103.3). The server sets every status.
--   At most one exit per employee that is not withdrawn or cancelled. No money columns.

CREATE TABLE hrms.employee_exit (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES core.tenant(tenant_id),
    employee_id UUID NOT NULL REFERENCES core.employee(id),
    reason VARCHAR(20) NOT NULL
        CHECK (reason IN ('RESIGNATION', 'RETIREMENT', 'TERMINATION', 'DEATH', 'DISABLEMENT')),
    source VARCHAR(10) NOT NULL CHECK (source IN ('EMPLOYEE', 'HR', 'AI')),
    status VARCHAR(20) NOT NULL
        CHECK (status IN ('SUBMITTED', 'WAITING_HR', 'CONFIRMED', 'LEFT', 'WITHDRAWN', 'CANCELLED')),
    notice_date DATE,
    -- What the employee (or HR) first asked for; last_working_day is the agreed or confirmed day.
    requested_last_working_day DATE NOT NULL,
    last_working_day DATE NOT NULL,
    required_notice_days INTEGER CHECK (required_notice_days IS NULL OR required_notice_days BETWEEN 0 AND 365),
    employee_note VARCHAR(2000),
    -- The reporting manager on the day the exit was submitted; null when there was none.
    manager_employee_id UUID REFERENCES core.employee(id),
    manager_decision VARCHAR(10) CHECK (manager_decision IS NULL OR manager_decision IN ('AGREED', 'DISAGREED')),
    manager_note VARCHAR(2000),
    manager_decided_at TIMESTAMPTZ,
    approval_instance_id UUID,
    confirmed_by VARCHAR(100),
    confirmed_at TIMESTAMPTZ,
    hr_note VARCHAR(2000),
    cancel_reason VARCHAR(500),
    cancelled_by VARCHAR(100),
    cancelled_at TIMESTAMPTZ,
    withdrawn_at TIMESTAMPTZ,
    left_by VARCHAR(100),
    left_at TIMESTAMPTZ,
    clearance_completed_at TIMESTAMPTZ,
    is_clearance_notified BOOLEAN NOT NULL DEFAULT false,
    experience_letter_issued_on DATE,
    relieving_letter_issued_on DATE,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT 'system',
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by VARCHAR(100) NOT NULL DEFAULT 'system',
    CONSTRAINT ck_employee_exit_notice_date CHECK (notice_date IS NULL OR notice_date <= last_working_day),
    CONSTRAINT uk_employee_exit_tenant_id UNIQUE (tenant_id, id)
);

-- One live exit per employee; a withdrawn or cancelled one may be followed by another.
CREATE UNIQUE INDEX uk_employee_exit_live
    ON hrms.employee_exit (tenant_id, employee_id)
    WHERE status NOT IN ('WITHDRAWN', 'CANCELLED');

-- The exits list and its "Due to be marked as left" filter.
CREATE INDEX idx_employee_exit_tenant_status_day
    ON hrms.employee_exit (tenant_id, status, last_working_day);

CREATE INDEX idx_employee_exit_tenant_employee
    ON hrms.employee_exit (tenant_id, employee_id);

ALTER TABLE hrms.employee_exit ENABLE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation ON hrms.employee_exit
    USING (
      tenant_id = CASE
        WHEN current_setting('app.current_tenant_id', true) IS NULL THEN NULL
        WHEN current_setting('app.current_tenant_id', true) = '' THEN NULL
        ELSE current_setting('app.current_tenant_id', true)::uuid
      END
    );
