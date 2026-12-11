-- Migration: V312__leave_policy_document_threshold.sql
-- Description: Support day-threshold document requirements on Sick Leave policies

ALTER TABLE core.leave_policy
    ADD COLUMN document_required_after_days NUMERIC(10,2) NULL;

ALTER TABLE core.leave_policy
    ADD CONSTRAINT chk_leave_policy_doc_threshold_positive
        CHECK (document_required_after_days IS NULL OR document_required_after_days > 0),
    ADD CONSTRAINT chk_leave_policy_doc_threshold_requires_doc
        CHECK (requires_document = true OR document_required_after_days IS NULL);
