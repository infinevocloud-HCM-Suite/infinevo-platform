# Feature: HRMS Dashboard Charts & Team/Leave Data

> Spec for Item #3 (Part 2: HRMS) of the self-service & dashboard enhancement batch.
> Split from #3 (`W-121` Payroll vs `W-122` HRMS) per `.claude/skills/plan-feature/SKILL.md` size cap.
> Depends on `W-121` for `recharts` and `src/shared/ui/chartColors.js`.
> Follows `docs/target-state/features/TEMPLATE.md`.

| Field | Value |
|---|---|
| **Feature ID** | `W-122` · `HRMS-DASHBOARD` |
| **Owner** | krushna |
| **Apps touched** | `code/backend/hrms` (`dashboard`), `code/frontend/src/hrms/dashboard` |
| **Related gaps** | Manager dashboard audit (plain cards/tables, missing target hours, team attendance breakdown, leave balance bars) |
| **Status** | Draft *(pending manager / founder approval before coding — `CONVENTIONS.md` rule 1)* |
| **Blocked by** | `W-121` (adds `recharts` and `src/shared/ui/chartColors.js`) |
| **Approved by** | *(pending)* |
| **Approved on** | — |

---

## Size cap

| Axis | This spec | Limit |
|---|---|---|
| Backend module (`core`, `hrms`, `payroll`, `shared`) | `hrms` (reads `core` services/repos already on `hrms` classpath) | 1 |
| Flyway migration | none | 1 |
| Externally testable behaviour | `GET /api/v1/hrms/dashboard` returns `target_minutes`, `me.leave_balances`, and `team.reports` attendance counts; `/hrms/dashboard` renders 4 top KPI tiles, 6 interactive charts, and detail tables below | 1 |
| Frontend area | `hrms/dashboard` | 1 |

---

## 1. Problem

| # | Today | Evidence |
|---|---|---|
| 1 | `/hrms/dashboard` renders two plain grids of cards/tables (`meCards`, `teamCards`) with no charts. | `code/frontend/src/hrms/dashboard/HrmsDashboardPage.jsx:77-110` |
| 2 | `me.today` returns `worked_minutes` without the day's target minutes, so a worked-vs-target progress ring cannot be drawn honestly. | `code/backend/hrms/src/main/java/com/infinevo/hrms/dashboard/HrmsDashboardResponse.java:36-39`, `AttendancePreference.java:43-44` |
| 3 | `team.reports` only returns `reports` and `clocked_in_today`; it lacks `on_leave_today`, `wfh_today`, and `absent_today`. | `HrmsDashboardResponse.java:119-125`, `HrmsDashboardServiceImpl.java:240-254` |
| 4 | `HrmsDashboardResponse.Me` includes `today`, `timesheets`, `projects`, `tasks`, but no `leave_balances`. | `HrmsDashboardResponse.java:28-32` |

---

## 2. Scope

**In scope**

- Extend `GET /api/v1/hrms/dashboard` (`HrmsDashboardResponse` & `HrmsDashboardServiceImpl`) to return:
  1. `me.today.target_minutes`: derived from `AttendancePreferenceService.current().fullDayMinimumHours() * 60` (`AttendancePreference.java:43-44`).
  2. `me.leave_balances`: active leave balances (`used_days`, `pending_days`, `remaining_days`, `available_days`, `leave_type_name`, `leave_type_code`) from `LeaveBalanceService.getBalancesForEmployee(tenantId, employeeId, today)`, gated by `core.leave.read_own` (`null` when unpermitted).
  3. `team.reports`: add `present_today`, `on_leave_today`, `wfh_today`, `absent_today` over `reportIds` for `today` (mutually exclusive buckets summing to `reports`).
- Re-structure `/hrms/dashboard` (`HrmsDashboardPage.jsx`) to follow the shared layout: **4 big KPI tiles at top** → **Charts in the middle** → **Detail tables at the bottom**.
- Add all **6 requested charts** using `recharts` + `CHART_COLORS` (`W-121`):
  1. **Today's hours ring** (`worked_minutes` vs `target_minutes`).
  2. **Tasks donut** (`TODO`, `IN_PROGRESS`, `IN_REVIEW`, with `overdue` highlighted in red).
  3. **Timesheet week bars** (`this_week.hours` vs `last_week.hours`).
  4. **Project progress bars** (`progress` % per project, coloured green/amber/red by `end_date` vs `as_of`).
  5. **Team attendance today** (`present_today` green, `wfh_today` amber, `on_leave_today` blue, `absent_today` red — visible when `team.reports` is present).
  6. **Leave balance bars** (`used_days` vs `remaining_days` per active leave type — visible when `me.leave_balances` is present).
- Clickable chart shortcuts to `/hrms/attendance`, `/hrms/my-work`, `/hrms/timesheets/week/:weekStart`, `/hrms/projects/:id`, `/hrms/attendance-log`, and `/me/leave`.

**Out of scope**

- Creating new tables or Flyway migrations.
- Modifying `core` leave or WFH business logic.
- Payroll dashboard charts (`W-121`).

---

## 3. Decisions

| Point | Choice | Why |
|---|---|---|
| Source of `target_minutes` | Read `AttendancePreferenceService.current().fullDayMinimumHours()` (`AttendancePreference.java:43-44`, default `9.00` = `540` min) and multiply by `60` | Tenant-configurable today in `/hrms/attendance-settings` without needing a new column or migration |
| Team attendance mutual exclusivity | Classify each direct report in `reportIds` on `today` in priority order: (1) clocked in today (`countClockedIn` / distinct employee IDs) → `present_today`, (2) else approved `WfhRequest` covering `today` → `wfh_today`, (3) else approved `LeaveRequest` covering `today` → `on_leave_today`, (4) else `absent_today`. Sum always equals `reports` | Avoids double-counting an employee who clocked in on a half-day leave/WFH |
| Leave balances permission gating | Populate `me.leave_balances` (excluding `expired` balances) only when `employeeId != null && permissionService.holds("core.leave.read_own")`; otherwise `null` | Preserves `HrmsDashboardResponse` rule (`HrmsDashboardResponse.java:17-20`): unpermitted blocks are `null`, never `403` |
| Project due-date colour rule | Red (`CHART_COLORS.danger`) if `end_date < as_of` and `progress < 100`; Amber (`CHART_COLORS.warning`) if `end_date` within 7 days of `as_of` and `progress < 100`; Green (`CHART_COLORS.positive`) otherwise | Matches `"One colour meaning everywhere"` |
| Backward-compatible JSON | Keep every existing field in `HrmsDashboardResponse` (`today.worked_minutes`, `reports.reports`, `reports.clocked_in_today`, etc.) unchanged; only add new fields | Existing `HrmsDashboardServiceTest`, `HrmsDashboardIT`, and `HrmsDashboardPage.test.jsx` remain compatible |
| Null-block hiding | If a block (`me.today`, `me.tasks`, `me.timesheets`, `me.projects`, `me.leave_balances`, `team.reports`, `team.projects`) is `null`, hide its chart/tile cleanly | Matches `HrmsDashboardPage.jsx:19-20` (`a null block hides its card`) |

---

## 4. Flow

```
[User opens /hrms/dashboard]
   --> GET /api/v1/hrms/dashboard
         --> HrmsDashboardServiceImpl.forCaller():
               - me.today: clockService.today() + AttendancePreferenceService.current() -> target_minutes
               - me.leave_balances: LeaveBalanceService.getBalancesForEmployee(...) [if core.leave.read_own]
               - me.timesheets / me.projects / me.tasks (unchanged)
               - team.reports: directReportIds -> classify present / WFH / leave / absent
   --> HrmsDashboardPage renders:
         1. Top 4 KPI Tiles (Today Hours, Open/Overdue Tasks, This Week Sheet, Projects or Team Attendance)
         2. Middle Charts:
              [My Day & Work] Today's Hours Ring | Tasks Donut | Timesheet Week Bars | Project Progress Bars | Leave Balance Bars
              [Team]          Team Attendance Today | Managed Project Progress Bars
         3. Bottom Detail Tables:
              Existing MyTasksCard / MyProjectsCard / TimesheetsCard / ManagedProjectsCard / ApprovalsCard / ReportsCard tables
```

---

## 5. Backend changes

Paths are under `code/backend/hrms/src/main/java/com/infinevo/hrms/dashboard/`.

| Layer | File | Change |
|---|---|---|
| DTO | `HrmsDashboardResponse.java` | Add `int targetMinutes` (`@JsonProperty("target_minutes")`) to `Today`; add `List<LeaveBalanceItem> leaveBalances` (`@JsonProperty("leave_balances")`) to `Me` with `LeaveBalanceItem` record (`leave_type_id`, `leave_type_name`, `leave_type_code`, `used_days`, `pending_days`, `remaining_days`, `available_days`); add `present_today`, `on_leave_today`, `wfh_today`, `absent_today` to `Reports` |
| Repository | `DashboardQueryRepository.java` | Replace/supplement `countClockedIn` with `clockedInEmployeeIds(tenantId, reportIds, today)` (single query); add `approvedLeaveEmployeeIds(tenantId, reportIds, today)` over `core.leave_request` (`APPROVED`, `fromDate <= today <= toDate`) and `approvedWfhEmployeeIds(tenantId, reportIds, today)` over `core.wfh_request` (`APPROVED`, `fromDate <= today <= toDate`) |
| ServiceImpl | `HrmsDashboardServiceImpl.java` | Inject `@Autowired(required = false)` `AttendancePreferenceService` and `LeaveBalanceService` (preserving existing constructor for unit tests). Populate `target_minutes` (default `540` if preference bean absent), `me.leave_balances` (active balances, BigDecimal scale 2), and `team.reports` attendance counts |

**API contract**

| Method | Path | Request | Response | Auth |
|---|---|---|---|---|
| `GET` | `/api/v1/hrms/dashboard` | — | `200`: `HrmsDashboardResponse` (additive fields only) | Existing HRMS dashboard action checks |

---

## 6. Frontend changes

Paths are under `code/frontend/src/hrms/dashboard/`.

| File | Change |
|---|---|
| `HrmsKpiRow.jsx` (new) | 4 top KPI tiles (`Today's Hours`, `Open Tasks` + overdue count, `This Week Timesheet`, `Active Projects` or `Team Present Today` for managers) |
| `HrmsChartsSection.jsx` (new) | Renders `TodayHoursRing`, `TasksDonutChart`, `TimesheetWeekBars`, `ProjectProgressBars` (for `me.projects` and `team.projects`, coloured by `end_date` vs `as_of`), `LeaveBalanceBars` (when `me.leave_balances` non-null), and `TeamAttendanceChart` (under Team section when `team.reports` non-null), each with `onClick` `useNavigate()` shortcuts using `CHART_COLORS` (`W-121`) |
| `HrmsDashboardPage.jsx` | Render `HrmsKpiRow` → `HrmsChartsSection` → existing detail cards/tables at bottom (`TodayCard`, `TimesheetsCard`, `MyProjectsCard`, `MyTasksCard`, `ManagedProjectsCard`, `ApprovalsCard`, `ReportsCard`), preserving `null`-block hiding and `As of {data.as_of}` |
| `dashboardFixture.js` | Update `managerReply()` and `employeeReply()` with `target_minutes: 540`, `leave_balances`, and `present_today` / `on_leave_today` / `wfh_today` / `absent_today` |

**Routes added**

None.

---

## 7. Database changes

> Flyway only. Never `ddl-auto`. See `CONVENTIONS.md` rule 4.

None. Creates no table and requires no Flyway migration.

**Standing rules impact**

- Creates no table; all new queries in `DashboardQueryRepository` bind `tenant_id`.
- `leave_balances` day values and `fullDayMinimumHours` use `BigDecimal` (`scale = 2, RoundingMode.HALF_UP`).
- `hrms` already depends on `core`; no reverse dependency (`core` → `hrms`) introduced.

---

## 8. Tests

| Type | File | Covers |
|---|---|---|
| Unit (BE) | `code/backend/hrms/src/test/java/com/infinevo/hrms/dashboard/HrmsDashboardServiceTest.java` | `target_minutes` reflects `AttendancePreference.fullDayMinimumHours`; `leave_balances` populated only with `core.leave.read_own` and excludes expired types; `team.reports` classifies present/WFH/leave/absent without double-counting and sums to `reports` |
| Integration (BE) | `code/backend/hrms/src/test/java/com/infinevo/hrms/dashboard/HrmsDashboardIT.java` | Real PostgreSQL + RLS: verifies `GET /api/v1/hrms/dashboard` JSON includes `target_minutes`, `leave_balances`, and `team.reports` attendance counts |
| Unit (FE) | `code/frontend/src/hrms/dashboard/HrmsChartsSection.test.jsx` (new) & `HrmsDashboardPage.test.jsx` | Renders all `me` charts for `employeeReply()` and adds Team Attendance chart for `managerReply()`; hides charts for `null` blocks; overdue project bar uses red token; click handlers navigate to expected routes |

---

## 9. Verification

```bash
# Backend unit & integration tests (hrms)
mvn -f infinevo-platform/code/backend/pom.xml -pl hrms test -Dtest=HrmsDashboardServiceTest
mvn -f infinevo-platform/code/backend/pom.xml -pl hrms verify -Dit.test=HrmsDashboardIT

# Frontend tests, lint, and build
cd infinevo-platform/code/frontend
npx vitest run src/hrms/dashboard
npm run lint
npm run build
```

| Check | Expected | Result |
|---|---|---|
| `/hrms/dashboard` as employee | Top 4 tiles, `Today's hours ring` (`worked / target`), `Tasks donut`, `Timesheet week bars`, `Project progress bars`, `Leave balance bars`, detail tables at bottom; Team section hidden | *(pending)* |
| `/hrms/dashboard` as manager | Same + `Team attendance today` chart and `Managed project progress bars` | *(pending)* |
| Click chart bar/slice | Opens `/hrms/my-work`, `/hrms/attendance`, `/hrms/timesheets/week/...`, or `/me/leave` | *(pending)* |

---

## 10. Risks

| Risk | Likelihood | Mitigation |
|---|---|---|
| Direct report has both a clock-in session and an approved half-day leave/WFH on `today` | Medium | Explicit priority order (`clocked_in` > `WFH` > `leave` > `absent`) guarantees `present + wfh + on_leave + absent === reports` |
| Tenant has not configured `AttendancePreference` yet | Low | `AttendancePreferenceService.current()` returns default `9.00` hours (`540` min); fallback `540` if null |

---

## 11. Rollback

Revert the feature commit(s). Additive JSON fields in `HrmsDashboardResponse` are safe; no database migrations or schema changes exist.
