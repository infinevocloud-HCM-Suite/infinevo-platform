# Feature: Salary revision says which pay run will use it

| Field | Value |
|---|---|
| **Feature ID** | `W-114.32` |
| **Owner** | Claude (`dev-claude-w114`) |
| **Apps touched** | `code/backend/payroll` (`salary`), `code/frontend/src/payroll/salary` |
| **Related gaps** | none in `GAP_INVENTORY.md` |
| **Status** | Ready |
| **Blocked by** | nothing |

## Size cap

| Axis | This spec | Limit |
|---|---|---|
| Backend module | `payroll` | 1 |
| Flyway migration | none | 1 |
| Externally testable behaviour | While HR picks "Effective from", the form says which pay run will use the revision | 1 |
| Frontend area | `payroll/salary` | 1 |

Size **S**.

## Decisions

| Date | Who | Decision |
|---|---|---|
| 2026-12-15 | founder | November 2026 took 15 pay runs (14 cancelled) in the migrated company; each problem was found only after computing. Build screen help that shows the problem before the run |
| 2026-12-15 | founder | A save popup must show the impact: a salary revision should have said "the December run will pick it", so HR could back-date it |
| this spec | Claude | The default date stays today. The form offers a one-click "Use 1 Nov" when an earlier month is still open; it does not change the date by itself |

## Problem

| # | Today | Evidence |
|---|---|---|
| 1 | "Effective from" defaults to today | `code/frontend/src/payroll/salary/SalarySetupDrawer.jsx:375` |
| 2 | After save the user sees only "Salary revision created" | `code/frontend/src/payroll/salary/SalarySetupDrawer.jsx:542-549` |
| 3 | A run uses the version in force on the period's last day | `code/backend/payroll/src/main/java/com/infinevo/payroll/payrun/PayRunInclusionServiceImpl.java:246-248`, `code/backend/payroll/src/main/java/com/infinevo/payroll/payrun/PayRunComputationServiceImpl.java:357-362` |
| 4 | Live, 15 Dec 2026: 17 revisions (basic 15,000 to 16,000) reached the November run only after cancel and create again | audit log, runs `fc2b3d41`, `5731cdec` |

## Behaviour

`POST /api/v1/payroll/employees/{employeeId}/salary/preview` (`EmployeeSalaryController.java:92`) gains a field `pay_run_impact`:

| Field | Rule |
|---|---|
| `first_period` | The month of `effective_from` (a run uses the version in force on its last day) |
| `first_period_state` | `NO_RUN`, `OPEN_RUN` (DRAFT, LOCKED, FAILED), `COMPUTED_RUN`, `CLOSED` (APPROVED, PAID) of that month's regular run |
| `earlier_open_period` | The earliest month before `first_period` that follows the last APPROVED or PAID regular run and is not later than the current month; else null |
| `message` | One sentence from the table below |

| Case | Sentence |
|---|---|
| `NO_RUN` or `OPEN_RUN` | "The December 2026 pay run will use this salary." |
| `COMPUTED_RUN` | "The December 2026 pay run is already computed. Recompute it to use this salary." |
| `CLOSED` | "December 2026 is already approved. That run will not change; the next run will use this salary." |
| `earlier_open_period` set | adds "November 2026 is not approved yet and will keep the old salary." with a button **Use 1 Nov 2026** |

The form shows the sentence as an info line under "Effective from", refreshed when the date changes, and repeats it in the success message. Months are written in words. No amount is computed here.

## Backend changes

| Layer | File | Change |
|---|---|---|
| Service | `payroll/.../salary/SalaryPayRunImpact.java` | **New**: the rules above, reading `PayRunRepository` |
| DTO | `payroll/.../salary/SalaryPreviewResponse.java` | Field `pay_run_impact` |

## Database changes

None. No table, no Flyway script, no money value. Stays in `payroll`.

## Frontend changes

| File | Change |
|---|---|
| `payroll/salary/SalarySetupDrawer.jsx` | Info line under "Effective from"; **Use <date>** button; sentence added to the success message |

## Tests

| Type | File | Covers |
|---|---|---|
| Unit | `SalaryPayRunImpactTest` | Each case; earlier open month found and not found; a cancelled run counts as no run |
| Unit | `SalarySetupDrawer.test.jsx` | Line shown; button sets the date; success message carries the sentence |

## Verification

```bash
cd code/backend && ./mvnw -B -pl payroll,app -am verify
cd code/frontend && npm test -- SalarySetupDrawer
```

| Check | Expected | Result |
|---|---|---|
| Both commands | Pass | not run |
| Revise with today's date while last month's run is not approved | Line names this month and offers "Use 1 <last month>" | not run |

## AI helper

Help article `help/articles/salary-revision.md` (or the existing salary article) gains "which pay run uses a revision". No new tool: `W-124.5` already explains a revision. No action.

## Risks

| Risk | Likelihood | Mitigation |
|---|---|---|
| HR back-dates into an approved month expecting arrears | Medium | The `CLOSED` sentence says that run will not change |

## Rollback

Revert the commit.

## Implementer tasks

| # | Area | Task |
|---|---|---|
| 1 | `payroll` | Impact rules, preview field, tests |
| 2 | frontend `payroll/salary` | Info line, button, success message, test |
| 3 | `core` help content | Article text |
