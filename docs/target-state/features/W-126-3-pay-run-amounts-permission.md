# Feature: Separate permission to see pay run amounts (blind pay run)

| Field | Value |
|---|---|
| **Feature ID** | W-126.3 |
| **Owner** | krushna |
| **Apps touched** | payroll backend (`payrun`, `navigation`, `ai`), migration (reference), frontend (`src/payroll/payrun`) |
| **Status** | Ready |
| **Approved by** | Founder, in chat 2026-12-10 |
| **Depends on** | nothing (W-126.2 shows the badge, not required) |
| **Build order** | New (founder 2026-12-10) |
| **Flyway** | `V310` (reference) |
| **Size** | M |

## 1. Problem

`payroll.run.read` guards the run list and also every per-employee figure: `GET /{id}/employees`, `/{id}/employees/{employeeId}/lines`, `/{id}/export` (`code/backend/payroll/src/main/java/com/infinevo/payroll/payrun/PayRunController.java:90-109,195-196`). So a role that computes a pay run always sees every salary. The proposal's "Payroll Processor" cannot be built.

## 2. Scope

**In scope**
- New action `payroll.run.view_amounts` in `reference.action`. V310 grants it to every role that holds `payroll.run.read` today, so nothing changes for existing users.
- Without it: `/{id}` and the list return totals as null (`totalGross`, `totalNet`, `totalDeductions`) and keep status, period, headcount, warnings; `/{id}/employees` returns rows with name, number, status, skipped reason and null money fields; `/{id}/employees/{employeeId}/lines` and `/{id}/export` return 403.
- `RunEmployees.jsx` and the run header hide money columns and the export button when `useCan('payroll.run.view_amounts')` is false. Compute, lock, cancel stay.
- `payroll.explain_payslip`, `payroll.employee_tds`, `PayRunAiToolProvider` run summary (W-114.21) require the new action as well as `payroll.run.read`.
- `PayrollDashboardController` cards that show pay totals require the new action; the card is hidden otherwise.

**Out of scope**
- Salary master (`payroll.salary.read`) is unchanged. Payslips, bank file, statutory reports keep their own actions.

## 3. Flow

```
processor --> /payroll/runs --> GET /payruns/{id}/employees --> PayRunController (mask when !view_amounts) --> RunEmployees.jsx (hide columns)
```

## 4. Backend changes

| Layer | File | Change |
|---|---|---|
| Controller | `payroll/payrun/PayRunController.java` | lines and export need `payroll.run.view_amounts`; list, detail, employees mask via `ActionChecker` |
| Service | `payroll/payrun/PayRunService` | `mask(PayRunEmployeeResponse)` helper, unit tested |
| Navigation | `payroll/navigation/PayrollNavigation.java` | Pay runs screen stays on `payroll.run.read` |
| AI | `payroll/ai/PayRunAiToolProvider.java`, `PayFigureExplanationService.java` | require new action |
| Dashboard | `payroll/dashboard/PayrollDashboardController.java` | money cards need new action |

**API contract**

| Method | Path | Change | Auth |
|---|---|---|---|
| GET | `/api/v1/payroll/payruns`, `/{id}`, `/{id}/employees` | money fields null without the action | `payroll.run.read` |
| GET | `/{id}/employees/{employeeId}/lines`, `/{id}/export` | 403 without the action | `payroll.run.read` + `payroll.run.view_amounts` |

## 5. Frontend changes

| File | Change |
|---|---|
| `src/payroll/payrun/RunEmployees.jsx` | hide Gross, Deductions, Net, line drawer when not allowed |
| `src/payroll/payrun/RunHeader*.jsx` (whichever shows totals) | hide totals and Export |

## 6. Database changes

| Migration | Tables | Tenant-aware? | Reversible? |
|---|---|---|---|
| `V310__payroll_run_view_amounts.sql` | `INSERT reference.action ('payroll.run.view_amounts', 'View pay run amounts', 'payroll')`; `INSERT core.role_action` for every `(tenant_id, role_id)` holding `payroll.run.read` | `reference` is global by design; the grant rows carry `tenant_id` | expand only |

- [x] No new table. Money stays `BigDecimal`; masking sets null, never zero.

## 7. Standing rules

Creates no table. No cross-module reference. `BigDecimal` only. Every statement names its schema.

## 8. Gaps overlapped

None.

## 9. Verification

```
cd code/backend && mvn -pl payroll test -Dtest='PayRunControllerIT,PayRunMaskingTest,NoPayRunActionTest'
```
Expected: green, with
- a user holding `payroll.run.read` only: list 200 with null totals, employees 200 with null `netPay`, lines 403, export 403
- the same user plus `payroll.run.view_amounts`: all four as before
- compute and lock still 200 for `payroll.run.execute` without the new action

```
cd code/frontend && npm test -- payrun
```
Expected: green; `RunEmployees` renders no money column without the action.

## 10. AI helper

No new screen. Read tools above gain the permission check; a processor asking "what is Asha's net pay" gets "you do not have permission to see pay run amounts". Help article `pay-runs` gets one paragraph on the blind run.
