# Feature: TDS recalculates on every change to taxable pay

| Field | Value |
|---|---|
| **Feature ID** | W-128.2 |
| **Owner** | |
| **Apps touched** | payroll backend (event publishers and the recalculation listener), Flyway `V321` |
| **Related gaps** | none in `GAP_INVENTORY.md`; found 2026-12-29 |
| **Status** | Ready |
| **Depends on** | W-128.1 (without it a bonus trigger recalculates to the same figure) |
| **Build order** | second of W-128 |

## 1. Problem

Only three actions recalculate tax: a declaration submit
(`code/backend/payroll/src/main/java/com/infinevo/payroll/taxdeclaration/TaxDeclarationServiceImpl.java:336`),
a salary version create or revise (`salary/EmployeeSalaryServiceImpl.java:293,325,395,425`) and a proof
verify (`proof/ProofOutcomeHandler.java:185`). The listener handles exactly those three
(`taxcalc/recalc/TaxRecalculationListener.java:41-110`). Nothing fires on:

| Change | Where it is saved | Effect on tax |
|---|---|---|
| Bonus payout month edited | `salary/BonusPayoutService.java:181-227` | taxable income |
| Scheduled earning created, cancelled or paused | `scheduled/ScheduledEarningServiceImpl.java` | taxable income |
| Off-cycle run computed | `payrun/PayRunServiceImpl.java` | taxable income |
| Regular run approved | `payrun/PayRunServiceImpl.java` | the paid month is now actual, not projected (W-128.1) |
| PAN saved or changed | `core` `EmployeeIdentificationServiceImpl.java:58` | 20% floor (W-125.4) read at run time, no recalculation needed |
| Employee or company TDS switch | `statutory/settings/`, `D-141` | read at run time, no recalculation needed |

Live evidence: zero rows in `payroll.tax_computation` for Antoday and Nidhi since migration in June.

## 2. Scope

**In scope**

| # | What |
|---|---|
| 1 | One new event `TaxablePayChangedEvent(tenantId, employeeId, LocalDate effectiveFrom, String reason)` in `taxcalc/recalc/event/` |
| 2 | Published, after the write and inside the transaction, from: `BonusPayoutService.setPayAmount`; `ScheduledEarningServiceImpl` create / cancel / pause / resume; `PayRunServiceImpl` on compute of an OFF_CYCLE run and on approve of any run, once per included employee |
| 3 | Listener method `onTaxablePayChanged` in `TaxRecalculationListener`, same shape as `onSalaryVersionChanged` (`:66-89`): every year from `effectiveFrom`, trigger `TAXABLE_PAY_CHANGED`, failure recorded through `TaxRecalcFailureService` |
| 4 | New `TaxTrigger.TAXABLE_PAY_CHANGED`; the `reason` goes into `TaxComputationRecord` via the existing note path (`TaxRecalculationServiceImpl.java:190-199`) so the TDS history says "Bonus payout January changed" |
| 5 | Run approve publishes one event per employee but the pool stays bounded (`TaxRecalcConfig.java`, queue 100): publish in batches of 50 employees per transaction commit, or raise `setQueueCapacity` to 1000. Decide by the live tenant's headcount; document the choice in the commit |

**Out of scope**: a cancelled run, a scheduled earning cancelled by a termination, instalments running into the next financial year (no trigger today); PAN and the TDS switches (already read at run time); a screen (W-128.3); the pay
run reading the new figure without a recompute (it never has: `payrun/EmployeePayRunLine.java:23`).

## 3. Flow

```
HR edits bonus month -> BonusPayoutService.setPayAmount -> save -> publishEvent(TaxablePayChangedEvent)
  -> commit -> TaxRecalculationListener.onTaxablePayChanged (async, taxRecalc pool)
  -> TaxRecalculationService.recalculate(employee, fy, TAXABLE_PAY_CHANGED)
  -> payroll.tax_computation row + EmployeeTdsService.record (officer figure kept as a suggestion, D-151)
```

## 4. Backend changes

| Layer | File | Change |
|---|---|---|
| Event | `taxcalc/recalc/event/TaxablePayChangedEvent.java` | new record |
| Enum | `taxcalc/recalc/TaxTrigger.java` | `TAXABLE_PAY_CHANGED` |
| Listener | `taxcalc/recalc/TaxRecalculationListener.java` | `onTaxablePayChanged` |
| Service | `salary/BonusPayoutService.java:181-227` | inject `ApplicationEventPublisher` (nullable, as `EmployeeSalaryServiceImpl` does); publish after `save` |
| Service | `scheduled/ScheduledEarningServiceImpl.java` | publish on create, cancel, pause, resume |
| Service | `payrun/PayRunServiceImpl.java` | publish per included employee on off-cycle compute and on approve |
| Config | `taxcalc/recalc/TaxRecalcConfig.java` | queue capacity per §2.5 |

No new endpoint. `payroll` only.

## 5. Frontend changes

None.

## 6. Database changes

`trigger` is constrained on both tables: `V104__tax_computation.sql:9-11` and `V222__tax_recalc_failure.sql:13-15` list the five allowed values. One Flyway script widens both.

| Migration | Tables | Tenant-aware? | Reversible? |
|---|---|---|---|
| `payroll/V321__tax_trigger_taxable_pay_changed.sql` | `payroll.tax_computation`, `payroll.tax_recalc_failure`: drop and re-add the `trigger` CHECK with `'TAXABLE_PAY_CHANGED'` added | existing tables, RLS unchanged | yes: re-add the old list once no row carries the new value |

- [x] No new table, so no new `tenant_id` or policy
- [x] No money column
- [x] Expand only; no destructive step
- Any test schema that copies these CHECKs (grep `PROOF_VERIFIED` under `src/test`) gets the same value

## 7. Tests

| Type | File | Covers |
|---|---|---|
| Unit | `TaxRecalculationListenerTest` | `onTaxablePayChanged` recalculates every year from `effectiveFrom`; failure recorded; tenant restored |
| Integration | `BonusPayoutRecalcIT` (SyncTaskExecutor, as `ProofTaxRecalcIT`) | Edit a bonus month → one new `tax_computation` row with trigger `TAXABLE_PAY_CHANGED`; officer figure untouched, suggestion set |
| Integration | `PayRunApproveRecalcIT` | Approve a run of 3 employees → 3 computation rows |

## 8. Verification

```bash
cd code/backend && mvn -pl payroll -am spotless:apply test -Dtest='TaxRecalculationListenerTest,BonusPayoutRecalcIT,PayRunApproveRecalcIT'
```

| Check | Expected |
|---|---|
| Tests above | green |
| `PUT /api/v1/payroll/employees/{id}/salary/bonus-payouts/{componentId}/{period}` on the dev tenant, then `GET .../tax/history?fy=2026-2027` | newest row trigger `TAXABLE_PAY_CHANGED` (or `SALARY_DEFAULT` for an employee with no declaration, the W-33.3 rule); the TDS record note names the month either way |
| No `taxRecalc pool full` warning in the app log after approving the largest run | none |

## 9. Risks

| Risk | Likelihood | Mitigation |
|---|---|---|
| Approve of a large run floods the pool | medium | §2.5; the handler already waits 30 s before dropping (`TaxRecalcConfig.java`) |
| Recalculation inside the approve transaction | none | after-commit listener, as today |

## 10. Rollback

Revert. Events stop; existing rows stay valid.

## AI helper

No new screen. The helper's TDS history tool (`ai/EmployeeTdsAiToolProvider.java`) shows the new trigger name as it shows the others; add `TAXABLE_PAY_CHANGED` to its humanised labels. No Confirm action: nothing here is a step a person takes.
