# Feature: HRMS Dashboard Charts & Team Data

> Spec for Item #3 (Part 2: HRMS) of the self-service & dashboard enhancement batch.
> Split from #3 (`W-121` Payroll vs `W-122` HRMS) per `.claude/skills/plan-feature/SKILL.md` size cap.
> Depends on `W-121` for `recharts` and `src/shared/ui/chartColors.js`.
> Follows `docs/target-state/features/TEMPLATE.md`.

| Field | Value |
|---|---|
| **Feature ID** | `W-122` · `HRMS-DASHBOARD` |
| **Owner** | krushna |
| **Apps touched** | `code/backend/hrms` (`dashboard`), `code/frontend/src/hrms/dashboard` |
| **Related gaps** | Manager dashboard audit (plain cards/tables, no full-day hours, no team breakdown, no leave balance bars) |
| **Status** | Draft — reviewed against the code and corrected 2026-12-01 (see "Review corrections" below). Not built |
| **Blocked by** | `W-121` (adds `recharts` and `src/shared/ui/chartColors.js`) |
| **Approved by** | *(pending)* |
| **Approved on** | — |

---

## Review corrections (2026-12-01)

| # | Was | Now |
|---|---|---|
| 1 | `absent_today`, drawn red | Nothing in the system knows a weekly off or a working hour, so every report would be "absent" on a Sunday, a holiday or at 8 am. The bucket is **`not_clocked_in_today`**, drawn amber, never called absent (§3) |
| 2 | `me.leave_balances` added to the dashboard reply | That read costs about three queries per leave type on every dashboard load. The leave bars fetch the existing `GET /v1/me/leave-balances` by themselves instead; the dashboard reply is not touched for leave (§3, §6) |
| 3 | `@Autowired(required = false)` field injection | Constructor injection, like the rest of the service. Both beans always exist (§5) |
| 4 | `target_minutes` | `fullDayMinimumHours` is the cut-off for counting a full day, not a target. The field is **`full_day_minutes`** and the ring is labelled "Full day". **Founder to confirm** this is the figure wanted on the ring (§3) |
| 5 | Leave and WFH read by new queries in `hrms` | Leave goes through the core service that already answers it; WFH has no such service, so one read is added in `hrms` (§3, §5) |
| 6 | Who may see who is away | The on-leave and WFH counts need the leave team permission; without it they are `null` (§3) |
| 7 | Terminated and suspended reports counted | Only reports whose status is ACTIVE are put in the buckets (§3) |
| 8 | Team chart linked to `/hrms/attendance-log` | That screen is HR's. The team chart has no click-through (§3) |
| 9 | WFH amber, against `W-121`'s "amber is pending" | Colours restated (§3) |
| 10 | No AI helper section | Added (§12) |

---

## Size cap

| Axis | This spec | Limit |
|---|---|---|
| Backend module (`core`, `hrms`, `payroll`, `shared`) | `hrms` (calls `core` services already on its classpath) | 1 |
| Flyway migration | none | 1 |
| Externally testable behaviour | `GET /api/v1/hrms/dashboard` returns `full_day_minutes` and the team's today counts; `/hrms/dashboard` renders 4 KPI tiles, 6 charts, and the detail tables below | 1 |
| Frontend area | `hrms/dashboard` | 1 |

---

## 1. Problem

| # | Today | Evidence |
|---|---|---|
| 1 | `/hrms/dashboard` renders two plain grids of cards/tables (`meCards`, `teamCards`) with no charts. | `code/frontend/src/hrms/dashboard/HrmsDashboardPage.jsx:77-110` |
| 2 | `me.today` returns `worked_minutes` with nothing to measure it against, so a progress ring cannot be drawn honestly. | `code/backend/hrms/src/main/java/com/infinevo/hrms/dashboard/HrmsDashboardResponse.java:36-39`, `AttendancePreference.java:43-44` |
| 3 | `team.reports` only returns `reports` and `clocked_in_today`; it does not say who is on leave or working from home. | `HrmsDashboardResponse.java:119-125`, `HrmsDashboardServiceImpl.java:240-254` |
| 4 | The dashboard shows no leave balance. | `HrmsDashboardResponse.java:28-32` |

---

## 2. Scope

**In scope**

- Extend `GET /api/v1/hrms/dashboard` with:
  1. `me.today.full_day_minutes`: `AttendancePreferenceService.current().fullDayMinimumHours() * 60`.
  2. `team.reports.active_reports`, `wfh_today`, `on_leave_today`, `not_clocked_in_today`, beside the existing `reports` and `clocked_in_today`.
- Re-structure `/hrms/dashboard`: **4 KPI tiles at top** → **charts in the middle** → **detail tables at the bottom**.
- The 6 requested charts, using `recharts` and `chartColors(token)` from `W-121`:
  1. **Today's hours ring** (`worked_minutes` against `full_day_minutes`).
  2. **Tasks donut** (`TODO`, `IN_PROGRESS`, `IN_REVIEW`, with `overdue` in red).
  3. **Timesheet week bars** (`this_week.hours` vs `last_week.hours`).
  4. **Project progress bars** (`progress` % per project, coloured by `end_date` against `as_of`).
  5. **Team today** (clocked in, working from home, on leave, not clocked in).
  6. **Leave balance bars** (used vs remaining per current leave type), fed by the existing `GET /v1/me/leave-balances`.
- Click-throughs only to screens the same block already links to today: `/hrms/attendance`, `/hrms/my-work`, `/hrms/timesheets/week/:weekStart`, and `/me/leave` for the leave bars.

**Out of scope**

- New tables or migrations.
- Any change in `core` (leave, WFH, holidays).
- An "absent" figure. It needs a weekly-off and working-hours rule that does not exist yet; its own ticket.
- Leave balances inside the dashboard reply.
- Payroll dashboard charts (`W-121`).

---

## 3. Decisions

| Point | Choice | Why |
|---|---|---|
| What the hours ring measures | `full_day_minutes` = `AttendancePreferenceService.current().fullDayMinimumHours() * 60` (default `9.00` → `540`). The ring is labelled "Full day: 9 h", not "Target". **Founder to confirm** | It is the cut-off above which a day counts as a full day, set at `/hrms/attendance-settings`, next to `halfDayMinimumHours` (`AttendancePreference.java:43-47`, `AttendancePreferenceResponse.java:18-30`). No daily target exists in the system; calling this one a target would be inventing a rule |
| Team buckets | Over the caller's direct reports whose status is **ACTIVE** (`active_reports`), each person lands in exactly one bucket, in this order: (1) has a clock session today → `clocked_in_today`; (2) else has an approved WFH request covering today → `wfh_today`; (3) else has an approved leave covering today → `on_leave_today`; (4) else → `not_clocked_in_today`. The four add up to `active_reports` | One person, one bucket. A terminated or suspended employee whose reporting line is still open (`ReportingLineRepository.java:48-58`) is not shown as missing |
| No "absent" | The fourth bucket is called **Not clocked in** and drawn amber. No red, no "absent" | Core can say whether a date is a holiday (`HolidayQueryService.isHoliday`) but nothing knows a person's weekly off or when their day starts; the only weekend rule is a fixed Saturday/Sunday test inside the leave calculator (`WorkingDayCalculator.java:96`). "Not clocked in" is true at 8 am and on a Sunday; "absent" is not |
| Half days | Not split. A person on a half-day leave or WFH who has clocked in is "clocked in"; one who has not is "on leave" or "WFH" for the day | Both tables carry `is_half_day` (`LeaveRequest.java:56-60`, `WfhRequest.java:53-57`); a per-half view is more than a count needs |
| Who may see who is away | `wfh_today` and `on_leave_today` are filled only when the caller holds `core.leave.read_team` or `core.leave.read`. Otherwise both are `null`, those people count in `not_clocked_in_today`, and the chart shows two segments | The Leave screens and the AI helper's team answers use the same rule (`W-114.19`). There is no team-read action for WFH (`core.wfh.manage` is HR's), so the leave one is used for both |
| How leave and WFH are read | Leave: `LeaveRequestService.searchRequestsForEmployees(tenantId, ids, APPROVED, today, today, pageable)`, the core service the helper's team tool already uses (`LeaveRequestService.java:42-48`, `TeamAiToolProvider.java:279-281`). WFH: no core service lists approved requests for several employees (`WfhRequestService.java:8-26`), so one JPQL read on the `WfhRequest` entity is added to `DashboardQueryRepository`, in the same style as its joins on `Employee` (`DashboardQueryRepository.java:301`) | Use what core offers; add the smallest read where it offers nothing. `hrms` → `core` is the allowed direction. Adding a method to `core` would put a second module in this ticket |
| Leave balance bars | The chart component calls the existing `GET /v1/me/leave-balances` (`core/leave/leaveBalanceService.js`) on its own, only when `useCan('core.leave.read_own')`, with its own loading and error state. It draws `consumedDays` and `remainingDays` per type and leaves out rows marked `expired` (`LeaveBalanceResponse.java:14-29`). The dashboard reply carries no leave data | `getBalancesForEmployee` runs about three queries per leave type (`LeaveBalanceServiceImpl.java:54-66, 87-126`). Inside the dashboard reply everyone would pay that on every load; as its own call only the chart pays it, and a failure hides one chart instead of the page |
| Colours | From `chartColors(token)` (`W-121`). Team today: clocked in green, WFH blue, on leave slate, not clocked in amber. Projects: red if `end_date < as_of` and `progress < 100`; amber if `end_date` is within 7 days of `as_of` and `progress < 100`; green otherwise. Tasks: overdue red | Green done, amber pending, red overdue, blue information: the meanings `W-121` fixed. "Not clocked in" is pending, not a failure |
| Click-throughs | Hours ring → `/hrms/attendance`; tasks donut and own project bars → `/hrms/my-work`; timesheet bars → `/hrms/timesheets/week/:weekStart`; leave bars → `/me/leave`; managed project bars → `/hrms/projects/:id`, as `ManagedProjectsCard` does today. **Team today has no click-through** | Each target is one today's cards already link to under the same action (`MyProjectsCard.jsx:16`, `ManagedProjectsCard.jsx:13`). `/hrms/attendance-log` needs `core.attendance.read`, an HR action a manager may not hold (`HrmsNavigation.java:25-32, 61-68`) |
| Backward-compatible JSON | Every existing field stays (`today.worked_minutes`, `reports.reports`, `reports.clocked_in_today`, …); fields are only added | `HrmsDashboardServiceTest`, `HrmsDashboardIT` and `HrmsDashboardPage.test.jsx` stay valid |
| Null-block hiding | A `null` block (`me.today`, `me.tasks`, `me.timesheets`, `me.projects`, `team.reports`, `team.projects`) hides its chart and tile | `HrmsDashboardPage.jsx:19-20` |

---

## 4. Flow

```
[User opens /hrms/dashboard]
   --> GET /api/v1/hrms/dashboard
         --> HrmsDashboardServiceImpl.forCaller():
               - me.today: clockService.today() + attendance preference -> full_day_minutes
               - me.timesheets / me.projects / me.tasks (unchanged)
               - team.reports: direct reports, ACTIVE only
                     clocked in -> WFH -> on leave -> not clocked in
                     (WFH and leave counts only with core.leave.read_team / core.leave.read)
   --> HrmsDashboardPage renders:
         1. 4 KPI tiles (Today's hours, Open / overdue tasks, This week's timesheet,
            Active projects, or Team clocked in for a manager)
         2. Charts:
              [My day & work] Hours ring | Tasks donut | Timesheet bars | Project bars | Leave bars
                              (Leave bars: own GET /v1/me/leave-balances, if core.leave.read_own)
              [Team]          Team today | Managed project bars
         3. Detail tables: the existing cards, unchanged
```

---

## 5. Backend changes

Paths are under `code/backend/hrms/src/main/java/com/infinevo/hrms/dashboard/`.

| Layer | File | Change |
|---|---|---|
| DTO | `HrmsDashboardResponse.java` | Add `int fullDayMinutes` (`full_day_minutes`) to `Today`. Add to `Reports`: `int activeReports` (`active_reports`), `Integer wfhToday` (`wfh_today`), `Integer onLeaveToday` (`on_leave_today`), `int notClockedInToday` (`not_clocked_in_today`). The two `Integer`s are `null` without the leave permission |
| Repository | `DashboardQueryRepository.java` | `clockedInEmployeeIds(tenantId, reportIds, today)` in place of the count (the count is its size); `activeEmployeeIds(tenantId, reportIds)` (status ACTIVE); `approvedWfhEmployeeIds(tenantId, reportIds, today)`, JPQL on `WfhRequest` (`APPROVED`, `fromDate <= today <= toDate`). Every query binds `tenantId` |
| ServiceImpl | `HrmsDashboardServiceImpl.java` | **Constructor injection** of `AttendancePreferenceService` and `LeaveRequestService`, like its other collaborators (`:72-95`). `today()` fills `full_day_minutes`. `reports(...)` builds the buckets of §3, using the `today` it is already given from the tenant clock (`:114`) |

The record constructors are called only inside the service (4 places: `:120, 146, 243, 253`), so the added fields touch no other class. `HrmsDashboardServiceTest` passes the two new collaborators as mocks.

**API contract**

| Method | Path | Request | Response | Auth |
|---|---|---|---|---|
| `GET` | `/api/v1/hrms/dashboard` | — | `200`: `HrmsDashboardResponse`, added fields only | Existing checks; the two away counts also need `core.leave.read_team` or `core.leave.read` |

---

## 6. Frontend changes

Paths are under `code/frontend/src/hrms/dashboard/`.

| File | Change |
|---|---|
| `HrmsKpiRow.jsx` (new) | 4 tiles (`Today's hours`, `Open tasks` with the overdue count, `This week's timesheet`, `Active projects`, or `Team clocked in` for a manager) |
| `HrmsChartsSection.jsx` (new) | `TodayHoursRing`, `TasksDonutChart`, `TimesheetWeekBars`, `ProjectProgressBars` (for `me.projects` and `team.projects`), `TeamTodayChart` (when `team.reports` is non-null; two segments when the away counts are `null`), each with the click-through of §3 |
| `LeaveBalanceBars.jsx` (new) | Fetches `leaveBalanceService` when `useCan('core.leave.read_own')`; own loading, empty and error states; leaves out `expired` rows |
| `HrmsDashboardPage.jsx` | `HrmsKpiRow` → `HrmsChartsSection` (+ `LeaveBalanceBars`) → the existing cards, keeping `null`-block hiding and `As of {data.as_of}` |
| `dashboardFixture.js` | `managerReply()` and `employeeReply()` gain `full_day_minutes: 540` and the team counts; one manager fixture with the away counts `null` |

**Routes added**

None.

---

## 7. Database changes

> Flyway only. Never `ddl-auto`. See `CONVENTIONS.md` rule 4.

None. Creates no table and requires no Flyway migration.

**Standing rules impact**

- Every new query in `DashboardQueryRepository` binds `tenant_id`.
- `fullDayMinimumHours` is a `BigDecimal`; the minutes are worked out with `BigDecimal` and rounded `HALF_UP` to a whole minute.
- `hrms` already depends on `core`; nothing in `core` changes.

---

## 8. Tests

| Type | File | Covers |
|---|---|---|
| Unit (BE) | `code/backend/hrms/src/test/java/com/infinevo/hrms/dashboard/HrmsDashboardServiceTest.java` | `full_day_minutes` follows the preference; the buckets add up to `active_reports`; a person clocked in and on half-day leave counts once, as clocked in; a terminated report is in no bucket; without the leave permission the away counts are `null` and those people are "not clocked in" |
| Integration (BE) | `code/backend/hrms/src/test/java/com/infinevo/hrms/dashboard/HrmsDashboardIT.java` | Real PostgreSQL + RLS: the reply carries `full_day_minutes` and the team counts; another tenant's leave and WFH rows are not counted |
| Unit (FE) | `HrmsChartsSection.test.jsx`, `LeaveBalanceBars.test.jsx` (new), `HrmsDashboardPage.test.jsx` | Charts for `employeeReply()`; Team today added for `managerReply()`; two segments when the away counts are `null`; charts hidden for `null` blocks; overdue project bar uses the danger token; no leave call without `core.leave.read_own`; a failed leave call hides only that chart; clicks go to the routes of §3 |

---

## 9. Verification

```bash
# run from the repository root
mvn -f code/backend/pom.xml -pl hrms test -Dtest=HrmsDashboardServiceTest
mvn -f code/backend/pom.xml -pl hrms verify -Dit.test=HrmsDashboardIT

cd code/frontend
npx vitest run src/hrms/dashboard
npm run lint
npm run build
```

| Check | Expected | Result |
|---|---|---|
| `/hrms/dashboard` as employee | 4 tiles, hours ring ("Full day: 9 h"), tasks donut, timesheet bars, project bars, leave bars, tables below; no Team section | *(pending)* |
| `/hrms/dashboard` as manager | Same, plus Team today and managed project bars | *(pending)* |
| Manager without the leave team permission | Team today shows clocked in and not clocked in only | *(pending)* |
| A Sunday, or 8 am | Team today shows "Not clocked in" in amber; the word "absent" appears nowhere | *(pending)* |
| Click a chart | Opens `/hrms/my-work`, `/hrms/attendance`, `/hrms/timesheets/week/...` or `/me/leave`; Team today does nothing | *(pending)* |

---

## 10. Risks

| Risk | Likelihood | Mitigation |
|---|---|---|
| The founder wants a different figure on the hours ring | Medium | Only the label and one line in `today()` change |
| A manager reads "Not clocked in" as "absent" | Medium | The label and the amber colour; a true absent figure is its own ticket (§2) |
| Three more queries per manager dashboard load (active ids, WFH ids, one leave search) | Low | Fixed in number, each over the manager's own reports only |
| A tenant has not saved an attendance preference | Low | `AttendancePreferenceService.current()` answers the default `9.00` hours (`AttendancePreferenceServiceImpl.java:29-35`) |

---

## 11. Rollback

Revert the feature commit(s). The added JSON fields are harmless to older screens; no database change exists.

---

## 12. AI helper

| Brings | What |
|---|---|
| Help article | `hrms-dashboard.md` in `code/backend/core/src/main/resources/help/articles/` is updated: what each tile and chart shows, that "Not clocked in" is not "absent", and that the away counts need the leave team permission |
| Read tool | None. `core.team_on_leave` (`W-114.19`) already answers who is on leave, under the same permission |
| Action behind Confirm | None. The dashboard adds no step |
