# Feature: 20% floor on salary TDS when PAN is missing or invalid

| Field | Value |
|---|---|
| **Feature ID** | W-125.4 |
| **Owner** | |
| **Apps touched** | payroll backend (TDS spread, pay run TDS line, settlement tax, Form 138 PAN check), frontend (TDS card on the Salary tab), help article |
| **Status** | Ready |
| **Approved by** | Founder, in chat 2026-12-05 |
| **Depends on** | — |
| **Build order** | W-125 is new (founder, 2026-12-05) and is not in `docs/target-state/09-build-order.md` |

## Founder decisions (2026-12-05)

| Question | Decision |
|---|---|
| No-PAN rate | 20%. For salary: the higher of the employee's average rate and 20% (s.397(2), old s.206AA) |
| Salary returns | Form 138 and Form 130 do not change; this makes Form 138's reason code C true |

## 1. Problem

Form 138 reports an employee with no valid PAN as `PANNOTAVBL` with reason code C, "deduction at a higher rate" (`code/backend/payroll/src/main/java/com/infinevo/payroll/compliance/form24q/Form24QAnnexure1ServiceImpl.java:195-213`). But the monthly TDS never looks at PAN: it spreads the annual tax at slab rates (`payroll/tds/TdsSpread.java:48-70`, `payroll/tds/TaxLineContributor.java:140-150`). The file says "higher rate"; the money says slab rate.

PAN is now mandatory on save and checked against `[A-Z]{5}[0-9]{4}[A-Z]` (`code/backend/core/src/main/java/com/infinevo/core/employee/detail/EmployeeIdentificationServiceImpl.java:58`; `docs/trackers/DEV-TRACKER.md:1130`). So this hits only older and migrated records that were never re-saved. The fix is still needed: those records are in live returns.

## 2. Scope

**In scope**

| # | What |
|---|---|
| 1 | **The rule.** With no valid PAN and an annual tax above zero, the tax to deduct for the year is the higher of the annual tax and 20% of the annual taxable income. With an annual tax of zero (income below the limit, or rebate), nothing is deducted, as today |
| 2 | **Valid PAN** = present and matching `^[A-Z]{5}[0-9]{4}[A-Z]$` after trim and upper case, the test Form 138 uses (`Form24QAnnexure1ServiceImpl.java:49,196-203`; `Form24QAnnexure2ServiceImpl.java:49,169-177`). One shared class `tds/PanCheck` replaces the two copies, so the file and the deduction can never disagree |
| 3 | **Where it applies**: the pay run TDS line (`TaxLineContributor.java:145`), the officer's TDS card spread (`EmployeeTdsServiceImpl.java:259,262`), and the full and final settlement's tax for the year (`settlement/SettlementTaxCalculator.java:244-247`) |
| 4 | **The stored record is not changed.** `payroll.employee_tds.annual_tax` (`tds/EmployeeTds.java:37-38`) stays the real tax on the income, so Form 130 Part B and Annexure II keep showing it. Only the amount spread is raised |
| 5 | **Inoperative PAN** (not linked to Aadhaar): **no flag exists** — `core.employee_identification` holds only `pan_number` (`EmployeeIdentification.java:60-61`) and nothing in code reads a PAN status. This ticket treats a well-formed PAN as valid. Whether the 2025 Act carries over Circular 3/2023 is unverified (research note, `tds_law_2026.md:74,82`). W-125.6 gives payees a `pan_inoperative` flag; employees get the same only if the founder wants it (a core field, a later ticket) |
| 6 | **Card and AI show it**: `TdsSpread` gains `noPanFloor` (boolean) and `amountToDeduct`; the TDS card (`code/frontend/src/payroll/salary/EmployeeTdsCard.jsx`) shows "No valid PAN: deducted at 20%" |
| 7 | **Off switches still win**: no line when TDS is off for the company or the employee (D-141, `TaxLineContributor.java:185-193`) |

**Out of scope**: an inoperative-PAN flag (needs a core field and a source of truth); the 20% rule for non-salary payments (W-125.7); changing Annexure II or Form 130.

## 3. Flow

```
record = active EmployeeTds → pan = EmployeeIdentificationService.find(employee).panNumber()
target = PanCheck.valid(pan) || annualTax == 0 ? annualTax : max(annualTax, 0.20 × annualTaxableIncome)
TdsSpread.of(target, deductedSoFar, …) → monthly share   (pay run, card, AI tool)
settlement: taxForYear = same rule on the leaver's computation
```

## 4. Backend changes

| Module | File | Change |
|---|---|---|
| payroll | `tds/PanCheck.java` (new) | `valid(String pan)`; pattern held once |
| payroll | `tds/NoPanFloor.java` (new) | `BigDecimal target(BigDecimal annualTax, BigDecimal taxableIncome, boolean panValid)`; `0.20` as a `BigDecimal` constant, result at scale 4 like the record (`EmployeeTds.java:34-38`) |
| payroll | `tds/TaxLineContributor.java` | After `deductsTds` (`:117`), read the PAN through `EmployeeIdentificationService` (core, already used by payroll, `Form24QAnnexure1ServiceImpl.java:197`) and spread the target |
| payroll | `tds/EmployeeTdsServiceImpl.java` | `spread()` (`:245-263`) uses the target and sets the flag |
| payroll | `tds/TdsSpread.java` | Two new fields; `of` unchanged in shape for callers that pass the target |
| payroll | `settlement/SettlementTaxCalculator.java` | `taxForYear` through `NoPanFloor` with `computation.taxableIncome()`; workings gain `noPanFloor` |
| payroll | `compliance/form24q/Form24QAnnexure1ServiceImpl.java`, `Form24QAnnexure2ServiceImpl.java` | Use `PanCheck`; no output change |
| payroll | `tds/EmployeeTdsResponse.java` | Carry `noPanFloor` and the amount to deduct to the card |

The PAN is read once per employee in the run, only for employees who get a TDS line. Payroll reads core only.

## 5. Frontend changes

| Area | Change |
|---|---|
| Salary tab › TDS card | A warning line when `noPanFloor` is true: "No valid PAN on the employee record: TDS is at least 20% of taxable income. Add the PAN to return to the normal rate." |

## 6. Database changes

| Migration | Tables | Tenant-aware? | Reversible? |
|---|---|---|---|
| none | none | — | — |

Standing rules: creates no table; no Flyway script; money in `BigDecimal`/`Money` at scale 4, the 20% as `new BigDecimal("0.20")`, never `double`; no index; nothing destructive.

## 7. Tests

| Type | Covers |
|---|---|
| Unit `NoPanFloorTest` | Annual tax 30,000 on income 6,00,000, no PAN → 1,20,000; average rate already above 20% → unchanged; annual tax 0 → 0; valid PAN → unchanged |
| Unit `PanCheckTest` | null, blank, lower case trimmed, 9 characters, valid |
| Unit `TdsSpreadTest`, `TaxLineContributorTest` | Monthly share spreads the target; flag set; company or employee switch off → no line |
| Unit `SettlementTaxCalculatorTest` | Leaver with no PAN: balance against the floored tax |
| Unit `Form24QAnnexure1ServiceTest`, `Form24QAnnexure2ServiceTest` | Unchanged output with `PanCheck` |
| Integration `PayRunTaxLineIT` | Employee with PAN cleared in the database: TDS line equals (20% × taxable income − deducted) ÷ months left |
| AI `EmployeeTdsAiToolTest`, `TdsExplanationTest` | Result carries `noPanFloor`; explanation states the rule |
| Frontend `EmployeeTdsCard.test.jsx` | Warning shown only with the flag |

## 8. Verification

```
cd code/backend
mvn -pl payroll -am test -Dtest='NoPanFloorTest,PanCheckTest,TdsSpreadTest,TaxLineContributorTest,SettlementTaxCalculatorTest,Form24QAnnexure1ServiceTest,Form24QAnnexure2ServiceTest,PayRunTaxLineIT,EmployeeTdsAiToolTest,TdsExplanationTest' -Dsurefire.failIfNoSpecifiedTests=false
  → Tests run: …, Failures: 0, Errors: 0 … BUILD SUCCESS
cd ../frontend
npx vitest run src/payroll/salary/EmployeeTdsCard.test.jsx
  → all passed
```

## 9. AI helper

| Step | What the helper brings |
|---|---|
| TDS card | **Read tool**: `payroll.employee_tds` (`ai/EmployeeTdsAiToolProvider.java:53,199-215`) adds `noPanFloor`; `TdsExplanation` (`ai/TdsExplanation.java`) adds one rule line: "With no valid PAN, TDS is at least 20% of taxable income." |
| Help | One paragraph in `core/src/main/resources/help/articles/employee-tds.md` |
| Action | None: the fix is to add the PAN on the employee record, which HR does on the identification section |

## 10. Risks

| Risk | Mitigation |
|---|---|
| A sudden large deduction for an old record with no PAN | The card warns before the run; the pay run review shows the TDS jump. HR adds the PAN and the next run spreads the lower tax |
| Salary no-PAN rule under the 2025 Act is unverified (`tds_law_2026.md:230,244`) | The rule sits in one class; a confirmed change is a one-line edit |
| Over-deduction in the year | Refunded through the employee's return; the stored annual tax stays the true figure |

No GAP_INVENTORY item overlaps.

## 11. Rollback

Revert the code. No data changes; the next run spreads the plain annual tax again.
