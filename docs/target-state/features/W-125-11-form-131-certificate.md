# Feature: Form 131 TDS certificate per payee per quarter

| Field | Value |
|---|---|
| **Feature ID** | W-125.11 |
| **Owner** | |
| **Apps touched** | payroll backend (statement), frontend (new Form 131 screen) |
| **Status** | Ready |
| **Approved by** | Founder, in chat 2026-12-05 |
| **Depends on** | W-125.10 (Form 140 challans, payee allocations, filed return per form) |
| **Build order** | Not in `docs/target-state/09-build-order.md`; W-125 is new (founder, 2026-12-05) |
| **Size** | M |

## Founder decisions (2026-12-05)

| Question | Decision |
|---|---|
| Certificate | **Form 131** (was 16A), per payee per quarter |
| How it is made | Rendered on request like Form 16 today; stored only if needed. **Not stored in this part: no migration** (V309 stays unused) |
| Salary certificate | Form 130 / Form 16 does not change |

## 1. Problem

A consultant or contractor firm from whom TDS was deducted is owed a quarterly certificate. Today the app makes only the salary Form 16, for employees (`code/backend/payroll/src/main/java/com/infinevo/payroll/form16/Form16Controller.java:42-58`). Form 131 is due within 15 days of the Form 140 due date (rule 215; `tds_law_2026.md` Q5): **15 Aug, 15 Nov, 15 Feb, 15 Jun**.

The certificate that counts in law is downloaded from TRACES after Form 140 is filed (`tds_law_2026.md` Q5, PKC India). So the app's Form 131 is the deductor's own statement in the Form 131 layout: what the payee checks, and what HR sends before TRACES has it.

## 2. Scope

**In scope**

| # | What |
|---|---|
| 1 | **Form 131 statement** for one payee, one tax year, one quarter (tax year 2026-27 on) |
| 2 | **Deductor block**: company name from the tenant profile, TAN, PAN, signatory name, parent name and designation, taken as Form 16 takes them (`code/backend/payroll/src/main/java/com/infinevo/payroll/form16/Form16ServiceImpl.java:122-138`). No deductor set → the same "set the TDS deductor first" error Form 16 gives |
| 3 | **Deductee block**: payee name, PAN (or "PAN not available"), address if W-125.6 holds one, payment kind |
| 4 | **Summary**: quarter, token number of the Form 140 statement for that quarter (from `payroll.tds_return` with form `140`, W-125.10), amount paid or credited (excluding GST), TDS deducted, TDS deposited |
| 5 | **Rows** (one per deduction in the quarter, from W-125.7's ledger): date of payment or credit, amount, rate, TDS, reason in words (no PAN 20%, lower-deduction certificate, below threshold); and the **challan** that covers it (BSR code, date, serial, amount covered), from W-125.10's payee allocations. A deduction split across two challans shows both |
| 6 | **Final or draft**: final when the quarter's Form 140 is marked filed **and** every deduction is covered; otherwise a "Draft — not final" banner naming what is missing, as Form 16 shows its `final` flag (`code/backend/payroll/src/main/java/com/infinevo/payroll/form16/Form16Assembler.java:231-232`) |
| 7 | A line under the title: "Statement by the deductor in the Form 131 layout. The certificate issued from TRACES is the one to file with" |
| 8 | **Screen**: Payroll → Tax → Form 131 (`/payroll/tax/form-131`): year, quarter, list of payees with TDS that quarter (name, TDS, covered, final/draft); click → statement with **Print** (browser print, as `code/frontend/src/payroll/form16/Form16StatementView.jsx:55-56,150`) |

**Out of scope**: storing the statement; uploading the TRACES Form 131 files (open question 1; would take V309); emailing it; the payee seeing it in self-service; bulk print of all payees.

## 3. Flow

```
Payroll → Tax → Form 131 → year, quarter → payee list → payee → statement (draft or final) → Print / save as PDF
```

## 4. Backend changes

| Module | File | Change |
|---|---|---|
| payroll | `compliance/form131/Form131Statement.java` (+ nested records) | Response record, shaped like `Form16Statement.java:17-25` |
| payroll | `compliance/form131/Form131Assembler.java` | Pure: deductions + allocations + challans + filed return → statement, totals and final flag. Amounts `BigDecimal` scale 2, half-up, as `QuarterTax.java:10-17` |
| payroll | `compliance/form131/Form131Service.java` (+Impl) | Reads the deductor (`TaxDeductorService`), tenant name, the payee (W-125.6), the ledger (W-125.7), payee allocations and challans of form `140` and `TdsReturnRepository` by form (W-125.10) |
| payroll | `compliance/form131/Form131Controller.java` | `GET /api/v1/payroll/compliance/131/{fy}/{quarter}` (payee list) and `GET /api/v1/payroll/compliance/131/{fy}/{quarter}/payees/{payeeId}` (statement). `@RequiresAction("payroll.statutory_report.read")`, as `Form16Controller.java:43`. Unknown payee or another tenant's → 404 |

## 5. Frontend changes

| Area | Change |
|---|---|
| `code/frontend/src/payroll/form131/` (new) | `Form131Page.jsx` (year, quarter, payee list), `Form131StatementView.jsx` (deductor, deductee, summary, rows, challans, draft banner, Print), `form131Service.js` |
| `code/frontend/src/payroll/index.js` | Route `/payroll/tax/form-131` next to `/payroll/tax/form-16` (`:197`) and the payroll menu entry |

## 6. Database changes

None. Rendered on each request from W-125.6, .7 and .10's tables.

| Standing rule | Impact |
|---|---|
| `tenant_id` + RLS on new tables | Creates no table; every read filters `tenant_id`, RLS of the source tables applies |
| Flyway, schema-qualified | No migration; V309 not used |
| Money / `BigDecimal` | `BigDecimal` scale 2 throughout; sums with `add`, compares with `compareTo` |
| Index on `tenant_id` + lookup | Uses W-125.7's ledger index on `(tenant_id, payee_id, deduction date)` and V308's `(tenant_id, deduction_id)` |
| Expand / contract | Nothing to expand |
| Module boundaries | All in payroll; tenant name through core's tenant profile service, as Form 16 does |

No overlapping `legacy/docs/GAP_INVENTORY.md` ids.

## 7. AI helper

| Step | What the helper brings |
|---|---|
| Form 131 screen | **Help article** `core/src/main/resources/help/articles/form-131.md` and its key in `screens.json` (new screen, so `HelpArticlesMatchTheMenuTest` requires both): what Form 131 is, the due dates, draft vs final, TRACES |
| Form 131 for a payee | **Read tool** `payee_form131`: for a payee named by the user and a quarter, TDS deducted, deposited, what is not covered and why the statement is still a draft. Payee resolved by name; no ids to the model; payee names wrapped as other people's text |
| Actions | **None**: the statement changes nothing. What makes it final (allocating challans, marking Form 140 filed) is on W-125.10's screen, and has no helper action there |

## 8. Tests

| Type | Name | Covers |
|---|---|---|
| Unit | `Form131AssemblerTest` | Totals; split challan → two challan lines; final only when filed and covered; draft reasons; no-PAN and lower-deduction rows; GST never in the amount |
| Unit | `Form131ServiceImplTest` | No deductor → error; year before 2026-27 refused; payee with no TDS in the quarter → empty statement, not an error |
| IT | `Form131IT` | Bill → deduction → 140 challan → allocate → mark filed → statement final with token; another tenant's payee → 404; Form 138 data never appears |
| Frontend | `Form131Page.test.jsx`, `Form131StatementView.test.jsx` | Payee list; draft banner; Print calls `window.print` |
| Help | `HelpArticlesMatchTheMenuTest` (existing, `code/backend/app/src/test/java/com/infinevo/app/help/`) | New screen has its article |

## 9. Verification

```
cd code/backend && ./mvnw -pl payroll -am verify -Dtest='Form131*Test' -Dit.test=Form131IT -Dsurefire.failIfNoSpecifiedTests=false
cd code/backend && ./mvnw -pl app -am test -Dtest=HelpArticlesMatchTheMenuTest
cd code/frontend && npx vitest run src/payroll/form131 && npm run lint && npm run build
```

Expected: all named tests pass, `BUILD SUCCESS`; vitest green; lint 0 errors.

## 10. Risks

| Risk | Mitigation |
|---|---|
| A payee treats our statement as the legal certificate | The title line (§2 row 7) says the TRACES certificate is the one to file with |
| A quarter reopened after printing | The statement is rendered each time; a reopened quarter shows as draft again |

## 11. Rollback

Revert the code. Nothing is stored.

## 12. Open questions

| # | Question | Blocks |
|---|---|---|
| 1 | Should HR upload the TRACES Form 131 files so payees get the legal copy from the app (like Form 16 Part A, `Form16PartAController.java:50-64`, V109)? That needs storage (V309) and is a separate part | Nothing in this part |
| 2 | The official Form 131 layout (rule 215) is not checked (`tds_law_2026.md` Q5 Gaps). Built: the 16A fields | Nothing; the layout is adjusted when the form is in hand |
