# Feature: What changed: a pay run compared with its last compute and with last month

| Field | Value |
|---|---|
| **Feature ID** | `W-114.36` |
| **Owner** | Claude (`dev-claude-w114`) |
| **Apps touched** | `code/backend/payroll` (`payrun`, `ai`), `code/backend/migration`, `code/frontend/src/payroll/payrun` |
| **Related gaps** | none in `GAP_INVENTORY.md` |
| **Status** | Ready |
| **Blocked by** | `W-114.34` (the button sits in its banner) |

## Size cap

| Axis | This spec | Limit |
|---|---|---|
| Backend module | `payroll` | 1 |
| Flyway migration | one: `payroll.payrun_line_snapshot` | 1 |
| Externally testable behaviour | "What changed?" on a run lists, per employee, each pay line that differs from the compute before or from last month | 1 |
| Frontend area | `payroll/payrun` | 1 |

Size **M**.

## Decisions

| Date | Who | Decision |
|---|---|---|
| 2026-12-15 | founder | November 2026 took 15 pay runs (14 cancelled) in the migrated company; each problem was found only after computing. Build screen help that shows the problem before the run |
| 2026-12-15 | founder | Example: net pay went from 17,85,701 to 22,22,501 between two runs and the screen gave no reason (P001's TDS of 4,38,720 had gone) |
| this spec | Claude | Only the one compute before is kept, not a history |

## Problem

| # | Today | Evidence |
|---|---|---|
| 1 | A recompute deletes the old lines, so "before" is lost | `code/backend/payroll/src/main/java/com/infinevo/payroll/payrun/PayRunComputationServiceImpl.java:225`, `:345` |
| 2 | The helper compares totals with last month, not line by line | `code/backend/payroll/src/main/java/com/infinevo/payroll/ai/PayRunSummary.java:58-128` |
| 3 | One employee's payslip can already be compared with last month | `code/backend/payroll/src/main/java/com/infinevo/payroll/ai/PayslipComparison.java` |

## Behaviour

`GET /api/v1/payroll/payruns/{id}/comparison?with=PREVIOUS_COMPUTE|LAST_PAID` (`payroll.run.read`):

| `with` | Compared against |
|---|---|
| `PREVIOUS_COMPUTE` | The snapshot of this run's compute before; if none, the latest CANCELLED computed regular run of the same month; if none, 404 with "nothing to compare" |
| `LAST_PAID` | The last PAID regular run before this month |

Result: `net_before`, `net_now`, and rows `{employee_number, employee_name, line_kind, line_name, before, now}` where the amounts differ, plus `ADDED` and `REMOVED` employees. Sorted by the size of the change; capped at 200 with the total count. Lines that many employees share with the same before and now are grouped ("17 people: manual deduction, none to 120").

**Screen:** a link **What changed?** on the run page (and in the `W-114.34` banner) opens a drawer with the table and the two choices.

## Backend changes

| Layer | File | Change |
|---|---|---|
| Entity, repository | `payroll/.../payrun/PayRunLineSnapshot*.java` | **New** |
| Compute | `PayRunComputationServiceImpl` | Before deleting a row's lines, replace that row's snapshot with them |
| Service | `payroll/.../payrun/PayRunComparisonService.java` | **New** |
| Controller | `PayRunController.java` | One endpoint |
| Tool | `payroll/.../ai/PayRunAiToolProvider.java` | `payroll.pay_run_changes` |

## Database changes

One Flyway script under `code/backend/migration/.../payroll/`, the next free version at build time (`V316` on 2026-12-15). Read `code/backend/migration/README.md` first; every statement names its schema.

| Table | Columns |
|---|---|
| `payroll.payrun_line_snapshot` | `id`, `tenant_id`, `payrun_id`, `employee_id`, `compute_attempt`, `line_kind`, `component_code`, `component_name`, `amount NUMERIC(19,4)`, `created_at` |

| Rule | Here |
|---|---|
| `tenant_id` and RLS | Yes, the standard `tenant_isolation` policy |
| Index | `(tenant_id, payrun_id, employee_id)` |
| Money | `NUMERIC(19,4)`, `BigDecimal` |
| Expand / contract | New table only; nothing dropped |
| Grants | `SELECT, INSERT, DELETE` to `app_user` |

## Frontend changes

| File | Change |
|---|---|
| `payroll/payrun/RunChangesDrawer.jsx` | **New** |
| `payroll/payrun/RunPage.jsx` | The link |

## Tests

| Type | File | Covers |
|---|---|---|
| IT | `PayRunComparisonIT` | Recompute after a deduction is added shows that one line; falls back to a cancelled run; 404 when nothing; tenant B cannot read tenant A's snapshot |
| Unit | `PayRunComparisonServiceTest` | Grouping, sort, cap, added and removed employees |
| Unit | `RunChangesDrawer.test.jsx` | Table and the two choices |

## Verification

```bash
cd code/backend && ./mvnw -B -pl migration,payroll,app -am verify
node .claude/hooks/check-done.mjs
cd code/frontend && npm test -- RunChangesDrawer
```

| Check | Expected | Result |
|---|---|---|
| All commands | Pass | not run |
| Compute, add a 500 deduction for one employee, Update this run, What changed? | One row: that employee, manual deduction, none to 500; net down by 500 | not run |

## AI helper

Read tool `payroll.pay_run_changes` (`payroll.run.read`; month in words; `with` as above; no id) answers "why did the November total change?". Starter "What changed in this pay run?". Help article `pay-run-review-checklist.md` gains the link. No action.

## Risks

| Risk | Likelihood | Mitigation |
|---|---|---|
| Snapshot rows grow | Low | One compute kept per run; replaced each time |

## Rollback

Revert the commit; the table stays empty and unused (drop it in a later script).

## Implementer tasks

| # | Area | Task |
|---|---|---|
| 1 | `migration` | The table |
| 2 | `payroll` | Snapshot on compute, comparison, endpoint, tool, tests |
| 3 | frontend `payroll/payrun` | Drawer, link, test |
| 4 | `core` help content | Article text |
