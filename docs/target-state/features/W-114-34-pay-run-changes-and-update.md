# Feature: A pay run says what changed since it was computed, and one button updates it

| Field | Value |
|---|---|
| **Feature ID** | `W-114.34` |
| **Owner** | Claude (`dev-claude-w114`) |
| **Apps touched** | `code/backend/payroll` (`payrun`), `code/frontend/src/payroll/payrun` |
| **Related gaps** | none in `GAP_INVENTORY.md` |
| **Status** | Ready |
| **Blocked by** | nothing |

## Size cap

| Axis | This spec | Limit |
|---|---|---|
| Backend module | `payroll` | 1 |
| Flyway migration | none | 1 |
| Externally testable behaviour | A computed run lists what changed after its compute; "Update this run" brings all of it in without a cancel | 1 |
| Frontend area | `payroll/payrun` | 1 |

Size **M**.

## Decisions

| Date | Who | Decision |
|---|---|---|
| 2026-12-15 | founder | November 2026 took 15 pay runs (14 cancelled) in the migrated company; each problem was found only after computing. Build screen help that shows the problem before the run |
| this spec | Claude | "Update this run" re-decides who is in the run and then computes. Today only a cancel does the first half |
| this spec | Claude | The helper does not press the button (`W-114.21` rule stands) |

## Problem

| # | Today | Evidence |
|---|---|---|
| 1 | Who is in a run is decided once, when the run is created | `code/backend/payroll/src/main/java/com/infinevo/payroll/payrun/PayRunInclusionServiceImpl.java:97-116` |
| 2 | A recompute works only on the rows already INCLUDED | `code/backend/payroll/src/main/java/com/infinevo/payroll/payrun/PayRunComputationServiceImpl.java:173-174` |
| 3 | So a new settlement hold, leaver, joiner or bank detail needs cancel and create again | live 15 Dec 2026: run `39980041` was created only to hold P077 |
| 4 | A recompute does re-read the salary and the pay entries, but nothing tells the user it is needed | `PayRunComputationServiceImpl.java:357-362`; `code/frontend/src/payroll/payrun/RunPage.jsx:518` shows a prompt only after a timeout |

## Behaviour

**Read** `GET /api/v1/payroll/payruns/{id}/changes` (`payroll.run.read`), for a run in DRAFT, COMPUTED or FAILED:

| Kind | Found by |
|---|---|
| `NOW_INCLUDED`, `NOW_SKIPPED` (with the skip reason) | Dry run of `PayRunInclusionService` compared with the run's rows |
| `SALARY_REVISED` | Version in force on the period's last day differs from the row's `salary_version_id`, or was changed after `computed_at` |
| `PAY_ENTRY_ADDED`, `PAY_ENTRY_REVERSED` | `core.pay_input` rows of the period created after `computed_at` |

Each item: `kind`, `employee_number`, `employee_name`, `detail` (for example "Reimbursement 1,000"), `changed_at`. Capped at 50, with the total count. A run that was never computed reports inclusion changes only.

**Write** `POST /api/v1/payroll/payruns/{id}/refresh` (`payroll.run.execute`), same statuses: applies the inclusion dry run to the rows (adds, marks skipped or included, sets the salary version), updates the counts, then queues the existing compute. Refused with 409 for LOCKED, COMPUTING, APPROVED, PAID, CANCELLED.

**Screen**

| Where | What |
|---|---|
| Run page, top | Warning banner "3 things changed since this run was computed at 11:11" with the list and **Update this run** |
| Cancel popup | Adds "You do not need to cancel to pick up changes. Use Update this run." |

## Backend changes

| Layer | File | Change |
|---|---|---|
| Service | `payroll/.../payrun/PayRunChangeService.java` | **New**: the read |
| Service | `PayRunServiceImpl` | `refresh(id)`: apply inclusion, then `compute` |
| Controller | `PayRunController.java` | Two endpoints |

## Database changes

None. No table, no Flyway script. Amounts in `detail` come from `Money`. Stays in `payroll`; reads `core` pay inputs through `PayInputService`.

## Frontend changes

| File | Change |
|---|---|
| `payroll/payrun/RunPage.jsx` | Banner, list, button; cancel popup text |
| `payroll/payrun/payrunService.js` | Two calls |

## Tests

| Type | File | Covers |
|---|---|---|
| IT | `PayRunRefreshIT` | Hold added after compute: listed, and after refresh the row is skipped HELD_FOR_SETTLEMENT; new joiner added; claim added after compute listed and paid after refresh; approved run refused |
| Unit | `PayRunChangeServiceTest` | Each kind; cap; never-computed run |
| Unit | `RunPage.test.jsx` | Banner only when the list is not empty; button calls refresh |

## Verification

```bash
cd code/backend && ./mvnw -B -pl payroll,app -am verify
cd code/frontend && npm test -- RunPage
```

| Check | Expected | Result |
|---|---|---|
| Both commands | Pass | not run |
| Compute, then mark a leaver "hold for settlement", reopen the run | Banner lists the leaver; Update this run removes them; no cancel | not run |

## AI helper

Help article `pay-run-review-checklist.md` gains "Update this run". The run summary tool (`W-114.21`) adds `changesSinceCompute` (count only) and says "use Update this run on the screen". No action: the helper takes no pay run step.

## Risks

| Risk | Likelihood | Mitigation |
|---|---|---|
| Refresh while a compute is running | Low | 409 for COMPUTING; the existing compute lock stays |
| TDS setting changes are not listed | Medium | Stated in the article; a recompute still applies them |

## Rollback

Revert the commit. Runs keep their rows.

## Implementer tasks

| # | Area | Task |
|---|---|---|
| 1 | `payroll` | Change read, refresh, endpoints, tests |
| 2 | frontend `payroll/payrun` | Banner, button, popup text, test |
| 3 | `core` help content | Article text |
