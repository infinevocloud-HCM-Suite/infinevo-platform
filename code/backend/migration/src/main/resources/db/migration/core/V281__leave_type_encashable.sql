-- Migration: V281__leave_type_encashable.sql
-- Description: W-90.1 - a leave type can be marked "can be encashed on exit". Full and final
-- settlement drafts leave encashment only for the flagged types. Off by default, so no existing
-- leave type changes behaviour. The tenant RLS policy on core.leave_type already covers the column.

ALTER TABLE core.leave_type ADD COLUMN is_encashable BOOLEAN NOT NULL DEFAULT false;
