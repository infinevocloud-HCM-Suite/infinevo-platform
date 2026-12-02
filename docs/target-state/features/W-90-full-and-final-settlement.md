# Feature: Full and final settlement

| Field | Value |
|---|---|
| **Feature ID** | `W-90` · `PAYROLL-SETTLEMENT` |
| **Owner** | Claude (`dev-claude-w90`); first drafted by mohit on `feature/mohit-branch-3-w90-fnf` |
| **Apps touched** | `code/backend/payroll`, `code/backend/core`, `code/backend/migration`, `code/frontend` (`src/payroll/settlement`, `src/core/leave`) |
| **Needs** | `W-91` gratuity (on `main`, `f56e5eb9`) |
| **Needed by** | `W-103` exit process |
| **Status** | In build |
| **Blocked by** | nothing. No CA wait (founder 2026-11-25): the CA checks the first real settlement |

This one file replaces mohit's four drafts (`W-90-1` to `W-90-4`). The work is built in four parts on one branch, each its own commit.

| Part | What it delivers |
|---|---|
| `W-90.1` | Leave encashment: which leave types can be encashed, the day rate, the tax-free part |
| `W-90.2` | Notice pay and notice recovery |
| `W-90.3` | The settlement: lines, HR's choices, final TDS, approval, payment through a pay run |
| `W-90.4` | Screens, the leaver's own page, the AI helper |

---

## 1. Problem

When an employee leaves, the last pay is worked out by hand: unused leave, gratuity, notice, recoveries and the tax balance for the year. Nothing on `main` does this. The monthly run pays the days worked in the exit month and stops there.

## 2. Founder decisions (2026-12-01)

| # | Decision |
|---|---|
| 1 | HR chooses every line of a settlement: each can be switched off or its amount changed, with a reason. Nothing is forced |
| 2 | Last month's salary: HR chooses per person. The monthly run pays it, or it is held and paid inside the settlement |
| 3 | Leave encashment day rate is a company setting: `(Basic + DA) / 30` (default), `(Basic + DA) / 26`, `Gross / 30` |
| 4 | Notice day rate is a company setting: `Gross / 30` (default), `Basic / 30`. HR can waive |
| 5 | Recoveries above dues: the settlement shows "Amount to recover from employee", pays nothing, and can still be approved |
| 6 | A notice recovery is taken after tax. It does not reduce taxable salary |
| 7 | The year's tax balance is worked out for a leaver. Tax already deducted in excess is shown, not paid back |
| 8 | Roles as for pay runs. Prepare and pay: payroll officer, tenant admin. Approve: finance, tenant admin. HR: view |
| 9 | The leaver can read their own settlement statement and final payslip |
| 10 | The employee is marked `TERMINATED` by the exit process (`W-103`), not by payroll. A settlement can be started for someone already `TERMINATED` |
| 11 | A warning when company assets are not returned (once `W-111` is on `main`); an optional asset-recovery line |
| 12 | Company TDS switch off: no TDS line, and the statement says so |

## 3. How it works

```
Payroll officer --> Start settlement (employee, last working day, reason, resignation date, hold last salary?)
                --> System drafts the lines: leave encashment, gratuity, notice, open recoveries, final TDS
                --> Officer switches lines off, changes amounts, adds lines; each change carries a reason
Finance         --> Approve
                --> System creates a FINAL_SETTLEMENT pay run for this one employee, carrying the lines
Payroll officer --> Lock, compute, approve and pay that run as any pay run (payslip, bank file)
                --> Run PAID  => settlement PAID, gratuity record PAID, leave balance reduced
                --> Run CANCELLED => settlement back to DRAFT
```

**Why a pay run.** Form 16, TDS year-to-date, the PF ECR file, the bank file and the payslip all read pay-run lines. A settlement paid any other way would be missing from every one of them.

| Rule | Behaviour |
|---|---|
| Settlement states | `DRAFT` → `APPROVED` → `PAID`. Only a `DRAFT` can be cancelled (`DRAFT` → `CANCELLED`). An `APPROVED` settlement is taken back by cancelling its pay run, which is allowed while the run is `DRAFT`, `LOCKED`, `COMPUTED`, `FAILED` or `APPROVED`; the settlement then returns to `DRAFT`. One live settlement per employee |
| Who sets a state | Always the server. No request carries a status or an approver |
| Editing | Lines change only in `DRAFT`. "Recalculate" rebuilds the system lines and keeps HR's switches, amounts and added lines |
| Held salary | The regular run skips the employee for the exit month (`HELD_FOR_SETTLEMENT`). The settlement run then pays the structure pro rata with PF, ESI and PT, by the same code as a regular run |
| Hold released | Cancelling, switching the hold off, or moving the last working day to another month puts the employee back in the monthly run while that run is `DRAFT`. Once it is locked: the header change is refused with `409` ("The monthly run for <Month Year> has already left this person out, so the salary must stay in this settlement."); a cancel still goes through, stores `unpaid_salary_month`, and the page and the list row warn that the month must be paid by an off-cycle run or a new settlement |
| Salary not held | The settlement run pays only the settlement lines. The statement shows the exit month's regular run as a reference line |
| Monthly run after approval | Once the settlement is `APPROVED` or `PAID` with its tax line on, a regular run for the exit month or a later month of that year deducts no new TDS; its row says "Final tax was settled in the full and final settlement". The exit-month run keeps only the TDS it had already deducted at approval (`exit_month_run_tds`), which the final tax was net of |
| Leaver not yet `TERMINATED` | With an `APPROVED` or `PAID` settlement, a regular run whose period starts after the last working day skips the employee (`SETTLED`, also checked when the run is locked; not someone whose joining date is after that day), and the exit-month run pays to the last working day when the record has no termination date |
| Exit month paid twice | Refused: salary cannot be held when a regular run for the exit month already includes the employee and is past `DRAFT` |
| Net below zero | All included lines go to the run in full; the run's net may be negative. On the settlement, net payable is 0 and the difference is stored as `recoverable_from_employee` ("recoverable from employee") |
| Tax changed before approval | Approval works the final tax out again. If the tax figure or the tax note differs from what is saved, the new figures are saved (an amount HR set stays), the settlement stays `DRAFT`, no pay run is created, and the answer is `409`: "The tax figure changed since this settlement was last worked out. Review it and approve again." |
| Leave changed before approval | Approval reads the leave balance again. If any encashed leave type now holds fewer days than the line was drafted with, the lines are drafted again and saved, the settlement stays `DRAFT`, and the answer is `409`: "The leave balance changed since this settlement was last worked out. Review the leave line and approve again." |
| Undoing an approval | An `APPROVED` settlement is undone by cancelling its pay run, which returns it to `DRAFT` |
| Dates | Last working day must not be before the joining date. Resignation date is optional and must not be after the last working day |

## 4. The lines

One row per line in `payroll.fnf_settlement_line`. `system` lines are drafted by the server; `manual` lines are added by HR.

| Code | Kind | Drafted from | Taxable |
|---|---|---|---|
| `LEAVE_ENCASHMENT` | Earning | Remaining days of each encashable leave type × the day rate | The part above the tax-free limit |
| `GRATUITY` | Earning | `GratuityService.estimateGratuity` (`W-91`) | The part above the tax-free limit |
| `NOTICE_PAY` | Earning | Company ended the employment without full notice: unserved days × day rate | Yes |
| `NOTICE_RECOVERY` | Deduction | Employee left before the notice ended: unserved days × day rate | After tax |
| `DEDUCTION_RECOVERY` | Deduction | Not drafted. HR adds advance, loan, asset or other recoveries, each with a type and reason | After tax |
| `OTHER_EARNING` | Earning | Not drafted. HR adds bonus, incentive or other dues, and says whether each is taxable | As HR says |
| `FINAL_TDS` | Deduction | §6 | — |

Each line stores the drafted amount, the amount in force, `is_included`, the reason for any change, and who changed it. The workings (days, rate, limits) are stored as JSON beside it so the statement can show them.

## 5. Calculations

| Item | Rule |
|---|---|
| Encashable leave | New flag `core.leave_type.is_encashable`, off by default. Only flagged types are drafted. Days = remaining days on the last working day. An expired balance (leave type switched off or past its Valid To) and a balance of zero or less are skipped |
| Leave day rate | Company setting (decision 3), on the salary in force on the last working day. Variable earnings are left out of gross, as in `W-91` |
| Leave tax-free part | Least of: the amount; ₹25,00,000 less any encashment exemption declared from a previous employer; 10 months' average salary; cash value of at most 30 days per completed year of service. Death: wholly tax-free |
| Required notice | `EmployeeEmployment.noticePeriodDays`; HR may change it on the settlement |
| Served notice | Days from the resignation date to the last working day. No resignation date: nothing is drafted and the statement says why |
| Notice direction | Reason `RESIGNATION`: shortfall is a recovery. Reason `TERMINATION`: shortfall is notice pay. Other reasons: nothing drafted |
| Notice day rate | Company setting (decision 4) |
| Gratuity | The `W-91` estimate. On approval a gratuity record is created; on payment it becomes `PAID`; on cancel it is cancelled |
| Money | `BigDecimal`, scale 2, `HALF_UP` |

## 6. Final TDS

| Step | Rule |
|---|---|
| 1 | Company TDS switch off, or the employee is not TDS-applicable: no line; the statement carries a note |
| 2 | Income for the year = the taxable salary in force for each month from April (or the joining month) to the last working day, the exit month by calendar days, held or not + prior-employer income declared + the taxable settlement lines. The months are projected from the salary structure; pay-run lines are not read yet, because no shared "taxable salary paid in a month" figure exists. Everything else built month by month from the salary is cut at the last working day the same way: the Basic and HRA behind the house-rent exemption (so rent counts only for those months), the structure's employee PF, and professional tax. The workings name what was cut |
| 3 | Tax on that income, by the employee's regime and verified declarations, through the existing tax calculator |
| 4 | Balance = that tax − TDS in this year's computed, approved and paid runs and imported months. Prior-employer TDS declared is already taken off inside step 3. The balance is worked out again at approval: when the figure or the tax note has changed, the new figures are saved and the approval is refused (§3) |
| 5 | Balance > 0: a `FINAL_TDS` line. Balance ≤ 0: no line; the excess is shown as "claim in your own return" |
| 6 | HR may override the amount with a reason, like any line |
| Approximations | Two figures are estimates, which is why step 6 exists. (a) The structure's employee PF and professional tax are scaled by the months employed in the year, not read from what was deducted. (b) Income before the exit month is the salary structure's projection for each month, not pay-run actuals (step 2) |

The settlement run's TDS line is written with source `TAX` and code `TDS`, so Form 16 and year-to-date pick it up.

## 7. Database changes

| Migration | Change |
|---|---|
| `core/V281__leave_type_encashable.sql` | `core.leave_type.is_encashable BOOLEAN NOT NULL DEFAULT false` |
| `core/V282__pay_input_settlement_kinds.sql` | `core.pay_input.kind` also accepts `EXEMPT_PAYOUT` (earning, not taxable) and `TAX_DEDUCTION` (deduction, source `TAX`) |
| `payroll/V283__fnf_settlement.sql` | The three fnf tables: `payroll.fnf_setting` (one row per tenant: `leave_day_rate`, `notice_day_rate`), `payroll.fnf_settlement`, `payroll.fnf_settlement_line`; all with `tenant_id` and RLS |
| `core/V284__fnf_permissions.sql` | Actions and grants, §8 |
| `payroll/V285__payrun_final_settlement.sql` | `payroll.payrun.run_type` also accepts `FINAL_SETTLEMENT`, and the two payrun columns `settlement_last_day` and `settlement_includes_salary` |
| `core/V286__leave_consumption_source_ref.sql` | `core.leave_consumption.source_ref VARCHAR(64)` and a unique index on tenant, reference and allocation, so encashed days are taken off the balance once |
| `payroll/V287__fnf_review_fixes.sql` | New columns only: `payroll.fnf_settlement.unpaid_salary_month VARCHAR(7)` and `exit_month_run_tds NUMERIC(14,2)`; `payroll.gratuity_settlement.paid_amount NUMERIC(14,2)` (the gratuity the settlement actually paid) |

`payroll.fnf_settlement`: employee, last working day, resignation date, reason, required notice days, hold-salary flag, status, net payable, recoverable from employee, pay run id, gratuity record id, approver and times, `version`.

Mohit's `V193`, `V194` and `V196` are not taken.

## 8. Permissions

| Action | Allows | Roles |
|---|---|---|
| `payroll.settlement.read` | List and open settlements | platform-admin, tenant-admin, payroll-officer, finance, hr |
| `payroll.settlement.manage` | Start, edit lines, recalculate, cancel | platform-admin, tenant-admin, payroll-officer |
| `payroll.settlement.approve` | Approve | platform-admin, tenant-admin, finance |
| `payroll.settlement.read_own` | The leaver's own statement | employee |

Paying is the pay run's own step (`payroll.payslip.publish`). The company settings use `payroll.settings.manage`.

## 9. API

Base `/api/v1/payroll/settlements`.

| Method | Path | Action |
|---|---|---|
| `POST` | `/preview` | manage — the drafted lines, nothing saved |
| `POST` | `/` | manage — start |
| `GET` | `/`, `/{id}` | read |
| `PUT` | `/{id}` | manage — header edit: dates, reason, notice days, salary hold; the lines are drafted again |
| `PUT` | `/{id}/lines/{lineId}` | manage — include, amount, reason |
| `POST` | `/{id}/lines` · `DELETE /{id}/lines/{lineId}` | manage — manual lines |
| `POST` | `/{id}/recalculate` · `/{id}/cancel` | manage |
| `POST` | `/{id}/approve` | approve |
| `GET` | `/api/v1/me/settlement` | read_own — `APPROVED` or `PAID` only |
| `GET` `PUT` | `/api/v1/payroll/settlement-setting` | `payroll.salary.read` · `payroll.settings.manage` |

Bad input is a `400`, a wrong state a `409`, another tenant's id a `404`.

## 10. Frontend

| Screen | Content |
|---|---|
| `/payroll/settlements` | List with status, last working day, net payable or amount to recover; "Start settlement" with `EmployeePicker` |
| `/payroll/settlements/:id` | Header (name, number, joined, last day, service). Earnings and deductions, each line with a switch, an editable amount, its workings and its reason. Net payable, or "Amount to recover from employee" in the warning colour. Approve, cancel, open pay run, print statement |
| `/me/settlement` | The leaver's read-only statement and a link to the final payslip |
| Portal tab "Final settlement" | Shown only when the signed-in employee has a settlement that is `APPROVED` or `PAID` (and holds `payroll.settlement.read_own`). Everyone else sees no tab |
| Payroll settings | Leave day rate, notice day rate, and the gratuity wage base from `W-91` |
| Leave type form (`core`) | "Can be encashed on exit" switch |

Shared pieces only: `PageHeader`, `MoneyText`, `StatusTag`, `LoadError`, `useCan`, `format.js`. The menu item comes from `PayrollNavigation`.

## 11. AI helper

| Ask | Helper does |
|---|---|
| "How do I do full and final for <name>?" | Finds the employee, explains the steps, links to the screen |
| "Start a settlement for <name>" | Asks last working day and reason, shows the preview, starts it behind **Confirm** (`payroll.settlement.manage`) |
| "Where is <name>'s settlement?" | Status and who acts next |
| The leaver: "When do I get my final pay?" | Own settlement status only |

The helper never approves, pays or changes a line.

## 12. Tests

| Kind | Covers |
|---|---|
| Unit | Leave rate for each setting; each limb of the leave tax-free rule; notice direction and waiver; final TDS balance above and below zero; net below zero |
| Integration (real database) | Start → edit → approve → run computed and paid → settlement `PAID`; cancel paths; held salary skipped by the regular run and paid once; a second settlement refused; tenant isolation; RLS on the three tables; a released hold restored in a draft run, refused on a locked run, warned on cancel; TDS not deducted twice in either order of the two runs; a settled leaver skipped the next month; leave balance checked at approval; gratuity paid amount |
| Frontend | List, statement, line editing, own page, permissions |

The test classes that exist:

| Module | Class | Kind |
|---|---|---|
| `payroll` | `settlement/LeaveEncashmentCalculatorTest`, `NoticeCalculatorTest`, `SettlementDrafterTest`, `SettlementTaxCalculatorTest`, `SettlementServiceImplTest`, `SettlementControllerGuardTest` | Unit |
| `payroll` | `settlement/SettlementIT` | Integration |
| `payroll` | `portal/SettlementPanelProviderTest`, `navigation/PayrollNavigationTest`, `ai/SettlementAiToolProviderTest` | Unit |
| `core` | `leave/LeaveEncashmentTest` | Unit |
| `core` | `leave/LeaveEncashmentIT` | Integration |
| `app` | `portal/PortalPanelOrderTest`, `portal/PortalPanelDiscoveryIT`, `help/HelpArticlesMatchTheMenuTest`, `ai/NoPayRunActionTest` | Unit and integration |
| `frontend` | `payroll/settlement/SettlementList.test.jsx`, `SettlementStart.test.jsx`, `SettlementPage.test.jsx`, `MySettlement.test.jsx`, `settlementService.test.js`; `payroll/payrun/RunPage.test.jsx`; `shell/assistant/actionLinks.test.js` | Vitest |

## 13. Risks

| Risk | Guard |
|---|---|
| Exit month paid twice | The hold flag is checked against existing runs when set and again at approval; integration test |
| Exit month paid by nobody | A released hold goes back to a draft monthly run; a locked run refuses the header change, and a cancel warns with the month (§3) |
| Exit-month TDS deducted twice | The monthly run deducts no new TDS once the settlement is approved (§3); integration test in both orders |
| A line reaches the run twice | Pay inputs are keyed by `fnf:<run id>:<line code>`, unique per run; the ledger's unique index refuses a repeat |
| Wrong final tax | Line is editable with a reason; the workings are stored and shown |
| Migrated company | TDS stays off; nothing here turns it on |

### Known limits

| Limit | Why |
|---|---|
| A released hold is restored only while the monthly run is `DRAFT` | A locked or computed run has no state from which one more employee is computed |
| A settlement approved after the next month's run was locked does not remove the leaver from that run | Inclusion is fixed at lock; cancel that run, or correct it by hand |
| With HR's tax line switched off, the monthly run deducts TDS as usual | A settlement with no tax line has settled no tax |

## 14. Rollback

Drop the three `payroll.fnf_*` tables and `core.leave_type.is_encashable`. The two extra pay-input kinds and the run type are unused once the tables are gone.
