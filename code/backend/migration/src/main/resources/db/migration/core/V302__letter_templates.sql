-- Migration: V302__letter_templates.sql
-- Schema: core
-- Purpose: W-124.4 letter templates for every HR letter, and the letters issued from them.
--   1. core.letter_template: a template written in the editor (HTML, optional letterhead) or a Word .docx upload;
--      one default per letter type; retired instead of deleted once a letter used it.
--   2. core.letter_issue: one row per letter issued - which template, what about (a salary version), the stored file.
--   3. core.document.kind gains HR_LETTER (an issued letter, filed against the employee) and LETTER_TEMPLATE (a Word
--      template or letterhead, filed against the tenant). Widening only, as V160 did.
--   4. Two actions: core.letter_template.manage and core.letter.issue, granted to HR, the payroll officer and the
--      two admin roles; new tenants through a trigger, existing tenants by a backfill (V289's pattern).
--   The LETTER_ISSUED notification is V303, on its own so the notification tests can apply it alone.
-- Expand only: the previous release reads none of this.
-- ${...} is safe here: Flyway placeholder replacement has been off since W-20.1.

-- ─────────────────────────────────────────────────────────────────────────────
-- 1. Document kinds
-- ─────────────────────────────────────────────────────────────────────────────
ALTER TABLE core.document DROP CONSTRAINT document_kind_check;

ALTER TABLE core.document
    ADD CONSTRAINT document_kind_check CHECK (kind IN (
        'EMPLOYEE_DOCUMENT', 'LEAVE_ATTACHMENT', 'REIMBURSEMENT_RECEIPT',
        'INVESTMENT_PROOF', 'PAYSLIP', 'EXPORT', 'FORM16_PART_A', 'TENANT_LOGO',
        'HR_LETTER', 'LETTER_TEMPLATE'));

-- ─────────────────────────────────────────────────────────────────────────────
-- 2. Templates
-- ─────────────────────────────────────────────────────────────────────────────
CREATE TABLE core.letter_template (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES core.tenant(tenant_id),
    letter_type VARCHAR(40) NOT NULL,
    name VARCHAR(120) NOT NULL,
    format VARCHAR(8) NOT NULL,
    -- EDITOR: cleaned HTML with {{field}} placeholders. NULL for a Word template.
    body_html TEXT NULL,
    -- WORD: the uploaded .docx in core.document (kind LETTER_TEMPLATE). NULL for an editor template.
    word_document_id UUID NULL REFERENCES core.document(id),
    -- EDITOR only, optional: a PNG, JPG or PDF printed behind every page (kind LETTER_TEMPLATE).
    letterhead_document_id UUID NULL REFERENCES core.document(id),
    margin_top_mm INT NOT NULL DEFAULT 40,
    margin_bottom_mm INT NOT NULL DEFAULT 25,
    signatory_name VARCHAR(120) NULL,
    signatory_title VARCHAR(120) NULL,
    is_default BOOLEAN NOT NULL DEFAULT false,
    is_retired BOOLEAN NOT NULL DEFAULT false,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT 'system',
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by VARCHAR(100) NOT NULL DEFAULT 'system',
    CONSTRAINT ck_letter_template_type CHECK (letter_type IN ('SALARY_REVISION')),
    CONSTRAINT ck_letter_template_format CHECK (format IN ('EDITOR', 'WORD')),
    CONSTRAINT ck_letter_template_body CHECK (
        (format = 'EDITOR' AND body_html IS NOT NULL AND word_document_id IS NULL)
        OR (format = 'WORD' AND word_document_id IS NOT NULL AND body_html IS NULL AND letterhead_document_id IS NULL)),
    CONSTRAINT ck_letter_template_margins CHECK (
        margin_top_mm BETWEEN 0 AND 120 AND margin_bottom_mm BETWEEN 0 AND 120),
    CONSTRAINT ck_letter_template_default_live CHECK (NOT (is_default AND is_retired))
);

-- One default per letter type, and one live template per name. Both lead with tenant_id (DEBT-018).
CREATE UNIQUE INDEX uk_letter_template_default ON core.letter_template (tenant_id, letter_type) WHERE is_default;
CREATE UNIQUE INDEX uk_letter_template_name ON core.letter_template (tenant_id, lower(name)) WHERE NOT is_retired;
CREATE INDEX idx_letter_template_type ON core.letter_template (tenant_id, letter_type, is_retired);

ALTER TABLE core.letter_template ENABLE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation ON core.letter_template
    USING (
      tenant_id = CASE
        WHEN current_setting('app.current_tenant_id', true) IS NULL THEN NULL
        WHEN current_setting('app.current_tenant_id', true) = '' THEN NULL
        ELSE current_setting('app.current_tenant_id', true)::uuid
      END
    );

GRANT SELECT, INSERT, UPDATE, DELETE ON core.letter_template TO app_user;

-- ─────────────────────────────────────────────────────────────────────────────
-- 3. Issued letters
-- ─────────────────────────────────────────────────────────────────────────────
CREATE TABLE core.letter_issue (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES core.tenant(tenant_id),
    template_id UUID NOT NULL REFERENCES core.letter_template(id),
    letter_type VARCHAR(40) NOT NULL,
    -- What the letter is about, for its type: a salary version id for SALARY_REVISION.
    subject_id UUID NOT NULL,
    employee_id UUID NOT NULL REFERENCES core.employee(id),
    document_id UUID NOT NULL REFERENCES core.document(id),
    signatory_name VARCHAR(120) NULL,
    signatory_title VARCHAR(120) NULL,
    issued_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    issued_by VARCHAR(100) NOT NULL,
    emailed_at TIMESTAMPTZ NULL,
    emailed_by VARCHAR(100) NULL,
    CONSTRAINT ck_letter_issue_type CHECK (letter_type IN ('SALARY_REVISION'))
);

CREATE INDEX idx_letter_issue_subject ON core.letter_issue (tenant_id, letter_type, subject_id, issued_at DESC);
CREATE INDEX idx_letter_issue_employee ON core.letter_issue (tenant_id, employee_id);
-- Foreign keys looked up alone (README rule 5).
CREATE INDEX idx_letter_issue_template ON core.letter_issue (template_id);
CREATE INDEX idx_letter_issue_document ON core.letter_issue (document_id);

ALTER TABLE core.letter_issue ENABLE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation ON core.letter_issue
    USING (
      tenant_id = CASE
        WHEN current_setting('app.current_tenant_id', true) IS NULL THEN NULL
        WHEN current_setting('app.current_tenant_id', true) = '' THEN NULL
        ELSE current_setting('app.current_tenant_id', true)::uuid
      END
    );

GRANT SELECT, INSERT, UPDATE, DELETE ON core.letter_issue TO app_user;

-- ─────────────────────────────────────────────────────────────────────────────
-- 4. Actions and grants
-- ─────────────────────────────────────────────────────────────────────────────
INSERT INTO reference.action (code, name, module, description) VALUES
    ('core.letter_template.manage', 'Manage letter templates', 'core', 'Write, upload, copy and retire the templates HR letters are made from'),
    ('core.letter.issue', 'Issue letters', 'core', 'Issue a letter from a template, store it in the employee''s documents and email it')
ON CONFLICT (code) DO NOTHING;

CREATE OR REPLACE FUNCTION core.grant_letter_actions(p_tenant_id UUID)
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
        ('platform-admin', 'core.letter_template.manage'),
        ('tenant-admin', 'core.letter_template.manage'),
        ('hr', 'core.letter_template.manage'),
        ('payroll-officer', 'core.letter_template.manage'),
        ('platform-admin', 'core.letter.issue'),
        ('tenant-admin', 'core.letter.issue'),
        ('hr', 'core.letter.issue'),
        ('payroll-officer', 'core.letter.issue')
    ) AS grants (role_code, action_code)
    JOIN core.role r
        ON r.tenant_id = p_tenant_id
       AND r.code = grants.role_code
       AND r.is_system
    ON CONFLICT (tenant_id, role_id, action_code) DO NOTHING;
END;
$$;

REVOKE EXECUTE ON FUNCTION core.grant_letter_actions(UUID) FROM PUBLIC;

CREATE OR REPLACE FUNCTION core.tenant_grant_letter_actions()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    PERFORM core.grant_letter_actions(NEW.tenant_id);
    RETURN NEW;
END;
$$;

REVOKE EXECUTE ON FUNCTION core.tenant_grant_letter_actions() FROM PUBLIC;

-- Its name sorts after tenant_seed_system_roles, so it fires once the roles exist.
DROP TRIGGER IF EXISTS tenant_seed_system_roles_letters ON core.tenant;
CREATE TRIGGER tenant_seed_system_roles_letters
    AFTER INSERT ON core.tenant
    FOR EACH ROW
    EXECUTE FUNCTION core.tenant_grant_letter_actions();

SELECT core.grant_letter_actions(t.tenant_id) FROM core.tenant t;
