# Feature: Earned Leave (EL) Continuous Worked-Days Accrual

| Field | Value |
|---|---|
| **Feature ID** | W-130 |
| **Owner** | krushna |
| **Apps touched** | core backend (`leave`, `timesheet`), hrms backend (`timesheet`), migration (`core`), frontend (`core/leave`) |
| **Status** | Draft |
| **Approved by** | Pending manager sign-off |
| **Depends on** | W-16.1, W-16.2, W-125.8 |
| **Build order** | New (2026-12-21) |
| **Flyway** | `V320` (core) |
| **Size** | M |

## 1. Problem

Today, `LeaveAccrualServiceImpl` only evaluates calendar months and credits a fixed `accrualUnits` per month regardless of how many days an employee actually worked (`LeaveAccrualServiceImpl.java:119-141`). For Earned Leave (EL) starting from **2027 allocations**, HR needs EL to stop granting 12 days up-front and instead credit **+1 day immediately** whenever an employee completes **20 continuous worked days** meeting the configured daily hours/attendance rules—without disturbing 2026 balances.

## 2. Scope

**In scope**
- **Leave Policy configuration (`core.leave_policy`, `V320`)**:
  - `min_days_worked_for_accrual` (`INTEGER`, nullable): UI presets `None` / `10` / `20` / `Custom` (`1–366`).
  - `worked_days_source` (`VARCHAR(24)`, nullable): `ATTENDANCE`, `TIMESHEET`, or `LEAVE_CALENDAR` (Working Days minus Leave).
  - `accrual_count_holidays_weekends` (`BOOLEAN`, default `false`): Whether weekends and public holidays count toward the worked-days streak (separate from `include_weekend` / `include_holiday` leave-deduction sandwich flags).
  - `timesheet_full_day_hours` (`NUMERIC(4,2)`, nullable): UI presets `8 hr` / `9 hr` / `Custom`.
  - `timesheet_half_day_hours` (`NUMERIC(4,2)`, nullable): UI presets `4 hr` / `5 hr` / `5.5 hr` / `Custom` (`> 0` and `< timesheet_full_day_hours`).
- **Continuous Worked-Days Streak (`core.leave_allocation`, `V320`)**:
  - `streak_days` (`NUMERIC(6,2)`, default `0`) and `streak_evaluated_until` (`DATE`, nullable).
  - Not month-wise: carries across month boundaries.
  - Reaching `streak_days >= min_days_worked_for_accrual` credits `+accrualUnits` (`+1` EL) immediately and resets `streak_days = 0`.
  - Any `0`-worked working day (leave, absent, or `< timesheet_half_day_hours`) resets `streak_days = 0`.
- **2026 Balance Protection**:
  - Policies with `min_days_worked_for_accrual != null` apply only to allocations with `yearStartDate >= 2027-01-01` (and `effectiveFrom = 2027-01-01`).
- **Frontend (`PolicyForm.jsx`, `LeaveTypes.jsx`)**:
  - Render the new policy fields under Monthly Accrual with client-side validation and a compact Policy Summary tag (`Min 20d worked`).

**Out of scope**
- Retroactive recalculation or clawback of 2026 allocations.
- Changing leave-deduction sandwich rules (`includeWeekend` / `includeHoliday`).

## 3. Database (`V320__leave_policy_worked_days_accrual.sql`)

```sql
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
```

## 4. Worked-Days & Streak Rules

1. **Per-date cap**: Every calendar date contributes at most **`1.0`** worked day (even if an employee logs e.g. 18 hours in one day).
2. **Source evaluation**:
   - **Attendance (`ATTENDANCE`)**: `PRESENT` = `1.0`, `HALF_DAY` = `0.5`, `ABSENT` = `0`.
   - **Timesheet (`TIMESHEET`)**: Sum approved hours on `APPROVED` project lines (non-`CANCELLED` timesheets) per `workDate` via `ApprovedTimesheetHours.approvedHoursByDate(...)`:
     - `hours >= timesheetFullDayHours` → `1.0`
     - `hours >= timesheetHalfDayHours` → `0.5`
     - `hours < timesheetHalfDayHours` → `0`
   - **Working Days minus Leave (`LEAVE_CALENDAR`)**: Weekdays start at `1.0`, minus **every** approved leave, paid or unpaid (`1.0`, or `0.5` for a half-day leave). Founder 2026-12-22: any leave is not worked.
   - A **draft** or missing timesheet is not worked (`0`); only `APPROVED` hours count.
3. **Half-day (`0.5`)**: Continues the streak (`streakDays += 0.5`) without resetting it.
4. **Weekends & Public Holidays**:
   - If `accrualCountHolidaysWeekends = true`: Weekends and tenant/location holidays merge at `1.0` (`max`, no double-counting if worked).
   - If `accrualCountHolidaysWeekends = false`: Weekends and holidays are **neutral** when `worked == 0` (neither add to nor break the streak); if the employee worked on a weekend/holiday, it adds `1.0` (or `0.5`).
5. **Streak break**: On any working day (within `[joinDate .. terminationDate]`) with `worked == 0`, `streakDays` resets to `0`.
6. **Credit & reset**: As soon as `streakDays >= minDaysWorkedForAccrual`, add `accrualUnits` (`+1`) to `accruedDays`, set `lastAccruedOn = evalEnd`, and reset `streakDays = 0`.
7. **7-day judge window** (founder 2026-12-22): a day is judged only once it is **7 days old** (`evalEnd <= today - 7`). Drafts submitted, timesheets approved, clock sessions closed, leave approved and attendance fixed inside those 7 days all count. Whatever is still draft, pending or open after 7 days counts as `0`. Later changes are not re-counted. So a credit lands up to 7 days after the 20th worked day.
8. **Year close**: the nightly job first finishes every leave year that has just ended through its last day, with no window (still pending = `0`), and only then runs the year-end reset, so carry-forward includes the final credit (`LeaveAccrualService.closeEndedStreakYears`).
9. **Switch from plain monthly**: plain monthly credits the whole month of `lastAccruedOn`, so the streak starts on the 1st of the next month (or `effectiveFrom`, if later).
10. **Switch off, or back on**: when the streak is switched off, plain monthly starts with the month after the last day the streak judged. When it is switched back on after plain monthly has paid, the streak starts from `0` on the 1st of the month after the last paid month.

## 5. API & Backend Components

- `WorkedDaysSource` enum (`ATTENDANCE`, `TIMESHEET`, `LEAVE_CALENDAR` with `@JsonValue` `"attendance"`, `"timesheet"`, `"leaveCalendar"`).
- `LeavePolicy`, `LeavePolicyRequest`, `LeavePolicyResponse`, `LeaveTypeServiceImpl`: add and validate the 5 new policy fields (`minDaysWorkedForAccrual != null` requires `accrualEnabled == true`, `accrualFrequency == MONTHLY`, and `workedDaysSource != null`).
- `ApprovedTimesheetHours.approvedHoursByDate(...)` default method in `core`, implemented in `HrmsApprovedTimesheetHours` (`hrms`).
- `AccrualWorkedDaysService` (`core/leave`): builds `Map<LocalDate, BigDecimal>` and neutral holiday/weekend set for `[evalStart .. evalEnd]`.
- `LeaveAccrualServiceImpl`: walks `[evalStart .. evalEnd]` (`max(yearStartDate, joinDate, streakEvaluatedUntil + 1)` to `min(asOf, yearEndDate, terminationDate, today - 7)`; `today - 1` once the year is over), updates `streakDays`, `streakEvaluatedUntil`, `accruedDays`, and `lastAccruedOn`.

## 6. Frontend (`PolicyForm.jsx`, `leavePolicyUtils.js`, `LeaveTypes.jsx`)

- Under **Monthly Accrual** in `PolicyForm.jsx`:
  - **Minimum Days Worked**: `Radio.Group` (`None`, `10`, `20`, `Custom`) + `InputNumber` (`1..366`).
  - When `minDaysMode !== 'none'`:
    - **Worked Days Source**: `Select` (`Attendance`, `Approved Timesheet`, `Working Days minus Leave`).
    - **Count Holidays & Weekends**: `Switch`.
    - When `workedDaysSource === 'timesheet'`:
      - **1 Day Hours**: `Radio.Group` (`8 hr`, `9 hr`, `Custom`) + `InputNumber`.
      - **Half Day Hours**: `Radio.Group` (`4 hr`, `5 hr`, `5.5 hr`, `Custom`) + `InputNumber` (validated `< 1 Day Hours`).
- In `LeaveTypes.jsx`: display `Min <N>d worked` tag in the `Policy Summary` column.

## 7. Verification & Acceptance Criteria

- **Unit / Integration Tests**:
  - `AccrualWorkedDaysServiceTest` (Attendance, Timesheet full/half/short hours, Leave Calendar minus any approved leave, Holidays/Weekends `ON` vs `OFF`, 18-hour single-day cap = `1.0`).
  - `LeaveAccrualServiceImplTest` (20-day streak credits `+1` & resets to `0`; day-20 absence resets `19` → `0`; cross-month streak; neutral weekends; idempotency via `streakEvaluatedUntil`; 2026 allocations skipped).
  - `HrmsApprovedTimesheetHoursTest` (`approvedHoursByDate` sums per date for `APPROVED` lines only).
  - `PolicyForm.test.jsx` & `LeaveTypes.test.jsx` (`10`/`20`/`Custom`, `8`/`9`/`Custom`, `4`/`5`/`5.5`/`Custom`, `half < full` validation, summary tag).
- **Checks**: `mvn test` (`core`, `hrms`), `npx vitest run src/core/leave/`, `npm run lint`, `npm run build`.
