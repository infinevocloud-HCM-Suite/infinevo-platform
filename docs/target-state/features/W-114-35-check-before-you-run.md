# Feature: Check before you run: a list of problems on the pay run page

| Field | Value |
|---|---|
| **Feature ID** | `W-114.35` |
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
| Externally testable behaviour | The run page lists what to fix before compute and before approve, each with a link to the screen that fixes it | 1 |
| Frontend area | `payroll/payrun` | 1 |

Size **M**.

## Decisions

| Date | Who | Decision |
|---|---|---|
| 2026-12-15 | founder | November 2026 took 15 pay runs (14 cancelled) in the migrated company; each problem was found only after computing. Build screen help that shows the problem before the run |
| this spec | Claude | Plain rules in code. No AI model is called to make the list |
| this spec | Claude | No bubble when the list is empty, so people trust it when it appears |

## Problem

| # | Today | Evidence |
|---|---|---|
| 1 | The run page has no checks before compute | `code/frontend/src/payroll/payrun/RunPage.jsx` |
| 2 | The helper can list joiners, leavers and large changes, but only when asked | `code/backend/payroll/src/main/java/com/infinevo/payroll/ai/PayRunSummary.java:23-128` |
| 3 | Live: all nine November corrections were found after a compute | audit log, 2 to 15 Dec 2026 |

## The checks

`GET /api/v1/payroll/payruns/{id}/checks` (`payroll.run.read`). Closed list, in this order:

| Code | When | Found by | Link |
|---|---|---|---|
| `CLAIM_WAITING` | Before compute | Claims SUBMITTED, created on or before the period end: count and total | Approvals inbox |
| `CLAIM_PAID_LATER` | Before compute | Approved claims of this period or earlier posted to a later month | Claim |
| `LEAVER_NO_SETTLEMENT` | Before compute | TERMINATED in the period, no settlement in DRAFT, APPROVED or PAID (`SettlementSalaryHold.java:19-35`) | Final settlement |
| `REVISION_AFTER_MONTH` | Before compute | Salary version created since the last PAID run with `effective_from` after the period end | Salary tab |
| `PAID_LAST_MONTH_SKIPPED_NOW` | Before compute | Skipped now, INCLUDED in the last PAID regular run: with the skip reason | Employee |
| `JOINER_NO_SALARY`, `JOINER_NO_BANK` | Before compute | Joined in the period and skipped for that reason | Salary tab, Bank tab |
| `LARGE_CHANGE` | After compute | The rule in `PayRunSummary` (moved to `payrun` so both use it) | Lines drawer |
| `NEGATIVE_NET` | After compute | `negative_net_count > 0` | Lines drawer |

Each: `code`, `count`, `amount` (`Money`, where it applies), up to five `{employee_number, employee_name, detail}`, `link`.

**Screen:** a card "Check before you run" above the employee table: one row per check with the count, the names and a link; green "Nothing to check" when empty. The Compute and Approve buttons are not blocked.

## Backend changes

| Layer | File | Change |
|---|---|---|
| Service | `payroll/.../payrun/check/PayRunCheckService.java` and one class per check | **New** |
| Move | `PayRunSummary` large-change rule | To `payrun`, used by both |
| Controller | `PayRunController.java` | One endpoint |

## Database changes

None. No table, no Flyway script. `Money` for amounts. Stays in `payroll`; reads employees through `core`.

## Frontend changes

| File | Change |
|---|---|
| `payroll/payrun/RunChecksCard.jsx` | **New** |
| `payroll/payrun/RunPage.jsx` | Shows the card |

## Tests

| Type | File | Covers |
|---|---|---|
| Unit | one test per check | Found and not found; cap of five; amounts as `Money` |
| IT | `PayRunCheckIT` | The November 2026 cases: late claim, leaver with no settlement, revision dated after the month |
| Unit | `RunChecksCard.test.jsx` | Rows, links, empty state |

## Verification

```bash
cd code/backend && ./mvnw -B -pl payroll,app -am verify
cd code/frontend && npm test -- RunChecksCard
```

| Check | Expected | Result |
|---|---|---|
| Both commands | Pass | not run |
| Draft run with one pending claim and one leaver with no settlement | Two rows, each with a working link | not run |

## AI helper

Read tool `payroll.pay_run_checks` (month in words, no id; `payroll.run.read`) returns the same list, so "what should I check before running November?" is answered from it. Help article `pay-run-review-checklist.md` lists the checks. No action.

## Risks

| Risk | Likelihood | Mitigation |
|---|---|---|
| Too many rows, so people ignore it | Medium | Closed list; only employees paid last month or joining now are named |

## Rollback

Revert the commit.

## Implementer tasks

| # | Area | Task |
|---|---|---|
| 1 | `payroll` | Checks, endpoint, tool, tests |
| 2 | frontend `payroll/payrun` | Card, test |
| 3 | `core` help content | Article text |
