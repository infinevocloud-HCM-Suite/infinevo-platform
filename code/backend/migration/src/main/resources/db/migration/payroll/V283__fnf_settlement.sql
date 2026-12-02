-- Migration: V283__fnf_settlement.sql
-- Description: W-90 full and final settlement.
--   payroll.fnf_setting — one row per tenant: how a day of encashed leave and a day of notice are valued.
--     A tenant with no row uses BASIC_DA_30 for leave and GROSS_30 for notice.
--   payroll.fnf_settlement — one leaver's settlement: who, when, why, HR's choices and the totals.
--     At most one that is not cancelled per employee.
--   payroll.fnf_settlement_line — its earnings and deductions. HR may switch a line off or change its
--     amount; the drafted amount and the reason are kept.

CREATE TABLE payroll.fnf_setting (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES core.tenant(tenant_id),
    leave_day_rate VARCHAR(20) NOT NULL DEFAULT 'BASIC_DA_30'
        CHECK (leave_day_rate IN ('BASIC_DA_30', 'BASIC_DA_26', 'GROSS_30')),
    notice_day_rate VARCHAR(20) NOT NULL DEFAULT 'GROSS_30'
        CHECK (notice_day_rate IN ('GROSS_30', 'BASIC_30')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT 'system',
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by VARCHAR(100) NOT NULL DEFAULT 'system',
    CONSTRAINT uk_fnf_setting_tenant UNIQUE (tenant_id)
);

ALTER TABLE payroll.fnf_setting ENABLE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation ON payroll.fnf_setting
    USING (
      tenant_id = CASE
        WHEN current_setting('app.current_tenant_id', true) IS NULL THEN NULL
        WHEN current_setting('app.current_tenant_id', true) = '' THEN NULL
        ELSE current_setting('app.current_tenant_id', true)::uuid
      END
    );

CREATE TABLE payroll.fnf_settlement (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES core.tenant(tenant_id),
    employee_id UUID NOT NULL REFERENCES core.employee(id),
    last_working_day DATE NOT NULL,
    notice_given_on DATE,
    reason VARCHAR(20) NOT NULL
        CHECK (reason IN ('RESIGNATION', 'RETIREMENT', 'TERMINATION', 'DEATH', 'DISABLEMENT')),
    required_notice_days INTEGER CHECK (required_notice_days IS NULL OR required_notice_days BETWEEN 0 AND 365),
    is_salary_held BOOLEAN NOT NULL DEFAULT false,
    status VARCHAR(20) NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT', 'APPROVED', 'PAID', 'CANCELLED')),
    total_earnings NUMERIC(14,2) NOT NULL DEFAULT 0.00 CHECK (total_earnings >= 0),
    total_deductions NUMERIC(14,2) NOT NULL DEFAULT 0.00 CHECK (total_deductions >= 0),
    net_payable NUMERIC(14,2) NOT NULL DEFAULT 0.00 CHECK (net_payable >= 0),
    recoverable_from_employee NUMERIC(14,2) NOT NULL DEFAULT 0.00 CHECK (recoverable_from_employee >= 0),
    tax_note VARCHAR(500),
    payrun_id UUID REFERENCES payroll.payrun(id),
    gratuity_settlement_id UUID REFERENCES payroll.gratuity_settlement(id),
    -- True when approving this settlement made the linked gratuity record; cancelling the pay run then cancels it.
    is_gratuity_record_created BOOLEAN NOT NULL DEFAULT false,
    -- JSON array of plain sentences from drafting: why a line was not drafted (for the statement).
    draft_notes TEXT,
    approved_by VARCHAR(100),
    approved_at TIMESTAMPTZ,
    paid_at TIMESTAMPTZ,
    cancelled_by VARCHAR(100),
    cancelled_at TIMESTAMPTZ,
    cancel_reason VARCHAR(500),
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT 'system',
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by VARCHAR(100) NOT NULL DEFAULT 'system',
    CONSTRAINT ck_fnf_settlement_notice_date CHECK (notice_given_on IS NULL OR notice_given_on <= last_working_day),
    CONSTRAINT uk_fnf_settlement_tenant_id UNIQUE (tenant_id, id)
);

-- One live settlement per employee; a cancelled one may be replaced.
CREATE UNIQUE INDEX uk_fnf_settlement_employee
    ON payroll.fnf_settlement (tenant_id, employee_id)
    WHERE status <> 'CANCELLED';

CREATE INDEX idx_fnf_settlement_tenant_status
    ON payroll.fnf_settlement (tenant_id, status);

CREATE INDEX idx_fnf_settlement_payrun
    ON payroll.fnf_settlement (tenant_id, payrun_id);

ALTER TABLE payroll.fnf_settlement ENABLE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation ON payroll.fnf_settlement
    USING (
      tenant_id = CASE
        WHEN current_setting('app.current_tenant_id', true) IS NULL THEN NULL
        WHEN current_setting('app.current_tenant_id', true) = '' THEN NULL
        ELSE current_setting('app.current_tenant_id', true)::uuid
      END
    );

CREATE TABLE payroll.fnf_settlement_line (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES core.tenant(tenant_id),
    settlement_id UUID NOT NULL,
    code VARCHAR(30) NOT NULL
        CHECK (code IN ('LEAVE_ENCASHMENT', 'GRATUITY', 'NOTICE_PAY', 'NOTICE_RECOVERY',
                        'DEDUCTION_RECOVERY', 'OTHER_EARNING', 'FINAL_TDS')),
    kind VARCHAR(10) NOT NULL CHECK (kind IN ('EARNING', 'DEDUCTION')),
    origin VARCHAR(10) NOT NULL CHECK (origin IN ('SYSTEM', 'MANUAL')),
    label VARCHAR(120) NOT NULL,
    deduction_type VARCHAR(20)
        CHECK (deduction_type IS NULL OR deduction_type IN
               ('ADVANCE_RECOVERY', 'LOAN_RECOVERY', 'ASSET_RECOVERY', 'DAMAGE', 'EXCESS_PAYMENT', 'OTHER')),
    drafted_amount NUMERIC(14,2) NOT NULL DEFAULT 0.00 CHECK (drafted_amount >= 0),
    amount NUMERIC(14,2) NOT NULL DEFAULT 0.00 CHECK (amount >= 0),
    tax_exempt_amount NUMERIC(14,2) NOT NULL DEFAULT 0.00 CHECK (tax_exempt_amount >= 0),
    is_taxable BOOLEAN NOT NULL DEFAULT true,
    is_included BOOLEAN NOT NULL DEFAULT true,
    is_amount_changed BOOLEAN NOT NULL DEFAULT false,
    change_reason VARCHAR(500),
    changed_by VARCHAR(100),
    changed_at TIMESTAMPTZ,
    workings TEXT,
    sort_order INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT 'system',
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by VARCHAR(100) NOT NULL DEFAULT 'system',
    CONSTRAINT ck_fnf_line_exempt_within_amount CHECK (tax_exempt_amount <= amount),
    -- Same-tenant by construction: the settlement must belong to the tenant this line is in.
    CONSTRAINT fnf_settlement_line_settlement_fkey
        FOREIGN KEY (tenant_id, settlement_id) REFERENCES payroll.fnf_settlement (tenant_id, id) ON DELETE CASCADE
);

CREATE INDEX idx_fnf_settlement_line_settlement
    ON payroll.fnf_settlement_line (tenant_id, settlement_id, sort_order);

ALTER TABLE payroll.fnf_settlement_line ENABLE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation ON payroll.fnf_settlement_line
    USING (
      tenant_id = CASE
        WHEN current_setting('app.current_tenant_id', true) IS NULL THEN NULL
        WHEN current_setting('app.current_tenant_id', true) = '' THEN NULL
        ELSE current_setting('app.current_tenant_id', true)::uuid
      END
    );
