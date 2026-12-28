-- Migration: V293__timesheet_day_entry_allow_zero_hours.sql
-- Description: Allow 0.00 hours on hrms.timesheet_day_entry when the description indicates leave or holiday (enforced by TimesheetRules).

ALTER TABLE hrms.timesheet_day_entry
    DROP CONSTRAINT timesheet_day_entry_hours_check,
    ADD CONSTRAINT timesheet_day_entry_hours_check CHECK (hours >= 0 AND hours <= 24);
