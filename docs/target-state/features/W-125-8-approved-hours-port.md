# Feature: Approved timesheet hours, readable by payroll

| Field | Value |
|---|---|
| **Feature ID** | W-125.8 |
| **Owner** | |
| **Apps touched** | core backend (port interface), hrms backend (implementation) |
| **Status** | Ready |
| **Approved by** | Founder, in chat 2026-12-05 |
| **Depends on** | — |
| **Build order** | Not in `docs/target-state/09-build-order.md`; W-125 is new (founder, 2026-12-05) |
| **Size** | S |

## Founder decisions (2026-12-05)

| Question | Decision |
|---|---|
| How a consultant is paid | A bill comes from a fixed fee **or from approved timesheet hours × the payee's rate** |
| Does a consultant keep timesheets | Yes: a consultant keeps a person record, a login and timesheets |
| Who owns timesheets | `hrms`. Payroll may not reference `hrms`, so it reads hours through a `core` port |

## 1. Problem

Payroll needs the approved hours a consultant worked in a period, so W-125.9 can bill them. Timesheets live in `hrms` (`hrms.timesheet_day_entry`, `code/backend/migration/src/main/resources/db/migration/hrms/V144__timesheet_day_entry.sql:8-19`), and payroll may reference only `core`. Today nothing outside `hrms` can read timesheet hours.

The ticket brief names `TimesheetUsageImpl` as the pattern. That class implements an interface that lives **in hrms**, not core (`code/backend/hrms/src/main/java/com/infinevo/hrms/project/TimesheetUsage.java:12`; `code/backend/hrms/src/main/java/com/infinevo/hrms/timesheet/TimesheetUsageImpl.java:10`), so it only bridges two hrms packages. The pattern that crosses modules is `ExitFacts`: a port in core (`code/backend/core/src/main/java/com/infinevo/core/exit/ExitFacts.java:7-15`), implemented in hrms (`code/backend/hrms/src/main/java/com/infinevo/hrms/exit/HrmsExitFacts.java:18-50`), read by payroll as an optional bean (`code/backend/payroll/src/main/java/com/infinevo/payroll/settlement/SettlementServiceImpl.java:164-173`). This part copies `ExitFacts`, and keeps `TimesheetUsageImpl`'s shape (package-local repositories, a small `@Component`).

## 2. Scope

**In scope**

| # | What |
|---|---|
| 1 | Core port `com.infinevo.core.timesheet.ApprovedTimesheetHours` with one method: `ApprovedHours approvedHours(UUID tenantId, UUID employeeId, LocalDate from, LocalDate to)` |
| 2 | Core record `ApprovedHours`: `totalHours` (`BigDecimal`, scale 2), `daysWorked` (count of dates with any approved hours), `byProject` (list of project id, project name, hours), `pendingHours` (hours on lines still `SUBMITTED`, so the bill screen can warn) |
| 3 | Hrms `HrmsApprovedTimesheetHours` (`@Component`, `@Transactional(readOnly = true)`) answers it from the day entries |
| 4 | Counted: day entries whose `work_date` is between `from` and `to` inclusive, whose project line is `APPROVED`, on a timesheet that is not `CANCELLED`. Hours are summed by date, not by week, because a Monday-to-Sunday week can straddle two months (`V141__timesheet.sql:13-14`) |
| 5 | Empty answer (zero hours, no projects) for null arguments, `from` after `to`, or an employee with no timesheets. No exception |

**Out of scope**: billing (W-125.9); any screen; any write to timesheets; hours by task.

## 3. Why approved hours are stable

Approval is per project line (`code/backend/hrms/src/main/java/com/infinevo/hrms/timesheet/TimesheetOutcomeHandler.java:96`); the week rolls up from its lines (`TimesheetRollup.java:23-37`). Only a `DRAFT` week can be edited (`TimesheetServiceImpl.java:216`) and only `REJECTED` lines can be resubmitted (`TimesheetSubmitServiceImpl.java:104-119`). So an approved line's hours do not change after approval, and a bill made from them stays true.

## 4. Backend changes

| Module | File | Change |
|---|---|---|
| core | `core/timesheet/ApprovedTimesheetHours.java` (new package) | The port. Javadoc says, as `ExitFacts` does, that with no implementation (payroll-only build) callers treat it as absent |
| core | `core/timesheet/ApprovedHours.java` | Record; `ProjectHours(UUID projectId, String projectName, BigDecimal hours)` nested |
| hrms | `hrms/timesheet/HrmsApprovedTimesheetHours.java` | Implementation. Public class, like `HrmsExitFacts.java:19` |
| hrms | `hrms/timesheet/TimesheetDayEntryRepository.java` | New JPQL finder: sum of `d.hours` grouped by `d.workDate` and `pe.projectId`, joining `d.taskEntry.projectEntry.timesheet` (fields at `TimesheetTaskEntry.java:24-25`, `TimesheetDayEntry.java:24-31`), every join and the root filtered by `tenantId` (DEBT-022), as `DashboardQueryRepository.java:93-99` already does for weekly totals |
| hrms | same | A second sum for `SUBMITTED` lines (pending hours) |

Project names come from `hrms.project` through `ProjectRepository` (`code/backend/hrms/src/main/java/com/infinevo/hrms/project/ProjectRepository.java:18`); a deleted project keeps its name.

## 5. Frontend changes

None.

## 6. Database changes

None. No new table, no migration. The read uses the existing indexes `uk_timesheet_tenant_employee_week` (`V141__timesheet.sql:24-25`) and `uk_tde_tenant_entry_date` (`V144__timesheet_day_entry.sql:22-23`).

| Standing rule | Impact |
|---|---|
| `tenant_id` + RLS on new tables | Creates no table. Every query filters `tenant_id`; RLS on the four timesheet tables already applies (`V144__timesheet_day_entry.sql:26-35`) |
| Flyway, schema-qualified | No migration |
| Money / `BigDecimal` | Hours are `BigDecimal` scale 2 (column is `numeric(4,2)`, `V144:13`); no money here |
| Index on `tenant_id` + lookup | Existing indexes lead with `tenant_id` |
| Expand / contract | Additive only |
| Module boundaries | Port in core; hrms implements; payroll reads core only. No module references another |

`legacy/docs/GAP_INVENTORY.md` BUG-002 (legacy timesheets had no tenant column) — **discounted**: the platform tables carry `tenant_id` and RLS.

## 7. AI helper

None in this part: it adds no screen and no step for HR, the payroll officer or the tenant admin. The read tool that uses it ("approved hours for a payee in a month") ships with W-125.9.

## 8. Tests

| Type | Name | Covers |
|---|---|---|
| IT (hrms) | `ApprovedTimesheetHoursIT` | Approved line counted; `SUBMITTED` line only in `pendingHours`; `REJECTED` and `DRAFT` lines ignored; a week split across a month end counts only the dates inside the period; `daysWorked` counts distinct dates; by-project totals add up to the total; another tenant's hours never seen (RLS and the `tenantId` filter) |
| Unit (hrms) | `HrmsApprovedTimesheetHoursTest` | Null arguments, `from` after `to`, no timesheets → empty answer |

## 9. Verification

```
cd code/backend && ./mvnw -pl hrms -am verify -Dtest=HrmsApprovedTimesheetHoursTest -Dit.test=ApprovedTimesheetHoursIT -Dsurefire.failIfNoSpecifiedTests=false
```

Expected: `Tests run: n, Failures: 0, Errors: 0` for both, `BUILD SUCCESS`. Then `./mvnw -pl core,hrms,payroll -am verify` passes with the maven-enforcer module rule green.

## 10. Risks

| Risk | Mitigation |
|---|---|
| A tenant runs payroll without HRMS | The port has no bean; W-125.9 injects it as optional (`SettlementServiceImpl.java:170-173` pattern) and hides "From timesheet" |
| Large periods are slow | One grouped query per call; periods are a month in practice |

## 11. Rollback

Revert the code. Nothing is stored.
