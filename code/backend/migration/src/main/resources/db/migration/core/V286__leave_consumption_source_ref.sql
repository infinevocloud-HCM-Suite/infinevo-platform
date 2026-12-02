-- Migration: V286__leave_consumption_source_ref.sql
-- Description: W-90 - leave days encashed in a full and final settlement are taken off the balance.
-- Such a row has no leave request (leave_request_id is already nullable, V132), so it carries the
-- reference of what consumed the days instead, e.g. 'fnf:<settlement id>'. One live row per reference
-- and allocation: recording the same encashment twice writes nothing. Reversal rows (reverses_id set)
-- carry the same reference and stay outside the index, as in uk_leave_consumption_request.
-- The tenant RLS policy on core.leave_consumption already covers the column; the table stays
-- append-only (V132 revokes UPDATE and DELETE from app_user).

ALTER TABLE core.leave_consumption ADD COLUMN source_ref VARCHAR(64) NULL;

CREATE UNIQUE INDEX uk_leave_consumption_source_ref
    ON core.leave_consumption (tenant_id, source_ref, allocation_id)
    WHERE source_ref IS NOT NULL AND reverses_id IS NULL;
