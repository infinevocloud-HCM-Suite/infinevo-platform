-- Migration: V280__gratuity.sql
-- Description: W-91 gratuity.
--   payroll.gratuity_setting    — one row per tenant: which pay the 15-days-per-year formula uses.
--     A tenant with no row uses BASIC_DA_MIN_HALF_GROSS (Basic + DA, never under half the monthly gross).
--   payroll.gratuity_settlement — one gratuity calculation per leaver under the Payment of Gratuity
--     Act, 1972, with the tax-exempt and taxable split.

CREATE TABLE payroll.gratuity_setting (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES core.tenant(tenant_id),
    wage_base VARCHAR(30) NOT NULL DEFAULT 'BASIC_DA_MIN_HALF_GROSS'
        CHECK (wage_base IN ('BASIC_DA', 'BASIC_DA_MIN_HALF_GROSS')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT 'system',
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by VARCHAR(100) NOT NULL DEFAULT 'system',
    CONSTRAINT uk_gratuity_setting_tenant UNIQUE (tenant_id)
);

ALTER TABLE payroll.gratuity_setting ENABLE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation ON payroll.gratuity_setting
    USING (
      tenant_id = CASE
        WHEN current_setting('app.current_tenant_id', true) IS NULL THEN NULL
        WHEN current_setting('app.current_tenant_id', true) = '' THEN NULL
        ELSE current_setting('app.current_tenant_id', true)::uuid
      END
    );

CREATE TABLE payroll.gratuity_settlement (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES core.tenant(tenant_id),
    employee_id UUID NOT NULL REFERENCES core.employee(id),
    joining_date DATE NOT NULL,
    exit_date DATE NOT NULL,
    reason VARCHAR(20) NOT NULL
        CHECK (reason IN ('RESIGNATION', 'RETIREMENT', 'TERMINATION', 'DEATH', 'DISABLEMENT')),
    completed_years INTEGER NOT NULL CHECK (completed_years >= 0),
    is_exempt_from_5yr_rule BOOLEAN NOT NULL DEFAULT false,
    wage_base VARCHAR(30) NOT NULL
        CHECK (wage_base IN ('BASIC_DA', 'BASIC_DA_MIN_HALF_GROSS')),
    last_drawn_basic NUMERIC(14,2) NOT NULL CHECK (last_drawn_basic >= 0),
    last_drawn_da NUMERIC(14,2) NOT NULL DEFAULT 0.00 CHECK (last_drawn_da >= 0),
    monthly_gross NUMERIC(14,2) NOT NULL DEFAULT 0.00 CHECK (monthly_gross >= 0),
    gratuity_wage NUMERIC(14,2) NOT NULL CHECK (gratuity_wage >= 0),
    calculated_amount NUMERIC(14,2) NOT NULL CHECK (calculated_amount >= 0),
    statutory_ceiling NUMERIC(14,2) NOT NULL DEFAULT 2000000.00,
    gross_gratuity_payable NUMERIC(14,2) NOT NULL CHECK (gross_gratuity_payable >= 0),
    tax_exempt_amount NUMERIC(14,2) NOT NULL CHECK (tax_exempt_amount >= 0),
    taxable_amount NUMERIC(14,2) NOT NULL CHECK (taxable_amount >= 0),
    status VARCHAR(20) NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT', 'APPROVED', 'PAID', 'CANCELLED')),
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT 'system',
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by VARCHAR(100) NOT NULL DEFAULT 'system'
);

-- One live gratuity record per employee; a cancelled one may be replaced.
CREATE UNIQUE INDEX uk_gratuity_settlement_employee
    ON payroll.gratuity_settlement (tenant_id, employee_id)
    WHERE status <> 'CANCELLED';

CREATE INDEX idx_gratuity_settlement_tenant_status
    ON payroll.gratuity_settlement (tenant_id, status);

ALTER TABLE payroll.gratuity_settlement ENABLE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation ON payroll.gratuity_settlement
    USING (
      tenant_id = CASE
        WHEN current_setting('app.current_tenant_id', true) IS NULL THEN NULL
        WHEN current_setting('app.current_tenant_id', true) = '' THEN NULL
        ELSE current_setting('app.current_tenant_id', true)::uuid
      END
    );
