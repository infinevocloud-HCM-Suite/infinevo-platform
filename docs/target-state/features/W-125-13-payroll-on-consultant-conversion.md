# Feature: Payroll follows a consultant's conversion to employee

| Field | Value |
|---|---|
| **Feature ID** | W-125.13 |
| **Owner** | |
| **Apps touched** | payroll backend (listeners, payee close and reopen, salary start date, pay run days, tax projection, gratuity and leave encashment service start), frontend (Salary tab note), help article |
| **Status** | Not needed — founder, 2026-12-06. Do not build |
| **Approved by** | Founder, in chat 2026-12-05 |
| **Depends on** | W-125.12 (core conversion and its event), W-125.6 (payees), W-125.3 (skip rule); W-125.15 for the statutory step (§2 row 4) |
| **Build order** | W-125 is new (founder, 2026-12-05) and is not in `docs/target-state/09-build-order.md` |

## Founder decisions (2026-12-05)

| Question | Decision |
|---|---|
| Conversion | Core changes the type with an effective date, records it and publishes an event (W-125.12). Payroll reacts here |
| Before the date | The person is a consultant: paid by bill, TDS under Form 140, kept out of the pay run |
| From the date | The person is staff: salary, PF/ESI/PT and salary TDS start on that date |
| Future date (2026-12-05) | **Allowed** (W-125.12). Payroll acts when the change is recorded: the payee's close date is set ahead, and every date test reads by date, so nothing waits for the day. A planned change can be cancelled before its date; payroll then reopens the payee |
| Service (2026-12-05) | Consultant time does **not** count as service. Gratuity and leave encashment count from the switch date (row 5); leave in core does the same (W-125.12) |
| Employee → consultant (2026-12-05) | **Not allowed**; normal exit, then a payee (W-125.12 rule 4) |

## 1. Problem

Payroll has no idea that a person changed from consultant to employee. The pay run counts a person as employed from `dateOfJoining` (`code/backend/payroll/src/main/java/com/infinevo/payroll/payrun/PayRunComputationServiceImpl.java:468-485`), the tax projection starts there too (`payroll/taxcalc/engine/SalaryProjection.java:54-55`, fed by `taxcalc/TaxInputAssembler.java:268,295`), and the consultant's payee record (W-125.6) would stay open. For a consultant engaged in 2024 and converted on 15 December 2026, payroll would treat December 1-14 and the months before as salaried time, and bills could still be raised after the date.

## 2. Scope

**In scope**

| # | What |
|---|---|
| 1 | **Listen** to core's conversion event, sent when the change is recorded, for a past, today's or future date. Act only when the old nature is not paid by salary and the new one is (`NON_EMPLOYEE`/`NON_EXEC_DIRECTOR` → `EMPLOYEE`/`APPRENTICE`). Synchronous, in core's transaction, tenant bound from the event — the pattern of `payroll/scheduled/EmployeeTerminatedListener.java:16-46`. A refusal rolls the conversion back with payroll's message |
| 2 | **Refuse a date inside a closed month**: if a regular run whose period contains or follows the date is approved or paid, the conversion is refused: "Pay for 2026-11 is already approved. Pick a date in an open month." |
| 3 | **Close the payee** linked to the person (W-125.6, by `employee_id`): `closed_on` = the day before the date, which may be in the future. Bills for periods from the date (dated on or after it) are refused by W-125.7's closed-payee check; bills up to `closed_on` stay allowed and payable; the TDS ledger and the Form 131 for the quarter are untouched |
| 4 | **Statutory profile**: write the defaults of the event's `toTypeId` through W-125.15 (PF, EPS, ESI, PT, LWF ticks), so a planned change gets the new type's defaults although the stored type has not flipped yet; UAN, PF and ESI numbers kept. HR can change them after. Without W-125.15 built, this step is skipped |
| 5 | **Salary start date** = the later of `dateOfJoining` and the conversion date (`employeeSince`, planned changes included). One helper, `payrun/SalaryStart`, used by: pay run days outside employment (`PayRunComputationServiceImpl.java:468-485`), tax projection (`TaxInputAssembler.java:268`), months completed for periodic earnings (`payrun/StructureLineContributor.java:117`, `PeriodicEarningRule.java:39-44`), **gratuity service** (`gratuity/GratuityServiceImpl.java:287`, which the settlement reaches through `SettlementDrafter.java:215`) and **leave encashment service years** (`settlement/SettlementDrafter.java:160`). The gratuity calculation itself is unchanged; only its start date moves |
| 5a | **Cancel**: listen to `EmploymentTypeChangeCancelledEvent` (W-125.12) for the same nature pair. Reopen the payee closed by row 3 (`status` `ACTIVE`, `closed_on` cleared), refused if the person has another open payee. The statutory profile and any salary version dated from the planned date stay as saved; they are not paid, because W-125.3 keeps the person out of the pay run while their nature is non-employee |
| 6 | **Pay run inclusion by date**: W-125.3's skip switches from the current nature to `natureOn(period end)`, so the conversion month is included and paid from the date (row 5), earlier months stay skipped |
| 7 | **Salary version guard**: a salary version effective before the conversion date is refused (`salary/EmployeeSalaryServiceImpl.java:235-279`): "Salary can start on or after 15 Dec 2026, the date this person became an employee." |
| 8 | **Salary tab note**: "Converted from Consultant on 15 Dec 2026. Salary and statutory deductions start on that date." Before a planned date: "Becomes an employee on 15 Dec 2026. Salary and statutory deductions start on that date." HR can set up the salary ahead, effective from that date |

Salary TDS needs no step of its own: saving the first salary version publishes `SalaryVersionChangedEvent` (`EmployeeSalaryServiceImpl.java:247,279`), which creates the tax record (`taxcalc/recalc/TaxRecalculationListener.java:66-90`), and the projection starts at the salary start date (row 5). Consultant fees are not salary, so nothing goes to Form 122 (previous salary).

**Out of scope**: the reverse (employee → consultant), not allowed (founder, 2026-12-05) and refused by W-125.12; leave service and timesheets (core, W-125.12); the gratuity rule itself, which stays as it is (W-125.14); arrears for days in a closed month.

## 3. What payroll needs from core (contract for W-125.12)

| Item | Shape | Used for |
|---|---|---|
| Event | `EmploymentTypeChangedEvent(tenantId, employeeId, changeId, fromTypeId, toTypeId, fromNature, toNature, effectiveDate, actor)`, published inside the transaction that records the change, once per change, also for a future date (W-125.12 §4), beside `core/employee/EmployeeTerminatedEvent.java:12` | Rows 1-4 |
| Event | `EmploymentTypeChangeCancelledEvent(tenantId, employeeId, changeId, fromNature, toNature, effectiveDate, actor)`, published inside the cancel transaction (W-125.12 §4) | Row 5a |
| Read | `EmploymentTypeHistoryQuery.changesBetween(tenantId, from, to)` (W-125.12 §4). Payroll reads it once per run (`from` = the earliest joining date among the run's employees, `to` = period end) and takes, per employee, the latest change into a salary-paid nature: that is the conversion date. Cancelled changes are never returned | Rows 5, 7 |
| Read | `EmploymentTypeHistoryQuery.employeeSince` and `plannedChange` (W-125.12 §4) | Rows 5 (gratuity, one employee), 8 |
| Read | `EmploymentTypeHistoryQuery.natureOn(tenantId, employeeId, date)` (W-125.12 §4) replaces W-125.3's current-nature read with the nature on the period's last day | Row 6 |

These are W-125.12's names. Payroll needs nothing more from core. W-125.12 refuses employee → consultant (its rule 4), so payroll handles one direction only.

## 4. Backend changes

| Module | File | Change |
|---|---|---|
| payroll | `payee/EmployeeConvertedListener.java` (new) | Rows 1-4 and 5a |
| payroll | `payee/PayeeService` (W-125.6) | `closeForEmployee(employeeId, lastDay)` (`lastDay` may be future); `reopenForEmployee(employeeId)` |
| payroll | `payrun/SalaryStart.java` (new) | Later of joining and `employeeSince`; read once per run in batch, or for one employee |
| payroll | `PayRunComputationServiceImpl`, `StructureLineContributor`, `TaxInputAssembler`, `gratuity/GratuityServiceImpl.java:287`, `settlement/SettlementDrafter.java:160` | Use `SalaryStart` (row 5) |
| payroll | `salary/EmployeeSalaryServiceImpl.java` | Row 7 guard on create and update |
| payroll | `payrun/PayRunInclusionServiceImpl.java` | Row 6: the batch `natureOn(tenantId, employeeIds, period end)` instead of the current nature, one query per run (W-125.12 §4) |

## 5. Frontend changes

| Area | Change |
|---|---|
| Employee › Salary tab | Row 8 note (`code/frontend/src/payroll/salary/SalaryTab.jsx`); the error from row 7 shown on the effective-date field |

## 6. Database changes

| Migration | Tables | Tenant-aware? | Reversible? |
|---|---|---|---|
| none | none (uses W-125.6's payee close columns and W-125.12's history) | — | — |

Standing rules: creates no table, so no new `tenant_id` or RLS; no Flyway script; no money stored; no index; nothing destructive.

## 7. Tests

| Type | Covers |
|---|---|
| Unit `SalaryStartTest` | No conversion → joining date; conversion after joining → conversion date; planned (future) conversion → its date; cancelled → joining date |
| Unit `EmployeeConvertedListenerTest` | Consultant → employee closes the payee and applies the `toTypeId` defaults; recorded on 2026-12-05 for 2026-12-15 → `closed_on` 2026-12-14, a bill dated 2026-12-10 still allowed; cancel event reopens the payee; employee → employee does nothing; approved run after the date → refused; tenant rebound and restored |
| Integration `ConsultantConversionPayRunIT` | Consultant joined 2024, converted 2026-12-15 (recorded ahead, before the core job has flipped the stored type), salary from 15th: November run skips them, December run pays 17 of 31 days (fixed basis), payee closed on 14th, a bill dated 16th refused |
| Unit `GratuityServiceTest`, `SettlementDrafterTest` | Consultant joined 2020, converted 2023-01-01, exit 2026-12-31: gratuity and leave encashment service count from 2023-01-01 (3 completed years, not 6) |
| Unit `TaxInputAssemblerTest` | Projection starts in December |
| Frontend `SalaryTab.test.jsx` | Note shown with a conversion date; "Becomes an employee on" shown for a planned date |

## 8. Verification

```
cd code/backend
mvn -pl payroll -am test -Dtest='SalaryStartTest,EmployeeConvertedListenerTest,ConsultantConversionPayRunIT,GratuityServiceTest,SettlementDrafterTest,TaxInputAssemblerTest,PayRunInclusionIT' -Dsurefire.failIfNoSpecifiedTests=false
  → Tests run: …, Failures: 0, Errors: 0 … BUILD SUCCESS
mvn -pl app -am test -Dtest=HelpArticlesMatchTheMenuTest -Dsurefire.failIfNoSpecifiedTests=false
  → BUILD SUCCESS
cd ../frontend
npx vitest run src/payroll/salary/SalaryTab.test.jsx
  → all passed
```

## 9. AI helper

| Step | What the helper brings |
|---|---|
| Conversion | The action itself, behind Confirm, belongs to W-125.12 (core). Payroll's refusal message (row 2) is what the Confirm card shows when it fails |
| Salary tab | **Help**: one paragraph in `core/src/main/resources/help/articles/assign-salary.md` on salary after a conversion. No new read tool: the salary read tool already gives the salary versions and their dates |

## 10. Risks

| Risk | Mitigation |
|---|---|
| A payroll failure blocks the conversion | Intended: the two must agree. The message names the reason |
| Conversion month projected as a full month of salary | `SalaryProjection` counts the month from the version in force (`SalaryProjection.java:66-80`); tax is re-spread each month, so the over-projection corrects itself |
| W-125.6 has no close date on a payee | Add it in W-125.6's migration; this ticket assumes it |
| A planned conversion is cancelled after HR set up the salary | The salary version stays but is not paid: the person's nature is non-employee, so W-125.3 skips them |

No GAP_INVENTORY item overlaps.

## 11. Rollback

Revert the code. Payees already closed stay closed (reopen in the payee screen); profiles written stay as saved.
