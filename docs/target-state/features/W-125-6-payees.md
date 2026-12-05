# Feature: Payees – consultants, contractors and directors paid outside the pay run

| Field | Value |
|---|---|
| **Feature ID** | W-125.6 |
| **Owner** | |
| **Apps touched** | payroll backend (payee, lower-deduction certificate), frontend (Payroll → Payees), migration V306 |
| **Status** | Ready |
| **Approved by** | Founder, in chat 2026-12-05 |
| **Depends on** | W-125.5 (payment kinds, company rates). The "linked person" check also needs W-125.1 (type nature) and the core read port of W-125.3 |
| **Size** | M |
| **Build order** | Not in `docs/target-state/09-build-order.md`; W-125 is new (founder, 2026-12-05) |

## Founder decisions (2026-12-05)

| Question | Decision |
|---|---|
| Who is a payee | A **consultant** keeps a person record, login and timesheets: the payee is **linked to that employee record**, whose type has nature `NON_EMPLOYEE` (or `NON_EXEC_DIRECTOR` for a director). A **contractor firm** (staffing agency, caterer, transporter) or an outside person is a payee **only**, not an employee |
| Pay run | Non-employees stay out of the salary pay run (W-125.3); they are paid through bills (W-125.7) |
| Per payee | Payment kind, PAN, optional **own rate**, optional **lower-deduction certificate** (Form 128 / s.395: rate, from, to, amount limit) |
| Rate used | Payee override or certificate → else company rate for the kind → with no or invalid PAN, the higher of that and 20% (worked out by W-125.7) |
| Fee basis | A payee can carry an **hourly, daily or monthly rate**, used later by the bill-from-hours part (W-125.9) |
| Who sees and manages payees (2026-12-05) | **Tenant admin, payroll officer and HR**: all three get `payroll.payee.read` and `payroll.payee.manage` |

## 1. Problem

Payroll can pay only employees through a pay run. Nothing stores a vendor or consultant: no payee, no PAN for a non-employee, no certificate (research, `.claude/outputs/research_notes/TDS for consultants and contractors/our_codebase.md` §5). The only consultant trace is the bank narration `CONSULTANT_FEES` (`code/backend/core/src/main/java/com/infinevo/core/employee/detail/CreditNarration.java:10`).

## 2. Scope

**In scope**

| # | What |
|---|---|
| 1 | **Payee record**, two types. `LINKED`: points at a `core.employee`; name, PAN and bank come from the employee's own records (one source of truth). `OUTSIDE`: holds its own legal name, PAN, bank details, address, email, phone |
| 2 | **Constitution**: `INDIVIDUAL`, `HUF`, `FIRM`, `COMPANY`, `OTHER`. A linked payee is always `INDIVIDUAL`. The 4th letter of a PAN (P, H, F, C …) is checked against it — a mismatch warns, does not block |
| 3 | **Default payment kind** from W-125.5. Contractor kind must match constitution: individual/HUF → `CONTRACTOR_INDIVIDUAL`, others → `CONTRACTOR_OTHER`. `DIRECTOR_FEES` only for a linked person whose nature is `NON_EXEC_DIRECTOR` or an outside individual |
| 4 | **Own rate** (optional, 0–100): same warning as W-125.5 when below the suggestion; reason required |
| 5 | **Fee rate** (optional): basis `HOURLY`, `DAILY`, `MONTHLY` or `FIXED` and an amount |
| 6 | **PAN status** shown on the payee: `VALID`, `MISSING`, or `INOPERATIVE` (a tick box "PAN not linked with Aadhaar"). Missing or inoperative means the no-PAN rate applies in W-125.7. PAN format checked as `HousingRules.isValidPan` (`code/backend/payroll/src/main/java/com/infinevo/payroll/taxdeclaration/housing/HousingRules.java:34-38`) |
| 7 | **Lower-deduction certificates** per payee: certificate number, payment kind, rate (0 allowed for nil), valid from, valid to, amount limit. Overlapping periods for the same kind are refused |
| 8 | **Close a payee** (status `CLOSED`, `closed_on`): no new bills dated after that date. `closed_on` may be in the future (W-125.13 sets it ahead for a planned conversion); bills dated up to it stay allowed. **Reopen** clears it; W-125.13 uses it when a planned conversion is cancelled |
| 9 | **Screen**: Payroll → Payees (`/payroll/payees`) |

**Out of scope**: bills, year-to-date totals, the rate actually applied (W-125.7); paying through the bank file; attaching the certificate PDF (needs a new `core.document` kind, a core change); non-residents; GST registration checks beyond format.

## 3. Flow

```
Payroll → Payees → New → [Linked person: pick an employee whose type is non-employee | Outside: name, constitution, PAN]
  → payment kind, own rate (optional), fee rate (optional), bank (outside only) → Save
Payee → Certificates → Add (number, kind, rate, from, to, limit) → Save
Payee → Close (date)
```

## 4. Backend changes

| Module | File | Change |
|---|---|---|
| payroll | `payee/Payee.java` (`@Audited`), `PayeeRepository`, `PayeeService(Impl)`, `PayeeController` | CRUD, close, list with filters (type, kind, status, PAN status). `/api/v1/payroll/payees` |
| payroll | `payee/PayeeTdsCertificate.java` (`@Audited`), repository, nested endpoints `/payees/{id}/certificates` | Add, edit while unused, retire |
| payroll | `payee/PayeeView.java` | Resolves a linked payee's name and number from core, PAN from `EmployeeIdentificationService.find` (as `Form24QAnnexure1ServiceImpl.java:195-200` does) and bank from `EmployeeBankRepository` (as `payrun/bankfile/BankFileServiceImpl.java:64` does) |
| payroll | `payee/PayeeService` | Linked person: the employee's nature must be `NON_EMPLOYEE` or `NON_EXEC_DIRECTOR`, read through the core port W-125.3 adds; one open payee per employee. Rate warnings read `TdsPayeeRateService.effective` (W-125.5) |

Bank columns on the outside payee keep the names `bank_account_number` and `ifsc_code`, because the audit writer redacts by those fragments (`code/backend/shared/src/main/java/com/infinevo/shared/audit/AuditWriter.java:58,74-75`). Shape copies `core.employee_bank` (`code/backend/migration/src/main/resources/db/migration/core/V019__employee_bank.sql:4-18`), with `transfer_type` as V260 (`core/V260__employee_bank_transfer_type_and_narration.sql:10-16`). Account number is text, never numeric (`V019:23-25`).

Permissions (new, V306, granted with V302's function-plus-trigger pattern, `core/V302__letter_templates.sql:121-181`):

| Action | Granted to |
|---|---|
| `payroll.payee.read` | payroll officer (`payroll-officer`), HR (`hr`), tenant admin, platform admin |
| `payroll.payee.manage` | payroll officer (`payroll-officer`), HR (`hr`), tenant admin, platform admin |

Role codes as V302 grants them (`core/V302__letter_templates.sql:141-148`). Menu item `payroll.payees` in `PayrollNavigation`, as `SETTLEMENTS` (`code/backend/payroll/src/main/java/com/infinevo/payroll/navigation/PayrollNavigation.java:38-44`), action `payroll.payee.read`, so HR sees it too. Bill permissions are W-125.7's and do not change: HR can read bills through `payroll.payee.read`, but creating and approving bills stay with the payroll officer and the admins.

## 5. Frontend changes

| Area | Change |
|---|---|
| `code/frontend/src/payroll/payees/PayeesPage.jsx`, `PayeeDrawer.jsx`, `payeeService.js` | List (name, type, kind, PAN status, own rate, status); drawer with tabs Details, Bank (outside only; linked shows "from the employee record"), Certificates; Close |
| `code/frontend/src/payroll/index.js` | Route `/payroll/payees` |

PAN input uses the rule of the deductor screen (`code/frontend/src/payroll/settings/TdsDeductorSettings.jsx:145`). Account number shows masked except the last four digits.

## 6. Database changes (V306, `code/backend/migration/src/main/resources/db/migration/payroll/V306__payees.sql`)

| Table | Tenant-aware? | Notes |
|---|---|---|
| `payroll.payee` (tenant_id, payee_type CHECK IN ('LINKED','OUTSIDE'), employee_id NULL FK core.employee, legal_name NULL, constitution, pan CHAR(10) NULL CHECK pattern, pan_inoperative, gstin NULL, email, phone, address, default_kind_code FK reference.tds_payment_kind, own_rate_percent NUMERIC(5,2) NULL, own_rate_reason, fee_basis CHECK IN ('FIXED','HOURLY','DAILY','MONTHLY') NULL, fee_rate NUMERIC(19,4) NULL, payment_mode, account_holder_name, bank_name, ifsc_code, bank_account_number, bank_account_type, transfer_type, status CHECK IN ('ACTIVE','CLOSED'), closed_on, audit columns) | **Yes**, `tenant_id` + RLS | CHECK: `LINKED` ⇒ employee_id set and pan/bank NULL; `OUTSIDE` ⇒ employee_id NULL and legal_name set. Unique `uk_payee_tenant_employee_open (tenant_id, employee_id) WHERE status='ACTIVE'`; indexes `(tenant_id, status)`, `(tenant_id, pan)`, `(tenant_id, employee_id)` |
| `payroll.payee_tds_certificate` (tenant_id, payee_id FK, certificate_number, kind_code FK, rate_percent NUMERIC(5,2), valid_from, valid_to, amount_limit NUMERIC(19,4), retired_at, audit columns) | **Yes**, `tenant_id` + RLS | CHECK valid_to ≥ valid_from; index `(tenant_id, payee_id, kind_code, valid_from)` |
| `reference.action` rows `payroll.payee.read`, `payroll.payee.manage`; `core.grant_payee_actions` + tenant trigger + backfill | catalogue | As V302 |

## Standing rules

| Rule | This part |
|---|---|
| `tenant_id` + RLS outside `reference` | Both new tables |
| Flyway, schema-qualified | V306 only; `payroll.`, `reference.`, `core.` named on every statement |
| Money / `BigDecimal` | `fee_rate`, `amount_limit` NUMERIC(19,4) via `Money`; rates NUMERIC(5,2) |
| Index on `tenant_id` + lookup | Every index and every FK column, `tenant_id` first |
| Expand / contract | New tables only |
| Module boundary | payroll reads employee, PAN, bank and nature only through `core` (`EmployeeIdentificationService`, `EmployeeBankRepository`, W-125.3's port); nothing in hrms |
| GAP_INVENTORY | No overlap (same grep as W-125.5) |

## AI helper

| Screen / step | Brings |
|---|---|
| Payees | **Help article** `help/articles/payees.md` (route `/payroll/payees`) and a `screens.json` entry, so `HelpArticlesMatchTheMenuTest` passes |
| Look up a payee | **Read tool** `payee_lookup` by name: type, kind, PAN status (never the PAN), own rate vs company rate, certificates in force. No id to the model; names and addresses wrapped as other people's text |
| Add an outside payee | **Action behind Confirm** `payee_create`: name, constitution, kind, PAN; same checks as the screen; caller's `payroll.payee.manage`. Bank details are entered on the screen only, never through the model |

## 7. Tests

| Type | Covers |
|---|---|
| Unit `PayeeServiceTest` | Linked to an `EMPLOYEE`-nature person refused; second open payee for one employee refused; contractor kind vs constitution; PAN 4th-letter warning; own rate below suggestion needs reason; close blocks nothing retroactive |
| Unit `PayeeTdsCertificateTest` | Overlap for the same kind refused; nil rate allowed; to before from refused |
| Unit `PayeeControllerTest` | Read/manage permissions; bank number masked in the response |
| IT `PayeeIT` | V306 applies; `hr`, `payroll-officer` and `tenant-admin` hold both actions in every tenant and a new tenant; linked payee shows the employee's PAN and bank; RLS isolates tenants; audit row has the account number redacted; a future `closed_on` still allows a bill dated before it; reopen clears it |
| Frontend `PayeesPage.test.jsx`, `PayeeDrawer.test.jsx` | Linked vs outside forms; certificate add; PAN status tag |

## 8. Verification

```bash
cd code/backend && ./mvnw -pl payroll -am test -Dtest='PayeeServiceTest,PayeeTdsCertificateTest,PayeeControllerTest,PayrollNavigationTest' -Dsurefire.failIfNoSpecifiedTests=false
# Expected: BUILD SUCCESS, 0 failures
cd code/backend && ./mvnw verify -Dit.test=PayeeIT -Dfailsafe.failIfNoSpecifiedTests=false
# Expected: BUILD SUCCESS
cd code/backend && ./mvnw -pl app -am test -Dtest=HelpArticlesMatchTheMenuTest -Dsurefire.failIfNoSpecifiedTests=false
# Expected: BUILD SUCCESS
cd code/frontend && npm test -- src/payroll/payees/
# Expected: all tests pass
```

By hand: link a CONSULTANT-type employee → PAN and bank shown from the employee record; try a PERMANENT employee → refused. Add an outside firm "ABC Caterers" with PAN `AAAFA1234B`, kind Contractor – firm → saved; change constitution to Individual → warning on the PAN letter. Add a certificate at 0.5% for 2026-04-01 to 2027-03-31, limit ₹5,00,000.

## 9. Risks

| Risk | Mitigation |
|---|---|
| Bank details of vendors leak into the audit log | Column names match the redaction list; IT checks it |
| Consultant's PAN held twice and drifting | Linked payees never store PAN or bank; they read the employee record |
| Inoperative PAN rule not confirmed under the 2025 Act (`tds_law_2026.md:82`) | Manual tick box, default off; W-125.7 treats it as no PAN |

## 10. Rollback

Revert the code; drop the two tables, the grant function and trigger, and the two action rows. No bill refers to a payee until W-125.7 ships.
