# Feature: Bonus and one-time pay counted in the TDS projection

| Field | Value |
|---|---|
| **Feature ID** | W-128.1 |
| **Owner** | |
| **Apps touched** | payroll backend (tax projection only) |
| **Related gaps** | none in `GAP_INVENTORY.md`; found 2026-12-29 on the live tenant (Antoday, Nidhi: bonus added, TDS unchanged) |
| **Status** | Ready |
| **Depends on** | — |
| **Build order** | W-128 is new (founder, 2026-12-29); not in `09-build-order.md`. Build `.1` first, then `.2`, then `.3` |

## 1. Problem

The annual tax projection reads only the fixed monthly amount of each earning in the salary version
(`code/backend/payroll/src/main/java/com/infinevo/payroll/taxcalc/engine/SalaryProjection.java:94-104`).
For a variable line that monthly amount is the planned annual ÷ 12
(`payroll/salary/SalarySplitCalculator.java:546-550`), so:

| Pay | Where it lives | Seen by the tax projection? |
|---|---|---|
| Bonus payout months, including a month HR changed | `payroll.employee_earning.payouts` (`salary/BonusPayoutService.java:181-227`) | No. Only planned ÷ 12 |
| Scheduled one-time earning instalments | `payroll.scheduled_earning`, paid as `ONE_TIME_PAYOUT` (`scheduled/ScheduledEarningServiceImpl.java:304-370`) | No |
| Off-cycle run earnings | `payroll.employee_payrun_line`, run type off-cycle | No |
| What a computed, approved or paid run actually paid | `payroll.employee_payrun_line.is_taxable` (`payrun/EmployeePayRunLine.java:64`) | No. Months already paid are re-projected from the structure |

Live evidence 2026-12-29: Antoday's version carries a disabled `BONUS` line at 0; neither employee has a
tax computation row; both December TDS lines are the migrated annual tax ÷ 4.

## 2. Scope

**In scope**

| # | What |
|---|---|
| 1 | **Paid months use actual pay.** For each month of the year up to and including the latest computed, approved or paid regular run, taxable salary = sum of `is_taxable` earning lines of that employee across all runs of that period (regular and off-cycle), from `EmployeePayRunLineRepository` (new query, same shape as `:150-175`) |
| 2 | **Future months use the plan.** Fixed lines as today, plus each variable line's payout for that month (`PayoutMonth.amount`, the HR-edited amount when set, `BonusPayoutService.Month.toPay`) instead of planned ÷ 12 |
| 3 | **Scheduled earnings.** Each ACTIVE scheduled earning's instalments falling in a future month of the year are added to that month when the earning is taxable (`ScheduledEarningInstalments`) |
| 4 | `MonthProjection.notes` says which source the month came from ("Paid run", "Structure + bonus payout 1,00,000", "Scheduled earning 2 of 3"), so the working JSON and the Form 16 working explain the figure |
| 5 | `SalaryProjection.annual(...)` keeps its signature for callers that pass only the structure; a new overload takes the two extra suppliers. `TaxInputAssembler.java:293-313` uses the new one |

**Out of scope**: firing a recalculation when a bonus changes (W-128.2); any screen change (W-128.3);
HRA exemption months (`TaxInputAssembler.java:376`) keep using the structure's Basic and HRA, since a bonus is neither.

## 3. Flow

```
TaxRecalculationServiceImpl.recalculate
  -> TaxCalculationService.compute
     -> TaxInputAssembler.assemble
        -> SalaryProjection.annual(fy, doj, versionInForce, isTaxable, paidByMonth, extrasByMonth)
           paidByMonth   : EmployeePayRunLineRepository.taxableEarningsByPeriod(tenant, employee, from, to)
           extrasByMonth : BonusPayoutService.year(...) payouts + ScheduledEarningService instalments
```

## 4. Backend changes

| Layer | File | Change |
|---|---|---|
| Engine | `taxcalc/engine/SalaryProjection.java` | New overload with `Function<YearMonth, Optional<Money>> paid` and `Function<YearMonth, List<Extra>> extras`; paid month wins, else structure + extras |
| Assembler | `taxcalc/TaxInputAssembler.java:293-313` | Build the two suppliers; pass them |
| Repository | `payrun/EmployeePayRunLineRepository.java` | `taxableEarningsByPeriod`: `SUM(amount)` of `EARNING` lines with `isTaxable = true`, runs in COMPUTED, APPROVED, PAID, grouped by period, tenant on every join |
| Service | `salary/BonusPayoutService.java` | Expose `payoutsForYear(employeeId, fy)` returning month → amount to pay (reuse `year(...)`) |
| Service | `scheduled/ScheduledEarningService.java` | `instalmentsForYear(employeeId, fy)` → month → taxable amount, ACTIVE rows only |
| Model | `taxcalc/model/MonthProjection.java` | Add `source` enum PAID / PROJECTED |

No new endpoint. No module boundary crossed: everything is in `payroll`.

## 5. Frontend changes

None.

## 6. Database changes

None. No table, no Flyway script, `tenant_id` and RLS unchanged. All sums in `BigDecimal` / `Money`.

## 7. Tests

| Type | File | Covers |
|---|---|---|
| Unit | `SalaryProjectionTest` | Paid month overrides structure; future month = structure + payout; payout edit changes the month; scheduled instalment counted once; no extras = today's result |
| Integration | `TaxInputAssemblerBonusIT` | Employee with a 1,00,000 bonus payout in January: annual taxable rises by 1,00,000 against the baseline; an off-cycle run in a paid month is included |
| Integration | `EmployeePayRunLineRepositoryIT` | `taxableEarningsByPeriod` ignores CANCELLED runs and non-taxable lines, filters by tenant |

## 8. Verification

```bash
cd code/backend && mvn -pl payroll -am spotless:apply test -Dtest='SalaryProjectionTest,TaxInputAssemblerBonusIT,EmployeePayRunLineRepositoryIT'
```

| Check | Expected |
|---|---|
| Tests above | all green |
| `POST /api/v1/payroll/employees/{id}/tax/recalculate` for an employee with a bonus payout | `gross_total_income` includes the bonus; working JSON month note names it |
| Same call for an employee with no variable or scheduled pay | figure identical to before this ticket |

## 9. Risks

| Risk | Likelihood | Mitigation |
|---|---|---|
| Double count: a paid month that also has a planned payout | medium | Paid month wins outright; extras apply only to months after the last computed run |
| A one-time line marked non-taxable in the earning definition | low | Only `is_taxable` lines and taxable earnings count, as today |

## 10. Rollback

Revert the commit. No data to undo; the next recalculation rewrites the figures.

## AI helper

No new screen or step. The existing TDS explain tool (`ai/TdsExplanation.java`) reads the working JSON and will show the new month notes without change. No help article change here; W-128.3 updates `help/articles/employee-tds.md`.
