-- W-130: Earned Leave (EL) continuous worked-days accrual configuration and allocation streak state.

ALTER TABLE core.leave_policy
    ADD COLUMN min_days_worked_for_accrual INTEGER NULL,
    ADD COLUMN worked_days_source VARCHAR(24) NULL,
    ADD COLUMN accrual_count_holidays_weekends BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN timesheet_full_day_hours NUMERIC(4,2) NULL,
    ADD COLUMN timesheet_half_day_hours NUMERIC(4,2) NULL;

ALTER TABLE core.leave_allocation
    ADD COLUMN streak_days NUMERIC(6,2) NOT NULL DEFAULT 0,
    ADD COLUMN streak_evaluated_until DATE NULL;

ALTER TABLE core.leave_policy
    ADD CONSTRAINT chk_leave_policy_min_days_worked_positive
        CHECK (min_days_worked_for_accrual IS NULL OR (min_days_worked_for_accrual >= 1 AND min_days_worked_for_accrual <= 366)),
    ADD CONSTRAINT chk_leave_policy_worked_days_source_required
        CHECK (min_days_worked_for_accrual IS NULL OR worked_days_source IN ('ATTENDANCE', 'TIMESHEET', 'LEAVE_CALENDAR')),
    ADD CONSTRAINT chk_leave_policy_timesheet_hours_valid
        CHECK (
            worked_days_source IS DISTINCT FROM 'TIMESHEET'
            OR (
                timesheet_full_day_hours IS NOT NULL AND timesheet_full_day_hours > 0 AND timesheet_full_day_hours <= 24
                AND timesheet_half_day_hours IS NOT NULL AND timesheet_half_day_hours > 0 AND timesheet_half_day_hours < timesheet_full_day_hours
            )
        );
