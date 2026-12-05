# Feature: Form 140 quarterly return for consultant and contractor TDS

| Field | Value |
|---|---|
| **Feature ID** | W-125.10 |
| **Owner** | |
| **Apps touched** | payroll backend (challans, returns, Form 140 statement), frontend (Quarterly TDS return screen), migration |
| **Status** | Ready |
| **Approved by** | Founder, in chat 2026-12-05 |
| **Depends on** | W-125.7 (bills, TDS deduction ledger) |
| **Build order** | Not in `docs/target-state/09-build-order.md`; W-125 is new (founder, 2026-12-05) |
| **Size** | L |

## Founder decisions (2026-12-05)

| Question | Decision |
|---|---|
| Which return | **Form 140** (was 26Q) for consultants and contractors; certificate Form 131 (W-125.11) |
| Portal file | **Waits for Protean's official Form 140 layout**, as the Form 138 Q4 file does (W-89). The statement CSV ships now |
| Salary returns | Form 138 and Form 130 do not change |
| TDS on what | The bill amount excluding GST |

## 1. Problem

Challans and filed returns are salary-only. `payroll.tds_challan` has no form column (`code/backend/migration/src/main/resources/db/migration/payroll/V225__tds_challans.sql:6-26`). `payroll.tds_return` allows one row per year and quarter (`V225:96`), so a quarter cannot be marked filed for Form 138 and Form 140 separately. Allocation is to a pay run and an employee only (`V225:45-64`). The Form 138 statement reads **every** challan of the quarter (`code/backend/payroll/src/main/java/com/infinevo/payroll/compliance/form24q/Form24QAnnexure1ServiceImpl.java:101-102`) and finds the previous token by year and quarter only (`Form24QAnnexure1ServiceImpl.java:463-466`), so a Form 140 challan would leak into the salary file.

Form 140 facts (research notes `tds_law_2026.md` Q5): filed under s.397(3)(b), rule 219; due 31 Jul, 31 Oct, 31 Jan, 31 May; Part B carries the challans (BSR code, serial, minor head, date, mode); filed with an FVU file whose version must match the portal. The 4-digit payment codes that replace 194J / 194C, the deduction-reason flags and the FVU layout are **not confirmed** (`tds_law_2026.md` Gaps: "UNVERIFIED: the full official 1001–1092 code list").

## 2. Scope

**In scope**

| # | What |
|---|---|
| 1 | **Challans gain a form**: `138` or `140`. Every existing challan is `138`. Recording a challan asks which form; it cannot be changed once allocated |
| 2 | **Filed returns per form**: `tds_return` gains `form`; unique key becomes `(tenant_id, form, financial_year, quarter)`. Mark filed, reopen and the lock on challans work per form. Filing Form 140 Q3 does not lock Form 138 Q3 |
| 3 | **Form 138 untouched in effect**: its statement, allocation candidates and previous-token lookup read form `138` only |
| 4 | **Allocate a Form 140 challan** to TDS deductions in W-125.7's ledger for the challan's quarter. Same rules as salary (`docs/target-state/features/W-89-1-tds-challans.md` §0 "Allocation"): no deduction covered beyond its TDS (all challans together), no challan beyond its tax + surcharge + cess, re-allocate replaces, 0 removes, one quarter's allocations saved one at a time, refused while the quarter is filed. A pay-run allocation on a `140` challan, or a deduction allocation on a `138` challan, is refused |
| 5 | **Quarter of a deduction**: the quarter of the deduction date W-125.7 records (credit or payment, whichever is earlier) |
| 6 | **Form 140 statement preview** for a year and quarter (tax year 2026-27 on; earlier years are 26Q and refused): deductor block (as Form 138, `Form138DeductorResolver`); per challan its deductees; per deductee row: payee name, PAN or `PANNOTAVBL`, payment kind, old section for reference (194J(b), 194J(a), 194C, 194J(ba)), amount paid or credited (excluding GST), date, TDS, rate applied, reason in words (no PAN 20%, lower-deduction certificate number, below threshold no TDS), challan covering it |
| 7 | Totals: bills, amount paid, TDS deducted, covered, not covered, payees without PAN |
| 8 | **Problems list** in plain words, as Form 138 has (`W-89-1` §0 "Problems list"): no deductor, uncovered TDS, over-covered, previous Form 140 quarter not marked filed, and always, until the layout lands: "Protean has not yet published the Form 140 file layout; the portal file will be made when it is" (the same wording style as `Form24QAnnexure1ServiceImpl.java:375`) |
| 9 | **Statement CSV** download now. **Portal file** (`TXT`) refused with the problems list, as Form 138 Q4 is (`Form24QAnnexure2ServiceImpl.java:268`) |
| 10 | Screen: the existing Quarterly TDS return page gets a **Form 138 / Form 140** switch |

**Out of scope**: the Form 140 portal file itself (next part, when Protean publishes the layout and the payment codes are confirmed); correction returns; Form 144 (non-residents); Form 141; interest and late-fee calculation; challan payment online.

## 3. Flow

```
Bills approved / paid (W-125.7) → deductions in the ledger, dated
Quarterly TDS return → Form 140 → Record challan (form 140) → Allocate to deductions
→ Preview + problems → Statement CSV → file on the portal outside the app (until our file ships)
→ Mark filed with token → challans locked → W-125.11 certificates turn final
```

## 4. Backend changes

| Module | File | Change |
|---|---|---|
| payroll | `challan/TdsForm.java` (new enum `F138("138")`, `F140("140")`) | The form |
| payroll | `challan/TdsChallan.java` (fields at `:20-90`), `TdsChallanRequest`, `TdsChallanResponse` | `form`; request default `138` so today's frontend keeps working |
| payroll | `challan/TdsReturn.java` (`:13-53`), `TdsReturnResponse` | `form` |
| payroll | `challan/TdsChallanRepository.java` (`:20-53`) | List and `lockQuarter` take the form |
| payroll | `challan/TdsReturnRepository.java` (`:11-15`) | Every finder takes the form |
| payroll | `challan/TdsChallanServiceImpl.java` | `list` (`:132-137`), `markFiled` (`:379-401`), `reopen` (`:404-411`), `returns` (`:415-419`), `refuseFiled`/`isFiled` (`:482-499`) work per form; `allocate` (`:164`) and `candidates` (`:315`) refuse a `140` challan |
| payroll | `challan/TdsChallanPayeeAllocation.java` (+ repository) | New entity for V308's table |
| payroll | `challan/PayeeAllocationService.java` (+Impl) | Deduction candidates for a `140` challan and allocate, with the rules of §2 row 4 |
| payroll | `challan/TdsChallanController.java` (`:32-135`) | `form` query param (default `138`) on list and returns; `GET /{id}/deduction-candidates`, `POST /{id}/allocate-deductions` |
| payroll | `compliance/form24q/Form24QAnnexure1ServiceImpl.java` | Challans read with form `138` (`:101-102`); `previousStatement` reads form `138` (`:449-466`) |
| payroll | `compliance/form140/Form140StatementService.java` (+Impl), `Form140PreviewResponse`, `Form140CsvFormatter`, `Form140Controller` | `GET /api/v1/payroll/compliance/140/{fy}/{quarter}` and `/export?format=CSV|TXT`; `payroll.tax.view` reads, `payroll.tax.manage` writes (as `Form24QController.java:41-75`) |
| payroll | `compliance/form140/Form140PaymentCodes.java` | Map from W-125.5's payment kinds to the Form 140 payment code; every value empty until confirmed (open question 1). Old section labels kept for the CSV |

Reading the ledger: W-125.7's deduction rows (payee, bill, deduction date, amount excluding GST, rate, reason, TDS) are in the same module, so they are read directly. Payee PAN and kind come from W-125.6.

## 5. Frontend changes

| Area | Change |
|---|---|
| Payroll → Quarterly TDS return (`code/frontend/src/payroll/form24q/Form24QPage.jsx`, route `/payroll/tax/tds-return`, `code/frontend/src/payroll/index.js:212`) | Form switch (138 / 140) beside year and quarter; for 140: challan list of form 140, preview table and totals, problems list, Statement CSV, portal file button off with the reason, Mark filed / Reopen for form 140 |
| `ChallanModal.jsx` | Form shown (taken from the switch) |
| `ChallanAllocationDrawer.jsx` | For a 140 challan, lists deductions (payee, bill no., date, TDS, other challans, this challan) instead of pay runs; Fill remaining; Save |
| `form24QService.js` | `form` param; new endpoints |

## 6. Database changes

| Migration | Change | Tenant-aware? | Reversible? |
|---|---|---|---|
| `payroll/V308__tds_form_140.sql` | `ALTER TABLE payroll.tds_challan ADD COLUMN form VARCHAR(3) NOT NULL DEFAULT '138' CHECK (form IN ('138','140'))`; `CREATE INDEX idx_tds_challan_tenant_form_fy_quarter ON payroll.tds_challan (tenant_id, form, financial_year, quarter)` | existing `tenant_id` + RLS (`V225:34-43`) | drop column and index |
| same | `ALTER TABLE payroll.tds_return ADD COLUMN form VARCHAR(3) NOT NULL DEFAULT '138' CHECK (...)`; `CREATE UNIQUE INDEX uk_tds_return_form_quarter ON payroll.tds_return (tenant_id, form, financial_year, quarter)`; then `DROP INDEX payroll.uk_tds_return_quarter` | existing RLS (`V225:98-107`) | recreate the old index only while no `140` row exists |
| same | `CREATE TABLE payroll.tds_challan_payee_allocation` (id, `tenant_id NOT NULL REFERENCES core.tenant`, `challan_id REFERENCES payroll.tds_challan ON DELETE CASCADE`, `deduction_id` → W-125.7's ledger table, `allocated_tax`, `allocated_surcharge`, `allocated_cess` `NUMERIC(14,2)` ≥ 0, four audit columns); unique `(tenant_id, challan_id, deduction_id)`; index `(tenant_id, deduction_id)`; RLS `tenant_isolation` as `V225:72-81` | yes | drop table |

Every statement names the `payroll.` schema (`code/backend/migration/README.md` "Always name the schema").

| Standing rule | Impact |
|---|---|
| `tenant_id` + RLS on new tables | The one new table has both |
| Flyway, schema-qualified | V308 under `code/backend/migration/.../payroll/`; next free after V307 |
| Money / `BigDecimal` | `NUMERIC(14,2)` as the existing challan columns; `BigDecimal` in Java, `compareTo` |
| Index on `tenant_id` + lookup | All new indexes lead with `tenant_id` |
| Expand / contract | Columns added with a default; existing rows become `138`. The only drop is the narrower unique index, replaced first by the wider one in the same script |
| Module boundaries | All in payroll; core only for employee and tenant data |

No overlapping `legacy/docs/GAP_INVENTORY.md` ids.

## 7. AI helper

| Step | What the helper brings |
|---|---|
| Form 140 on the Quarterly TDS return | **Help**: extend `core/src/main/resources/help/articles/tds-return.md` with a Form 140 section (same screen, so `HelpArticlesMatchTheMenuTest` needs no new key) |
| Form 140 status | **New read tool** `tds_return_status` (none exists today; `code/backend/payroll/src/main/java/com/infinevo/payroll/ai/` has no challan or return tool) with a `form` argument (138 or 140): deducted, covered, not covered, payees without PAN and the problems list for a quarter. Payee names are other people's text, wrapped; no ids to the model |
| Record, allocate, mark filed | **No action.** These copy figures from a bank challan and a filing acknowledgement; a typo there goes to the tax department. The officer types them on the screen |

## 8. Tests

| Type | Name | Covers |
|---|---|---|
| Unit | `Form140CsvFormatterTest` | Columns, no-PAN row, lower-deduction row, below-threshold row, amounts excluding GST |
| Unit | `Form140StatementServiceImplTest` | Quarter by deduction date; problems list always holds the layout line; TXT refused; year before 2026-27 refused |
| IT | `TdsChallanFormIT` | Existing challans read as 138; 138 and 140 Q3 filed independently; filing 140 locks only 140 challans; `uk_tds_return_form_quarter` allows one row per form |
| IT | `PayeeAllocationIT` | Allocation caps (deduction and challan); concurrent saves serialised; pay-run allocation on a 140 challan refused and the reverse; tenant isolation on the new table |
| Existing | `Form24QAnnexure1ServiceTest`, `Form138FileTest`, `TdsChallanIT`, `TdsChallanServiceTest` | Still green; new case: a 140 challan in the quarter does not appear in the Form 138 preview or file |
| Frontend | `Form24QPage.test.jsx`, `ChallanAllocationDrawer.test.jsx` | Form switch; 140 drawer lists deductions; portal button off with the reason |

## 9. Verification

```
cd code/backend && ./mvnw -pl payroll -am verify -Dtest='Form140*Test,Form24QAnnexure1ServiceTest,Form138FileTest,TdsChallanServiceTest' -Dit.test='TdsChallanFormIT,PayeeAllocationIT,TdsChallanIT' -Dsurefire.failIfNoSpecifiedTests=false
cd code/frontend && npx vitest run src/payroll/form24q && npm run lint && npm run build
node .claude/scripts/check-done.mjs   # tenant_id + RLS, Flyway, BigDecimal gates all pass
```

Expected: all named tests pass, `BUILD SUCCESS`; vitest green; the Form 138 Q3 2026-27 `.txt` for the test tenant is byte-identical before and after the change.

## 10. Risks

| Risk | Mitigation |
|---|---|
| A 140 challan leaks into the Form 138 file | Annexure I reads form 138 only; the existing IT plus a new assertion |
| Old code running during deploy sees two returns for one quarter | A `140` row can only be written by the new code; the old pods are gone by then |
| Payment codes or flags wrong in the file | The portal file is not built until the official layout is in hand |

## 11. Rollback

Revert the code; a down script drops the new table and the two `form` columns and recreates `uk_tds_return_quarter` (only possible while no quarter has both forms filed).

## 12. Open questions

| # | Question | Blocks |
|---|---|---|
| 1 | The official Form 140 **payment codes** for professional, technical, contractor (individual/HUF, other) and director sitting fees. Two blogs give 1026/1027/1028 and 1023/1024, and they do not agree (`tds_law_2026.md` Q5) | **Portal file only.** The CSV shows the kind and the old section |
| 2 | The Form 140 **deduction-reason flags** (no PAN, lower-deduction certificate, below threshold) and whether a below-threshold payment must be reported | **Portal file only** |
| 3 | Protean's **Form 140 FVU layout** and version | **Portal file only** |
| 4 | Does one challan carry one payment code (as 26Q's challan did), so a challan must be per kind? | **Portal file only**; the CSV groups by challan either way |
