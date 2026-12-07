# Feature: Convert a consultant to an employee (core side)

| Field | Value |
|---|---|
| **Feature ID** | W-125.12 |
| **Owner** | |
| **Apps touched** | core backend (`employee`, `leave`, `ai/action`), migration (core), frontend (`src/core/employee`) |
| **Status** | Not needed — founder, 2026-12-06. Do not build |
| **Approved by** | Founder, in chat 2026-12-05 |
| **Depends on** | W-125.1 (type master, nature, `EmploymentNatureQuery`). W-125.13 (payroll) depends on this |
| **Build order** | Not in `docs/target-state/09-build-order.md`; W-125 is new (founder, 2026-12-05) |
| **Flyway** | `V310` (core) |
| **Size** | M |

## Founder decisions (2026-12-05)

| Question | Decision |
|---|---|
| Who is a non-employee | A type whose nature is `NON_EMPLOYEE` or `NON_EXEC_DIRECTOR` (W-125.1). They are kept out of the salary pay run (W-125.3) |
| What a consultant keeps | One person record, login and timesheets. Conversion keeps the same record, it does not make a second one |
| Split of the work | Core records the change with an effective date and publishes an event (this part). Payroll closes the payee and starts salary and statutory from the date (W-125.13) |
| AI helper | Every spec has an AI helper section |
| Future date (2026-12-05) | **Allowed.** HR records the change ahead; it takes effect on the date. Consultant bills stop for periods from that date; salary, PF and ESI start from it. A planned change can be cancelled before it takes effect |
| Service (2026-12-05) | Consultant time does **not** count as service for gratuity or leave. Service counts from the switch date. The date of joining is not changed |
| Employee → consultant (2026-12-05) | **Not allowed.** End the employment through the normal exit, then add the person as a payee (rule 4) |

## 1. Problem

The type can be changed today only by editing the Employment section (`code/backend/core/src/main/java/com/infinevo/core/employee/detail/EmployeeEmploymentServiceImpl.java:112-124`). That change has no effective date, and nothing tells payroll. The audit log keeps who changed the row and when (`EmployeeEmployment.java:48-49,61`), but not the date the new terms start. When a consultant becomes an employee, payroll needs that date to close the consultant's bills and TDS and to start salary, PF and ESI.

## 2. Scope

**In scope**

| # | What |
|---|---|
| 1 | **Change employment type** action: new type, effective date (past, today or future), reason. Works for any type change; "consultant to employee" is the main case |
| 2 | Each change is one row in `core.employment_type_change`, with the from/to type and a snapshot of the from/to nature. Rows are never deleted; only the apply and cancel columns are ever set |
| 3 | **Current type.** A change dated today or earlier sets the employee's current type (`employee_employment.employment_type_id`, W-125.1) in the same transaction. A future-dated change is stored as **planned**; the current type flips on the date (row 4) |
| 4 | **How a planned change takes effect.** Date-sensitive reads are worked out at read time: `EmploymentTypeHistoryQuery.natureOn` reads the history by date, so payroll (pay run, salary start, payee close) is right on the date with no job. The stored current type, which the Employment tab, employee lists, `EmploymentNatureQuery` (W-125.1) and leave eligibility (W-125.2, `LeaveEligibilityServiceImpl.java:92-123`) read, is flipped by a daily core job, `EmploymentTypeChangeApplier`, at 00:05 IST. It applies every uncancelled change with `effective_date <= today` and `applied_at` empty, so a missed day catches up |
| 5 | `EmploymentTypeChangedEvent` published in the transaction that **records** the change, once per change, future-dated or not. The job publishes nothing: payroll has already acted on the recorded date |
| 6 | **Cancel a planned change** before its date: reason required; sets `cancelled_at`, `cancelled_by`, `cancel_reason`; publishes `EmploymentTypeChangeCancelledEvent` in the same transaction so payroll can undo its part (W-125.13). A change already applied, or dated today or earlier, cannot be cancelled |
| 7 | Employment section edit that would change the **nature** is refused with 409 "Use Change employment type"; a same-nature edit there still works and writes a change row dated today |
| 8 | History on the Employment tab: date, from, to, reason, by whom, status (Applied, Planned, Cancelled). A planned change shows a tag beside the type: "Becomes Permanent on 15 Dec 2026", with a **Cancel** button |
| 9 | Read port for payroll: `EmploymentTypeHistoryQuery` |
| 10 | **Leave service from the switch date**: leave pro-rating and monthly accrual start from the later of the date of joining and `employeeSince`, instead of the date of joining (`leave/LeaveAllocationServiceImpl.java:82`, `leave/LeaveAccrualServiceImpl.java:95`). Balances already allocated stay |
| 11 | AI helper (§AI helper) |

**Out of scope**: anything payroll does on the events (W-125.13, which also moves gratuity service to the switch date); an employee becoming a consultant (refused, rule 4); changing the date of joining; re-allocating leave already granted.

**Rules**

| # | Rule | Error |
|---|---|---|
| 1 | Employee is `ACTIVE` or `SUSPENDED` (`EmploymentStatus.java:41-42`) | 409 |
| 2 | New type is active, of this tenant, and not the type in force on the day before the date | 400 |
| 3 | Effective date: not before the date of joining, after the last uncancelled change's date. Any future date is allowed | 400 naming the field |
| 4 | From a payroll nature (`EMPLOYEE`, `APPRENTICE`) to a non-employee nature is refused: "End the employment and set the person up as a payee." | 409 |
| 5 | A listener may refuse (payroll: the date falls in a finalised pay run). Its exception rolls the change (or the cancel) back and its message reaches HR, as `EmployeeCreatedEvent` documents (`code/backend/core/src/main/java/com/infinevo/core/employee/EmployeeCreatedEvent.java:1-5`) | 409 |
| 6 | At most one planned change per employee. To change it, cancel it and record a new one | 409 |
| 7 | Cancel only a planned change (date after today, not applied, not cancelled) | 409 |
| 8 | On the date, if the employee is no longer `ACTIVE` or `SUSPENDED` (left before the date), the job cancels the change with reason "Employee left before the date" and publishes the cancel event | — |

## 3. Flow

```
Employee → Employment tab → Change type → [new type, effective date, reason]
  → nature changes? card says: "From <date> <name> is paid through the salary pay run. Payroll closes their consultant payee."
  → Save → change row + event (one transaction)
      date ≤ today → current type set now, history row "Applied"
      date > today → history row "Planned", tag "Becomes <type> on <date>"
  → on the date, 00:05 IST → job sets the current type, row "Applied"
  → before the date → Cancel → [reason] → row "Cancelled" + cancel event
```

## 4. Backend changes

| Module | File | Change |
|---|---|---|
| core | `employee/detail/EmploymentTypeChange.java` + repository | Entity on `core.employment_type_change` |
| core | `employee/detail/EmploymentTypeChangeService(Impl).java` | Rules 1-8; writes the row, sets the current type when the date is today or earlier, publishes the event via `ApplicationEventPublisher`, as `EmployeeServiceImpl.java:156,283` do; `cancel(changeId, reason)`; `applyDue(tenantId, today)` for the job |
| core | `employee/detail/EmploymentTypeChangeApplier.java` | Daily job, `@Scheduled(cron = "0 5 0 * * *", zone = "Asia/Kolkata")` + `@SchedulerLock`, tenant loop on the `EscalationSweep` pattern (`code/backend/core/src/main/java/com/infinevo/core/approval/EscalationSweep.java:48-83`); calls `applyDue` per tenant |
| core | `employee/detail/EmploymentTypeChangeController.java` | `POST /api/v1/employees/{id}/employment-type-changes` and `POST .../{changeId}/cancel` (`core.employee.change_type`); `GET` same path (`core.employee.read`) |
| core | `employee/EmploymentTypeChangedEvent.java` (public record) | `tenantId, employeeId, changeId, fromTypeId, toTypeId, fromNature, toNature, effectiveDate, actor` — the fields W-125.13 §3 lists. Beside `EmployeeTerminatedEvent.java:12` |
| core | `employee/EmploymentTypeChangeCancelledEvent.java` (public record) | `tenantId, employeeId, changeId, fromNature, toNature, effectiveDate, actor` |
| core | `employee/EmploymentTypeHistoryQuery.java` (public interface) + impl | `EmploymentNature natureOn(tenantId, employeeId, date)`; batch `Map<UUID, EmploymentNature> natureOn(tenantId, Collection<UUID> employeeIds, date)` so the pay run reads once, not per employee; `changesBetween(tenantId, from, to)`; `Optional<LocalDate> employeeSince(tenantId, employeeId)` and its batch form (latest change into a salary-paid nature, a planned one included); `Optional<PlannedChange> plannedChange(tenantId, employeeId)` for the screens. Every read ignores cancelled rows and goes by `effective_date`, not `applied_at`. Before the first change the type is the first row's `from`; with no rows it is the current type (`EmploymentNatureQuery`, W-125.1) |
| core | `employee/detail/EmployeeEmploymentServiceImpl.java:112-124` | Nature-changing edit → 409 (§2 row 7); same-nature change → writes a change row dated today, publishes the event |
| core | `leave/LeaveAllocationServiceImpl.java:82`, `leave/LeaveAccrualServiceImpl.java:95` | Start date = later of `getDateOfJoining()` and `employeeSince` (§2 row 10) |
| core | `ai/action/EmploymentTypeChangeExecutor.java`, `EmploymentTypeChangeCancelExecutor.java` | `core.employee.change_type` behind Confirm |

**How payroll learns, without reaching into core internals.** Payroll already reacts to core through a Spring event: core publishes `EmployeeTerminatedEvent` inside its transaction (`EmployeeServiceImpl.java:280-284`) and payroll's `@EventListener` handles it (`code/backend/payroll/src/main/java/com/infinevo/payroll/scheduled/EmployeeTerminatedListener.java:25-26`). W-125.13 does the same with `EmploymentTypeChangedEvent` and `EmploymentTypeChangeCancelledEvent`. For pay runs and reports that need "what was this person on date X", payroll calls `EmploymentTypeHistoryQuery`. All are public types in core's API packages; payroll never reads `core.employment_type_change` with its own SQL or repository. Core does not know payroll exists.

## 5. Frontend changes

| Area | Change |
|---|---|
| `src/core/employee/ChangeTypeModal.jsx` + test | Modal on the `TerminateModal.jsx` pattern (`EmployeePage.jsx:19,64,398`); type select from `employmentTypeService` (W-125.1); date picker open to future dates; nature-change sentence; a future date adds "Takes effect on <date>" |
| Employment tab (`employeeTabs.jsx:41-44`) | **Change type** button for `core.employee.change_type`; tag "Becomes <type> on <date>" and **Cancel** (reason box) for a planned change; history table with status below the section |

## 6. Database changes

| Migration | Change | Tenant-aware? | Reversible? |
|---|---|---|---|
| `V310__employment_type_change.sql` | `core.employment_type_change` (`id`, `tenant_id`, `employee_id` → `core.employee`, `from_type_id` → `core.employment_type` NULL, `to_type_id` NOT NULL, `from_nature`, `to_nature VARCHAR(24)` with the four-value CHECK, `effective_date DATE`, `reason VARCHAR(500)`, `applied_at TIMESTAMPTZ NULL`, `cancelled_at TIMESTAMPTZ NULL`, `cancelled_by UUID NULL`, `cancel_reason VARCHAR(500) NULL`, `created_at`, `created_by`); CHECK not both `applied_at` and `cancelled_at` | yes, `tenant_id` + `tenant_isolation` RLS | drop table |
| same | Unique `(tenant_id, employee_id, effective_date) WHERE cancelled_at IS NULL`; index `(tenant_id, effective_date)` for `changesBetween` and the job | — | drop |
| same | `GRANT SELECT, INSERT ON core.employment_type_change TO app_user` and `GRANT UPDATE (applied_at, cancelled_at, cancelled_by, cancel_reason)` only; no delete | — | — |
| same | Action `core.employee.change_type` in `reference.action`; granted to platform-admin, tenant-admin and hr by a function + `AFTER INSERT ON core.tenant` trigger + backfill (`V302__letter_templates.sql:122-181` pattern, platform tenant skipped `:134`) | catalogue | delete rows |

## 7. Standing rules

| Rule | This part |
|---|---|
| `tenant_id` + RLS | The one new table, a history table: yes |
| Flyway, schema-qualified | `V310`, core |
| Money | None |
| Index | §6 |
| Expand / contract | New table and action only |
| No module references another | All core. Payroll uses the public events and query (§4) |
| GAP_INVENTORY overlap | None |

## AI helper

| Screen / step | What it gets |
|---|---|
| Employment tab → Change type | Help article `core/src/main/resources/help/articles/change-employment-type.md` (roles hr, tenant-admin; screen `/employees`; action `core.employee.change_type`), covering planned changes and cancel. Count in `HelpArticlesMatchTheMenuTest.java:125` +1 |
| Convert someone | Action behind Confirm `core.employee.change_type`: employee by name or number, type by name, date, reason. The card shows from/to type, nature change sentence and date, and "Takes effect on <date>" for a future date. Caller's own permission. No id to the model; the reason is the caller's own text |
| Cancel a planned change | Action behind Confirm (same permission): employee by name or number, reason. The card shows the planned type and date |
| Read | "When did X become an employee?" or "Is X due to become an employee?" answered from the history through the existing employee read path; no new tool |

## 8. Verification

```bash
cd code/backend
./mvnw -pl core -am verify    # EmploymentTypeChangeServiceTest, EmploymentTypeChangeApplierTest, EmploymentTypeChangeRlsIT, EmploymentTypeHistoryQueryTest, EmployeeDetailServiceTest, LeaveAllocationServiceTest, LeaveAccrualServiceTest, EmploymentTypeChangeExecutorTest
./mvnw -pl app -am verify     # HelpArticlesMatchTheMenuTest
cd ../frontend
npm test -- src/core/employee/ChangeTypeModal.test.jsx src/core/employee/tabs/SectionTab.test.jsx
npm run lint
```

| # | Check | Expected |
|---|---|---|
| 1 | `EmploymentTypeChangeServiceTest` | Consultant → Permanent on 2026-12-01 (today 2026-12-05): row with `NON_EMPLOYEE` → `EMPLOYEE`, `applied_at` set, current type Permanent, one event with that date |
| 2 | same | Consultant → Permanent on 2026-12-15 (today 2026-12-05): row planned, current type still Consultant, one event with that date |
| 3 | same | Date before joining or not after the last uncancelled change → 400; second planned change → 409; terminated → 409; Permanent → Consultant → 409 |
| 4 | same | Cancel a planned change: `cancelled_at` set, one cancel event; cancel of an applied change → 409; a listener that throws on cancel rolls it back |
| 5 | same | A listener that throws rolls back the row and the type |
| 6 | `EmploymentTypeChangeApplierTest` | On 2026-12-15 the planned row gets `applied_at`, current type becomes Permanent, no event; a missed day is caught up next run; a cancelled row is skipped; an employee who left before the date → change cancelled with the "left" reason and a cancel event |
| 7 | `EmployeeDetailServiceTest` | Section edit Consultant → Permanent is 409; Permanent → Probation writes a change row dated today |
| 8 | `EmploymentTypeHistoryQueryTest` | `natureOn` (single and batch) before, on and after the change date gives `NON_EMPLOYEE`, `EMPLOYEE`, `EMPLOYEE`, also for a planned change before the job runs; a cancelled change is ignored; batch of 500 ids is one query; `employeeSince` = the change date |
| 9 | `LeaveAllocationServiceTest`, `LeaveAccrualServiceTest` | Consultant joined 2024, converted 2026-12-15: pro-rating and accrual start 2026-12-15 |
| 10 | `EmploymentTypeChangeRlsIT` | Tenant B sees none of tenant A's rows; `app_user` cannot DELETE, nor UPDATE any column but the apply and cancel columns |
| 11 | `ChangeTypeModal.test.jsx` | Future dates allowed with "Takes effect on" line; nature sentence shows only when nature changes; planned tag and Cancel shown on the tab |

## 9. Risks

| Risk | Mitigation |
|---|---|
| Two ways to change the type | Nature changes go only through the action; same-nature edits are still recorded |
| Payroll listener slow or failing blocks the change | Intended: the change and payroll's reaction commit together |
| HR back-dates into a paid month | Payroll's listener refuses (rule 5) |
| The daily job fails or runs late | Payroll reads by date (`natureOn`), so pay is right regardless; only the stored type shown on screens and used by leave eligibility is late, and the next run catches up |
| A planned change is forgotten after the person leaves | Rule 8: the job cancels it on the date |

## 10. Rollback

Revert the code. The table and action stay (forward-only); the type set on the employee stays; planned rows stay unapplied. Payroll (W-125.13) must be reverted first, or it listens for events no one sends.

## Open questions

None. The three earlier questions (future dates, service, reverse conversion) were answered by the founder on 2026-12-05 (Founder decisions above).
