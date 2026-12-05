# Feature: Non-employees kept out of the salary pay run

| Field | Value |
|---|---|
| **Feature ID** | W-125.3 |
| **Owner** | |
| **Apps touched** | payroll backend (pay run inclusion), frontend (pay run employee list, dashboard label), help article |
| **Status** | Ready |
| **Approved by** | Founder, in chat 2026-12-05 |
| **Depends on** | W-125.1 (employment type master with a nature, and the core read port) |
| **Build order** | W-125 is new (founder, 2026-12-05) and is not in `docs/target-state/09-build-order.md` |

## Founder decisions (2026-12-05)

| Question | Decision |
|---|---|
| Who is kept out | A person whose employment type has nature `NON_EMPLOYEE` or `NON_EXEC_DIRECTOR`. `EMPLOYEE` and `APPRENTICE` stay in |
| Consultant | `CONSULTANT` seeds as `NON_EMPLOYEE`. A consultant keeps a person record, login and timesheets; they are paid by bills (W-125.7), not by the pay run |
| Contract staff | `CONTRACT` stays `EMPLOYEE` and is paid by the pay run; a company may switch it to `NON_EMPLOYEE` |

## 1. Problem

The pay run takes every employee employed in the month (`code/backend/payroll/src/main/java/com/infinevo/payroll/payrun/PayRunServiceImpl.java:345-348`) and includes anyone with a salary in force and a bank section (`PayRunInclusionServiceImpl.java:186-198`). Nothing in payroll reads the employment type: the type lives only on `core.employee_employment` (`code/backend/core/src/main/java/com/infinevo/core/employee/detail/EmployeeEmployment.java:83-84`) and `EmployeeResponse` does not carry it. So a consultant with a salary is paid as staff, with salary TDS, PF and ESI.

## 2. Scope

**In scope**

| # | What |
|---|---|
| 1 | New skip reason `NOT_AN_EMPLOYEE` in `SkipReason` (`payrun/SkipReason.java:7-19`). `payroll.employee_payrun.skip_reason` is `VARCHAR(32)` with no `CHECK` on its values (`code/backend/migration/src/main/resources/db/migration/payroll/V056__employee_payrun.sql:12`, `V285__payrun_final_settlement.sql:25`), so no migration |
| 2 | Regular run: in `PayRunInclusionServiceImpl.decide` (`:61-89`), right after `isConsidered`, an employee whose nature is not paid by salary is `SKIPPED` with `NOT_AN_EMPLOYEE`, before the settlement and hold checks |
| 3 | Off-cycle run for named employees (`forNamed`, `:153-175`) and settlement inclusion (`forSettlement`, `:125-150`): the same skip |
| 4 | One read per run, not per employee: the natures of all considered employees in one call to the core read port |
| 5 | Nature is the current one (W-125.1 has no history); W-125.13 makes it the nature on the period's last day. No type (the column is nullable, `V154__employee_profile_columns.sql:17-23`) counts as `EMPLOYEE`, as today |
| 6 | Screen labels: `formatSkipReason` (`code/frontend/src/payroll/payrun/RunEmployees.jsx:13-27`) and `SKIP_REASON` (`code/frontend/src/payroll/dashboard/labels.js:18-23`) say "Not an employee (paid by bill)" |

**Out of scope**: stopping HR from saving a salary for a consultant (the run skips them; a Salary-tab warning can come later); date-aware nature inside a month (W-125.13); paying consultants (W-125.7).

## 3. Flow

```
New run → listEmployedBetween → naturesOf(tenant, ids) [core, one read]
        → per employee: isConsidered → nature not salary-paid? SKIPPED NOT_AN_EMPLOYEE
                                    → else SETTLED / HELD / NO_SALARY / NO_BANK / INCLUDED as today
```

## 4. Backend changes

| Module | File | Change |
|---|---|---|
| core (from W-125.1) | `org/EmploymentNatureQuery` | `naturesOf(tenantId, Collection<UUID>)`, one query for the run (W-125.1 §4). Payroll treats `EMPLOYEE` and `APPRENTICE` as paid by salary. This ticket adds nothing to core. Once W-125.12 lands, W-125.13 swaps in its date-aware `natureOn` |
| payroll | `payrun/SkipReason.java` | `NOT_AN_EMPLOYEE` |
| payroll | `payrun/PayRunInclusionServiceImpl.java` | Inject the port; skip as in §2 rows 2-3; a missing entry means `EMPLOYEE` |
| payroll | `payrun/PayRunInclusionService.java` | Javadoc of the skip order |

Payroll reads core only, through the port: no module boundary is crossed.

## 5. Frontend changes

| Area | Change |
|---|---|
| Payroll › Pay run | `RunEmployees.jsx` and `dashboard/labels.js` gain the label; their tests gain one case each |

## 6. Database changes

| Migration | Tables | Tenant-aware? | Reversible? |
|---|---|---|---|
| none | none | — | — |

Standing rules: creates no table, so no new `tenant_id` or RLS policy; no Flyway script; no money; no index; nothing destructive.

## 7. Tests

| Type | Covers |
|---|---|
| Unit `PayRunInclusionRulesTest` | Consultant (NON_EMPLOYEE) skipped with `NOT_AN_EMPLOYEE` even with salary and bank; NON_EXEC_DIRECTOR skipped; APPRENTICE and no-type included; skip comes before `SETTLED` and `HELD_FOR_SETTLEMENT` |
| Unit `OffCycleInclusionRulesTest`, `FinalSettlementInclusionRulesTest` | Same skip on named and settlement inclusion |
| Integration `PayRunInclusionIT` | Two employees, one CONSULTANT: run created, one INCLUDED, one SKIPPED `NOT_AN_EMPLOYEE`; the port called once |
| Frontend | `RunEmployees.test.jsx`, `labels.test.js`: the new label |

## 8. Verification

```
cd code/backend
mvn -pl payroll -am test -Dtest='PayRunInclusionRulesTest,OffCycleInclusionRulesTest,FinalSettlementInclusionRulesTest,PayRunInclusionIT,PayRunAiToolProviderTest' -Dsurefire.failIfNoSpecifiedTests=false
  → Tests run: …, Failures: 0, Errors: 0 … BUILD SUCCESS
mvn -pl app -am test -Dtest=HelpArticlesMatchTheMenuTest -Dsurefire.failIfNoSpecifiedTests=false
  → BUILD SUCCESS
cd ../frontend
npx vitest run src/payroll/payrun/RunEmployees.test.jsx src/payroll/dashboard/labels.test.js
  → all passed
```

By hand: set one test employee's type to Consultant, create a run; the employee shows "Skipped — Not an employee (paid by bill)".

## 9. AI helper

| Step | What the helper brings |
|---|---|
| Pay run skip | **Read tool: none new.** The pay run read tool already lists skipped rows with the reason name (`code/backend/payroll/src/main/java/com/infinevo/payroll/ai/PayRunSummary.java:107-115`), so `NOT_AN_EMPLOYEE` reaches it unchanged |
| Help | One line in `core/src/main/resources/help/articles/run-payroll.md`: consultants and non-executive directors are skipped and paid by bill |
| Action | None: no pay run step is taken by the helper (W-114 rule) |

## 10. Risks

| Risk | Mitigation |
|---|---|
| A company paying consultants through the pay run today drops them from the next run | Before release, count employees with `employment_type = 'CONSULTANT'` and a salary in force per tenant (live DB job). If any, tell the founder: HR either changes their type or switches Consultant's nature to `EMPLOYEE` |
| One extra read per run | One batched call; no per-employee query |

No GAP_INVENTORY item overlaps.

## 11. Rollback

Revert the code. Rows already written with `NOT_AN_EMPLOYEE` stay as text and show the raw code (both label functions fall back to it); a draft run can be deleted and created again to include them. The next run decides afresh.
