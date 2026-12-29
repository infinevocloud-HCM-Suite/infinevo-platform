# Feature: A pending TDS suggestion is visible where the officer works

| Field | Value |
|---|---|
| **Feature ID** | W-128.3 |
| **Owner** | |
| **Apps touched** | payroll backend (one run check, row note), frontend (one label), two help articles |
| **Related gaps** | D-151 (officer figure kept, suggestion stored) |
| **Status** | Ready |
| **Depends on** | W-128.2 (suggestions start arriving for bonus changes) |
| **Build order** | last of W-128 |

## 1. Problem

Since D-151 an automatic recalculation does not replace an officer's figure; it is stored on the active
row as `suggested_*` (`code/backend/payroll/src/main/java/com/infinevo/payroll/tds/EmployeeTds.java:82-98`,
`EmployeeTdsServiceImpl.java:174-187`). The only place that shows it is the TDS card on one employee's
Salary tab (`code/frontend/src/payroll/salary/EmployeeTdsCard.jsx:36-60`). The pay run review row says
nothing (`tds/TaxLineContributor.java:177-197` notes only "No TDS record" and the W-90 settled case), so an
officer approving December cannot tell that Antoday's figure is stale.

Live evidence 2026-12-29: both Antoday and Nidhi carry OFFICER rows set on 2026-12-28/29 with the June
migrated figure; December was approved on those.

## 2. Scope

**In scope**

| # | What |
|---|---|
| 1 | **Run check.** A new rule `TdsSuggestionPendingCheck` in `payrun/check/` (the W-114.35 card, `PayRunCheckService.java:54`), code `TDS_SUGGESTION_PENDING`, `when = BEFORE_COMPUTE`: every included employee whose active `employee_tds` row for the run's financial year `hasSuggestion()` (`tds/EmployeeTds.java:200`). Items carry the employee and a detail "Officer ₹X, suggested ₹Y on <date>"; link `/employees`. Regular runs only |
| 2 | **Row note.** `TaxLineContributor.note` (`tds/TaxLineContributor.java:177-197`) returns "TDS suggestion pending: ₹Y suggested on <date>" when the row deducts TDS; the W-90 "final tax settled" note still wins when the tax was settled in a final settlement, since the officer figure is not used then. Callers without `payroll.run.view_amounts` see the note with the amount removed; it lands in `computation_note` as the other notes do (`payrun/PayRunComputationServiceImpl.java:449-452`) |
| 3 | **Frontend.** `RunChecksCard.jsx:8-18` gains the label "TDS figure has a newer suggestion". Nothing else: the card already shows count, items and the link |
| 4 | **Help.** `help/articles/pay-run-review-checklist.md` step 1 lists the new check; `help/articles/employee-tds.md` step 5 says the run page also flags it |

**Out of scope**: blocking approve (the card is advisory, as every other check is); auto-apply; notifications (W-127's channels); any new endpoint.

## 3. Flow

```
Officer -> /payroll/pay-runs/:id -> GET /api/v1/payroll/payruns/{id}/checks -> TdsSuggestionPendingCheck
Officer -> "Open employees" -> Salary tab -> EmployeeTdsCard -> Apply suggestion (D-151, exists)
Officer -> Compute again -> TaxLineContributor reads the applied figure
```

## 4. Backend changes

| Layer | File | Change |
|---|---|---|
| Check | `payrun/check/TdsSuggestionPendingCheck.java` | new `@Component @Order(10)` rule; reads `EmployeeTdsRepository.findActive` per included row (one query per employee is fine: runs are under 200 rows; or add `findActiveByEmployeeIds` if a batch method is cheap) |
| Contributor | `tds/TaxLineContributor.java:177-197` | suggestion note when TDS is deducted; settled note wins |

No new endpoint; the checks endpoint already exists. `payroll` only.

## 5. Frontend changes

| File | Change |
|---|---|
| `code/frontend/src/payroll/payrun/RunChecksCard.jsx:8-18` | one label |

No new route.

## 6. Database changes

None. Columns exist since D-151.

## 7. Tests

| Type | File | Covers |
|---|---|---|
| Unit | `payrun/check/PayRunChecksTest.java` | rule empty when no suggestion; one item per employee with one; off-cycle run skipped |
| Unit | `tds/TaxLineContributorTest.java` | note order: suggestion, then W-90 settled, then "No TDS record" |
| Frontend | `RunChecksCard.test.jsx` | label rendered for the new code |

## 8. Verification

```bash
cd code/backend && ./mvnw -B -pl payroll -am test -Dtest='PayRunChecksTest,TaxLineContributorTest' -Dsurefire.failIfNoSpecifiedTests=false
cd code/frontend && npx vitest run src/payroll/payrun/RunChecksCard && npx eslint src/payroll/payrun && npx vite build
```

| Check | Expected |
|---|---|
| Run page for a run with Antoday after a bonus edit (W-128.2) | card lists "TDS figure has a newer suggestion", 1, Antoday |
| Included row | note "TDS suggestion pending …" |
| Apply suggestion on the card, compute again | check gone, TDS line changed |

## 9. Risks

| Risk | Likelihood | Mitigation |
|---|---|---|
| Officers ignore the warning | medium | filter chip and count in the review header make it countable |

## 10. Rollback

Revert; no data change.

## AI helper

Screen touched: pay run review (payroll officer). The W-114.35 checks are already read by the helper through the checks endpoint, so the new check reaches it with no new tool. The two help articles in §2.4 are the help part. No Confirm action: applying a suggestion changes a money figure on a pay run step, which the helper does not take (W-114 rule).
