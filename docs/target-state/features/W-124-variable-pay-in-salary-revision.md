# Feature: Variable pay in salary revision

| Field | Value |
|---|---|
| **Feature ID** | W-124 (parts .1 to .5) |
| **Owner** | Claude |
| **Apps touched** | payroll backend, frontend (salary drawer, Salary tab) |
| **Status** | .1 done (`cfc1e868`); .2 done (`31918181`); .4 done (`eee0ca78`); .5 done (`ead647b8`) |
| **Approved by** | Founder, in chat 2026-12-03 ("go ahead") |
| **Approved on** | 2026-12-03 |

## Parts

| Part | What | Flyway |
|---|---|---|
| **.1** | Payout months and an amount per month on a variable earning line; per-employee in-CTC switch; pay run pays the chosen months, no waiting period | V300 |
| .2 | "Up to ₹X, based on performance" note per line; HR sets the actual amount before a payout month's run; CTC keeps the planned figure; Salary tab shows planned vs paid | next free |
| ~~.3~~ | Dropped (founder 2026-12-03): scheduled earnings already pay outside CTC (Salary tab panel, W-73.6) and the .1 In CTC switch marks a bonus Outside CTC | none |
| .4 | Letter templates for all HR letters (in-app editor with letterhead, or uploaded Word), the salary revision letter as the first type; stored in the employee's documents and emailed as a link. Spec `W-124-4-letter-templates.md` | yes |
| .5 | AI helper explains a revision and the bonus plan; changes only behind Confirm (section 12) | none |

## Founder decisions (2026-12-03)

| Question | Decision |
|---|---|
| How is a variable bonus entered | Inside salary revision; months default from the frequency and are editable |
| Same amount each payout? | No, each month can have its own amount |
| In CTC | Component setting is the default; each employee line has its own switch that overrides it |
| Not in CTC | Shown outside CTC (like Arrear) |
| Waiting period (6 months for half-yearly, etc.) | None |
| Payout changed later | CTC stays, pay changes; no new version (.2) |
| 13 migrated employees with doubled bonus lines | Fixed after .1 deploys (founder 2026-12-03): yearly = the bonus the CTC holds; Jul = paid in Jul 2026, Jan = the rest |
| P084 (joined 2026-07-01, no July bonus) | January pays the full year, ₹1,00,000 |
| Paid vs to be paid | Salary tab, HR only (`payroll.salary.read`); employees see the bonus on the payslip (.2) |

## 1. Problem

A variable earning is entered as a monthly amount and paid by a fixed rule: half-yearly pays annual / 2 in Jan and Jul only after 6 months of service (`code/backend/payroll/src/main/java/com/infinevo/payroll/payrun/PeriodicEarningRule.java:42-56`). HR cannot pick the months, give different amounts, or keep one employee's bonus outside CTC while the component says in CTC (`EmployeeSalaryServiceImpl.java:800-813` takes `isIncludedInCtc` from the component only).

## 2. Scope (.1)

**In scope**

- `payroll.employee_earning` gains `payouts` (JSONB list of `{month, amount}`, month 1-12) and `is_included_in_ctc` (nullable override).
- Backfill: every line whose component is variable and frequency quarterly / half-yearly / yearly gets the default months (Jan-Apr-Jul-Oct, Jan-Jul, Jan) at annual / n each. Annual amounts are not changed; the 13 doubled lines are corrected by a one-off data fix after deploy (section 6).
- Save: a variable periodic line may send `payouts`; annual = sum of the amounts, monthly = annual / 12. A line that sends none keeps the old meaning (value is monthly) and is stored with the default months at annual / n.
- Save: a variable line may send `includedInCtc`; it decides whether the line counts toward CTC and balancing. A non-variable line sending an override that differs from its component is rejected.
- Pay run: a variable line with payouts pays the amount for the period's month, with no waiting period. Lines without payouts keep the old rule.
- Revise drawer: a variable periodic line shows month chips (default from frequency), an amount per chosen month, the yearly total, and an "In CTC" switch. Salary tab shows the months and amounts and marks a line outside CTC.

**Out of scope (.1)**: changing a payout without a revision (.2), the "up to" note (.2), the outside-CTC section with scheduled earnings (.3), letter (.4), AI (.5).

## 4. Backend changes

| File | Change |
|---|---|
| `salary/PayoutMonth.java` | New record `(int month, BigDecimal amount)` |
| `salary/EmployeeEarning.java` | `payouts` (JSON), `includedInCtc` (Boolean) |
| `salary/SalaryComponentItemRequest.java` | `payouts`, `includedInCtc` (old constructors kept) |
| `salary/SalaryComponentItemResponse.java` | `payouts`; `includedInCtc` is the effective value |
| `salary/SalarySplitCalculator.java` | `ComponentInput.plannedAnnual`; a FLAT line with it uses it as the annual amount |
| `salary/EmployeeSalaryServiceImpl.java` | Validate and resolve payouts and the override; store; default plan; response |
| `payrun/StructureLineContributor.java` | Pay by the line's payouts when it has them |

Validation: months 1-12, no repeats, at least one month, amounts 0 or more, FLAT only, only on a variable earning whose frequency is not monthly.

## 6. Database changes

| Migration | Tables | Tenant-aware? | Reversible? |
|---|---|---|---|
| `payroll/V300__employee_earning_payouts.sql` | `payroll.employee_earning` (2 nullable columns, backfill) | existing table, RLS unchanged | drop the two columns |

One-off data fix (not a migration, run through the migration job after deploy): the 13 half-yearly bonus lines of the migrated tenant get annual = the CTC room (half the stored line), monthly = annual / 12, payouts Jul = the Jul 2026 PAY_INPUT bonus, Jan = annual − Jul.

## 7. Tests

| Type | File | Covers |
|---|---|---|
| Unit | `SalarySplitCalculatorPeriodicTest` | planned annual, monthly = annual / 12, out-of-CTC line skipped by balancing |
| Unit | `StructureLineContributorPayoutsTest` | pays chosen month, nothing in others, no waiting, different amounts |
| Integration | `SalaryVersionIT` | save with payouts and override, response round trip, validation errors |
| Frontend | `payoutFrequency.test.js` | default months, totals |

## 9. Risks

| Risk | Mitigation |
|---|---|
| Removing the waiting period pays a new joiner the full bonus in the first payout month | Founder decision; HR edits the amount (.2) |
| Backfill pays the doubled migrated bonuses | One-off data fix after deploy, read-only preview first; CTC and Fixed Allowance unchanged |
| P084's plan (Jul 0, Jan 1,00,000) repeats in 2027 | HR resets it to Jan/Jul ₹50,000 after January (.2 can do it without a revision) |

## 10. Rollback

Revert the code; the two columns are nullable and ignored by the old code. The old pay-run rule applies again.

## 11. Part .2: paid vs to be paid

| Item | Built |
|---|---|
| HR Salary tab, **Variable pay** card | Per financial year (April-March): each payout month's planned amount, amount to pay, paid amount and status (Paid, In pay run, Not paid, To be paid). Needs `payroll.salary.read`; employees never see it (the portal shows payslips only) |
| Change one month | `PUT /api/v1/payroll/employees/{id}/salary/bonus-payouts/{componentId}/{YYYY-MM}` with `{amount}` (null = back to plan), `payroll.salary.manage`. Stored in the line's payouts as `payAmount` + `payPeriod`; applies to that month only, CTC keeps the plan, later years pay the plan. Refused for a past month, a month in an approved or paid run, a month the line does not pay in, a fixed earning |
| Read | `GET .../salary/bonus-payouts?financialYear=2026` |
| Paid | Earning lines of computed, approved and paid runs for the component; a line brought over from the old system (no component, code `BONUS`) matches by code. Each month reads the version in force on its last day, as the pay run does |
| "Up to ₹X, based on performance" | `employee_earning.up_to_amount` (V301); entered in Revise next to the In CTC switch; shown on the Variable pay card |
| Revise keeps HR's month amount | The drawer sends `payAmount`/`payPeriod` back with the plan |
| Monthly gross and take-home (founder, 2026-12-03) | Revise preview counts regular pay only: a variable line paid in set months is not spread as ÷ 12. PT and the ESI warning use that regular gross. Each payout month gets its own line: "In Jan: Bonus ₹25,000 paid this month, gross ₹X, take-home about ₹Y, before TDS" (`SalaryPreviewResponse.variableMonths`). CTC is unchanged |
| Paid months locked in Revise (founder, 2026-12-03) | The payout editor reads the Variable pay view for the financial year the version starts in. A month a pay run has paid or is paying shows "Paid Jul 2026 · ₹25,000" and cannot be changed or removed; a new yearly total is shared over the unpaid months only |

Tests: `BonusPayoutIT` (paid from a migrated line, change and reset January, refusals), `PayoutPlansTest`, `StructureLineContributorPayoutsTest` (HR amount pays only its month), `BonusPayoutsPanel.test.jsx`, `EmployeeSalaryPreviewTest.bonusInSetMonthsIsNotMonthlyGross`, the drawer's bonus-month test.

**Note for HR:** the bonus is now paid by the salary structure. Entering it again as a one-time payout in the pay run would pay it twice.

## 12. Part .5: AI helper

Founder "go ahead", 2026-12-03, on this list. The letter items moved here from `.4`.

| Tool or action | Needs | What it does |
|---|---|---|
| `payroll.explain_salary_revision` | `payroll.salary.read` | A named employee's version (latest, or by start date) against the live one before it: CTC, change in ₹ and %, each component up, down, added or removed, variable pay with months and "up to"; cancelled versions skipped |
| `payroll.variable_pay_status` | `payroll.salary.read` | The Variable pay card in words for one financial year: each month planned, to pay, paid, status, can still change |
| `payroll.propose_bonus_month_change` → `payroll.bonus_payout.set` | `payroll.salary.manage` | What one payout month pays, or back to plan, behind Confirm. Paid, in-run, past and not-a-payout months are refused before the card; Confirm calls the Change button's service, which checks again. No version, no pay run |
| `payroll.propose_salary_letter` → `core.letter.issue` | `core.letter.issue` and `payroll.salary.read` | Issue the salary revision letter for a version, default template unless named, signatory for this letter if given; checked with the service's `plan` before the card; not emailed |
| `payroll.propose_salary_letter_email` → `core.letter.send` | `core.letter.issue` and `payroll.salary.read` | Email the newest letter of the version: a 7-day link, not the file |
| `core.letter_fields` | `core.letter_template.manage` or `core.letter.issue` | Fields per letter type as `{{name}}`, table fields marked, and the steps for editor and Word templates |

- `payroll.bonus_payout.set` is added to `NoPayRunActionTest`'s allowed payroll actions, with the founder's date; it takes `BonusPayoutService` and `EmployeeService` only.
- New: `LetterIssueService.plan` (template, employee, signatory without making the file) and `get`; `NamedEmployee.one` and `label` made public for module tools.
- Starters: "Explain a salary revision", "When is an employee's bonus paid?" (payroll officer), "Which fields can a letter use?" (HR, Letter templates screen).
- Card links: bonus month and letters open the employee's page.
- Review (2026-12-03): the letter tools read salary versions, so they also need `payroll.salary.read`; an HR user without it is told so before anything is read. An employee removed between card and Confirm is a refusal, not a server error.
- Tests: `SalaryAiToolProviderTest` (14), `LetterAiTest` (7), `LetterIT` (plan and get), `actionLinks.test.js`, `AiStarterRegistryTest`, `NoPayRunActionTest`.

