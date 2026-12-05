# Feature: Payee bills with TDS – fixed fee, thresholds and catch-up, approve, mark paid, deduction ledger

| Field | Value |
|---|---|
| **Feature ID** | W-125.7 |
| **Owner** | |
| **Apps touched** | payroll backend (bill and bill lines, TDS calculator, ledger), frontend (Payroll → Payee bills), migration V307 |
| **Status** | Ready |
| **Approved by** | Founder, in chat 2026-12-05 |
| **Depends on** | W-125.6 (payees, certificates), and through it W-125.5 (rates, thresholds) |
| **Size** | L — at the top of the cap (one module, one migration, one behaviour: "a bill's TDS is worked out and recorded"). Not split; if it grows, cut "mark paid / cancel" into its own part |
| **Build order** | Not in `docs/target-state/09-build-order.md`; W-125 is new (founder, 2026-12-05) |

## Founder decisions (2026-12-05)

| Question | Decision |
|---|---|
| Rate used | Payee override or certificate → else company rate for the kind → with no or invalid PAN, **the higher of that and 20%** (the company's no-PAN rate, suggested 20%) |
| GST | TDS on the bill amount **excluding GST** shown separately |
| Thresholds | Editable data (W-125.5): ₹50,000 a year professional/technical; contractor ₹30,000 a bill or ₹1,00,000 a year, **with catch-up** once the year total is crossed |
| Source of a bill | A fixed fee (this part) or approved timesheet hours × the payee's rate (W-125.9) |
| Return | Form 140 (was 26Q) and Form 131 (was 16A) read the deduction ledger (W-125.10, W-125.11). Salary returns do not change |
| Bill permissions (2026-12-05) | **Unchanged.** Payees go to HR as well (W-125.6), but bill create and approve stay with the payroll officer and the admins. HR reads bills through `payroll.payee.read` |
| Thresholds a company raised (2026-12-05) | The bill uses the company's threshold in force (W-125.5), so a raised threshold applies with no change here |

## 1. Problem

There is no way to pay a non-employee with the right TDS. Every TDS structure today is keyed to an employee and a pay run: challan allocations hold `pay_run_id, employee_id` (`code/backend/migration/src/main/resources/db/migration/payroll/V225__tds_challans.sql:45-58`), and the only section written is salary's 1002 (`code/backend/payroll/src/main/java/com/infinevo/payroll/compliance/form24q/Form24QAnnexure1ServiceImpl.java:215-216`).

## 2. Scope

**In scope**

| # | What |
|---|---|
| 1 | **Bill** for one payee: payment kind (defaults to the payee's), payee's invoice number (optional), credit date (the day the expense is booked; deduction happens at the earlier of credit or payment, and payment never precedes approval here), description, **taxable amount**, **GST amount**, tick "GST shown separately on the invoice" (default on) |
| 1a | **Bill lines** (one or more): description, quantity, unit (`HOUR`, `DAY`, `MONTH`, `LUMP_SUM`), rate, amount. A fixed-fee bill has one `LUMP_SUM` line (quantity 1). Taxable amount = sum of line amounts. The bill row also carries `source` (`FIXED_FEE`, `TIMESHEET`, `OPENING`), `period_from`, `period_to` and a header `quantity`, `unit`, `rate` — W-125.9 fills these for a timesheet bill; a fixed-fee bill may set the period |
| 2 | **TDS calculation** (below), previewed on a draft, fixed on approval |
| 3 | **Statuses** `DRAFT → APPROVED → PAID`; `CANCELLED` from `DRAFT`, or from `APPROVED` if unpaid and no later approved bill exists for the same payee, kind and year |
| 4 | **Mark paid**: date, mode (`BANK_TRANSFER`, `CHEQUE`, `CASH`, `UPI`), reference (UTR / cheque no.) |
| 5 | **Opening entry** (`source = OPENING`): amounts paid and TDS deducted this tax year before the company used the app. Counts toward thresholds and certificate limits; TDS is entered, not calculated; not reported by W-125.10 |
| 6 | **Deduction ledger**: one row per piece of an approved bill — taxed pieces, and also each bill left untaxed below the threshold (TDS 0, reason `BELOW_THRESHOLD`). Each row has a stable id that W-125.10's `payroll.tds_challan_payee_allocation.deduction_id` (V308) points at. It is the only table W-125.10 reads for Form 140 |
| 7 | **Screen**: Payroll → Payee bills (`/payroll/payee-bills`), with a **TDS deductions** tab listing ledger rows by quarter and the deposit due date (7th of next month; 30 April for March, `tds_law_2026.md:110`) |

**Out of scope**: making a bill from timesheet hours (W-125.9; V307 already holds every column and the line table it needs, so W-125.9 adds no migration); challan allocation and Form 140 (W-125.10); Form 131 (W-125.11); the filed-quarter lock (W-125.10); advance payments before an invoice; payee bank file; non-residents; bills with a credit date before 2026-04-01 (1961 Act, 26Q) — refused.

## 3. TDS calculation (`payee/bill/PayeeTdsCalculator.java`, pure function, no I/O)

| Step | Rule |
|---|---|
| Base | GST shown separately: taxable amount. Not shown separately: taxable + GST. Threshold totals use the same base |
| Year | Tax year from the credit date; the quarter from `TdsQuarter.of(date)` (`code/backend/payroll/src/main/java/com/infinevo/payroll/challan/TdsQuarter.java:42`) |
| Year to date | Sum of bases of this payee's approved, not cancelled bills (opening included) for the same kind and year |
| Threshold `NONE` | Always taxed (director fees) |
| Threshold `ANNUAL` | Taxed when year to date + base **exceeds** the yearly threshold |
| Threshold `SINGLE_OR_ANNUAL` | Taxed when the base exceeds the single-bill threshold, or year to date + base exceeds the yearly threshold |
| **Catch-up** | When the yearly test is crossed, every earlier untaxed bill of that payee, kind and year is taxed now, at this bill's credit date. Each gets its own ledger row (`is_catch_up`, `taxed_bill_id` = the earlier bill) and is marked `caught_up_by_bill_id` so it is never taxed twice. The earlier bill's `BELOW_THRESHOLD` row is kept and marked `superseded_by` the catch-up row |
| Rate, step 1 | A certificate for this payee and kind, valid on the credit date, with limit left: its rate on the part within the remaining limit (limit used = sum of ledger amounts under that certificate). The rest falls to step 2 |
| Rate, step 2 | Payee own rate if set, else company rate (W-125.5 `effective`) |
| Rate, step 3 | PAN missing, invalid or marked inoperative (a linked payee's PAN read from core): **max(step 2, company no-PAN rate)**. Below the threshold nothing is deducted, PAN or not (`tds_law_2026.md:72`) |
| Amount | Base × rate ÷ 100 per ledger row with `Money` (`code/backend/shared/src/main/java/com/infinevo/shared/money/Money.java:39-41`), **rounded to the whole rupee, half up** |
| Net payable | Taxable + GST − this bill's TDS (catch-up included) − recovery carried from the payee's last bill. If TDS is more than the bill, net payable is 0 and the rest is carried as **recovery** to the payee's next bill |

Worked examples (company values = suggestions):

| Case | Result |
|---|---|
| Professional ₹40,000, then ₹15,000 | First: no TDS. Second: 55,000 > 50,000 → ₹1,500 + catch-up ₹4,000 = ₹5,500 |
| Contractor individual, one bill ₹35,000 | > 30,000 → 1% = ₹350 |
| Contractor firm, four bills of ₹25,000, then ₹10,000 | First four: none (100,000 does not exceed 1,00,000). Fifth: ₹200 + catch-up ₹2,000 |
| Professional ₹60,000, no PAN | max(10, 20) = 20% → ₹12,000 |
| Professional ₹60,000, certificate 2% with ₹10,000 limit left | ₹200 + ₹5,000 = ₹5,200, two ledger rows |
| ₹1,00,000 + GST ₹18,000 shown separately | Base ₹1,00,000 → ₹10,000; net payable ₹1,08,000 |

## 4. Backend changes

| Module | File | Change |
|---|---|---|
| payroll | `payee/bill/PayeeBill.java` (`@Audited`), `PayeeBillLine.java`, DTOs `PayeeBillRequest/Response` with `source`, `periodFrom`, `periodTo`, `quantity`, `unit`, `rate` and `lines[]`; `PayeeBillService.create(request)` is the one create path W-125.9 calls; repository with the overlap query `(payee, source TIMESHEET, period overlaps, not cancelled)` for W-125.9, `PayeeBillService(Impl)`, `PayeeBillController` | `/api/v1/payroll/payee-bills`: create, edit draft, preview, approve, mark paid, cancel, list (payee, kind, status, quarter) |
| payroll | `payee/bill/PayeeTdsCalculator.java` | The table in §3; input is the bill, prior bills, rates, certificates, PAN status; output is ledger rows and net payable |
| payroll | `payee/bill/PayeeTdsDeduction.java`, `PayeeTdsLedgerQuery.java` | Ledger rows; a read-only query by year and quarter for W-125.10 and the screen, returning per row: id, payee, payment kind, amount paid or credited (base, excluding GST), TDS, rate used, reason (`COMPANY`, `PAYEE`, `CERTIFICATE`, `NO_PAN`, `BELOW_THRESHOLD`), certificate number, PAN snapshot, deduction date, catch-up flag, source |
| payroll | `payee/bill/PayeeBillService.approve` | Locks the payee row (`PESSIMISTIC_WRITE`, as `challan/TdsChallanRepository.java:34`) so two approvals for one payee cannot both miss the threshold |

Permissions (new, V307, V302's grant pattern, `core/V302__letter_templates.sql:121-181`): `payroll.payee_bill.manage` (create, edit, mark paid, cancel) and `payroll.payee_bill.approve`, both to the payroll officer, tenant admin and platform admin; HR is not granted them (founder, 2026-12-05). Reading bills uses `payroll.payee.read` (W-125.6), which HR also holds, so HR sees bills but cannot create or approve them. Menu item `payroll.payee_bills` in `PayrollNavigation` (pattern `PayrollNavigation.java:38-44`).

## 5. Frontend changes

| Area | Change |
|---|---|
| `code/frontend/src/payroll/payeebills/PayeeBillsPage.jsx`, `PayeeBillDrawer.jsx`, `payeeBillService.js` | Bills list; drawer with amounts, live TDS preview (rate, why: certificate / own rate / company / no PAN; threshold position "₹40,000 of ₹50,000 used"; catch-up lines), Approve, Mark paid, Cancel; Opening entry form |
| same page, tab **TDS deductions** | Ledger rows by quarter: payee, PAN status, amount, rate, reason, TDS, deduction date, deposit due date |
| `code/frontend/src/payroll/index.js` | Route `/payroll/payee-bills` |

## 6. Database changes (V307, `code/backend/migration/src/main/resources/db/migration/payroll/V307__payee_bills.sql`)

| Table | Tenant-aware? | Notes |
|---|---|---|
| `payroll.payee_bill` (tenant_id, payee_id FK, kind_code FK reference, source CHECK IN ('FIXED_FEE','TIMESHEET','OPENING'), invoice_number, credit_date, financial_year CHECK as V225:9, description, taxable_amount, gst_amount, gst_shown_separately, tds_base, tds_amount, tds_applied, caught_up_by_bill_id NULL, recovery_applied, recovery_carried, net_payable, status CHECK, approved_by/at, paid_on, payment_mode, payment_reference, cancelled_by/at/reason, **period_from DATE NULL, period_to DATE NULL, quantity NUMERIC(12,2) NULL, unit CHECK IN ('HOUR','DAY','MONTH','LUMP_SUM') NULL, rate NUMERIC(19,4) NULL** (CHECK period_to ≥ period_from; `TIMESHEET` ⇒ period, quantity, unit, rate set), audit columns) | **Yes**, `tenant_id` + RLS | Money NUMERIC(19,4). CHECK credit_date ≥ 2026-04-01. Unique `uk_payee_bill_tenant_payee_invoice (tenant_id, payee_id, invoice_number) WHERE invoice_number IS NOT NULL AND status <> 'CANCELLED'`. Indexes `(tenant_id, payee_id, kind_code, financial_year)`, `(tenant_id, payee_id, period_from)` (W-125.9's overlap check), `(tenant_id, status, credit_date DESC)`, `(tenant_id, caught_up_by_bill_id)` |
| `payroll.payee_bill_line` (tenant_id, bill_id FK ON DELETE CASCADE, line_no, description, quantity NUMERIC(12,2), unit CHECK IN ('HOUR','DAY','MONTH','LUMP_SUM'), rate NUMERIC(19,4), amount NUMERIC(19,4), audit columns) | **Yes**, `tenant_id` + RLS | Unique `(tenant_id, bill_id, line_no)`; editable only while the bill is a draft |
| `payroll.payee_tds_deduction` (tenant_id, bill_id FK, taxed_bill_id FK, payee_id FK, kind_code, financial_year, quarter, deduction_date, amount NUMERIC(19,4) (paid or credited, excluding GST), rate_percent NUMERIC(5,2), tds_amount NUMERIC(19,4), rate_reason CHECK IN ('COMPANY','PAYEE','CERTIFICATE','NO_PAN','BELOW_THRESHOLD'), certificate_id NULL, pan_snapshot CHAR(10) NULL, is_catch_up, superseded_by NULL, source CHECK IN ('BILL','OPENING'), cancelled_at NULL, created_at/by) | **Yes**, `tenant_id` + RLS | `id` UUID is stable (never re-used or rewritten). Insert, supersede and cancel only. Indexes `(tenant_id, financial_year, quarter)`, `(tenant_id, payee_id, kind_code, financial_year)`, `(tenant_id, certificate_id)`, `(tenant_id, bill_id)` |
| `reference.action` rows + `core.grant_payee_bill_actions` + trigger + backfill | catalogue | As V302 |

## Standing rules

| Rule | This part |
|---|---|
| `tenant_id` + RLS outside `reference` | Both tables, the ledger included |
| Flyway, schema-qualified | V307 only |
| Money / `BigDecimal` | Every amount NUMERIC(19,4) through `Money`; rates NUMERIC(5,2); one rounding per ledger row; no `double` |
| Index on `tenant_id` + lookup | All indexes and FK columns lead with `tenant_id` |
| Expand / contract | New tables only; W-125.9's columns and the line table added now |
| Module boundary | payroll only; PAN of a linked payee through core (as W-125.6) |
| GAP_INVENTORY | No overlap (same grep as W-125.5) |

## AI helper

| Screen / step | Brings |
|---|---|
| Payee bills, TDS deductions | **Help article** `help/articles/payee-bills.md` (route `/payroll/payee-bills`), `screens.json` entry |
| Why this TDS | **Read tool** `payee_bill_tds`: for a payee named by the user, the last bills, rate used and why, threshold position, catch-up, recovery carried. No ids; PAN never shown, only its status; invoice descriptions wrapped |
| Draft a bill | **Action behind Confirm** `payee_bill_draft`: payee, kind, amount, GST, date; the Confirm card shows the TDS preview; caller's `payroll.payee_bill.manage`. The helper never approves, cancels or marks paid (money leaves the company; same spirit as the W-114 pay-run rule) |

## 7. Tests

| Type | Covers |
|---|---|
| Unit `PayeeTdsCalculatorTest` | Every row of the worked examples; `NONE` threshold; exactly at threshold (not exceeding) → no TDS; inoperative PAN; certificate expired on the credit date; payee own rate beats company; certificate beats own rate; rounding ₹123.45 → ₹123, ₹123.50 → ₹124; catch-up bigger than bill → recovery carried |
| Unit `PayeeBillServiceTest` | Lines sum to the taxable amount; `TIMESHEET` bill without period or unit refused; below-threshold bill writes a `BELOW_THRESHOLD` row that a catch-up supersedes; status moves; cancel refused when paid or a later bill exists; cancel un-marks caught-up bills and voids ledger rows; closed payee refuses a later bill; credit date before 2026-04-01 refused; opening entry counts toward the threshold |
| Unit `PayeeBillControllerTest` | Manage vs approve permissions |
| IT `PayeeBillIT` | V307 applies; two parallel approvals for one payee give one catch-up; RLS; ledger rows by quarter |
| Frontend `PayeeBillsPage.test.jsx`, `PayeeBillDrawer.test.jsx` | Preview text for each rate reason; GST tick changes the base; deductions tab due dates |

## 8. Verification

```bash
cd code/backend && ./mvnw -pl payroll -am test -Dtest='PayeeTdsCalculatorTest,PayeeBillServiceTest,PayeeBillControllerTest,PayrollNavigationTest' -Dsurefire.failIfNoSpecifiedTests=false
# Expected: BUILD SUCCESS, 0 failures
cd code/backend && ./mvnw verify -Dit.test=PayeeBillIT -Dfailsafe.failIfNoSpecifiedTests=false
# Expected: BUILD SUCCESS
cd code/backend && ./mvnw -pl app -am test -Dtest=HelpArticlesMatchTheMenuTest -Dsurefire.failIfNoSpecifiedTests=false
# Expected: BUILD SUCCESS
cd code/frontend && npm test -- src/payroll/payeebills/
# Expected: all tests pass
```

By hand: for a professional payee, approve ₹40,000 (TDS ₹0), then ₹15,000 → TDS ₹5,500 with a catch-up row dated the second bill; the TDS deductions tab shows both rows in the quarter with due date the 7th of next month. Remove the payee's PAN on a new outside payee → a ₹60,000 bill shows 20%.

## 9. Risks

| Risk | Mitigation |
|---|---|
| Threshold and catch-up wrong → short deduction, interest 1%/month and 30% disallowance (`tds_law_2026.md:179,185`) | Calculator is a pure function with the worked examples as tests; amounts in data |
| Whether the threshold uses the base without GST | Same base as the tax (founder's GST rule); listed as an open question |
| How a catch-up and a certificate are shown in Form 140 is not confirmed (`tds_law_2026.md:170`) | Ledger keeps `taxed_bill_id`, `is_catch_up`, `rate_reason`, `certificate_id`, so W-125.10 can map either way |
| Rounding rule for non-salary TDS | Whole rupee half up, as salary stores (`code/backend/payroll/src/main/java/com/infinevo/payroll/tds/EmployeeTdsServiceImpl.java:363` rounds to paise; this rounds to the rupee) — confirm |

## 10. Rollback

Revert the code; drop the two tables, the grant function and trigger, and the action rows. Payees and rates (W-125.5, W-125.6) stay.
