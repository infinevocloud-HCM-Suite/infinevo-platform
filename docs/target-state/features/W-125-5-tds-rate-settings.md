# Feature: TDS rates for consultant and contractor payments

| Field | Value |
|---|---|
| **Feature ID** | W-125.5 |
| **Owner** | |
| **Apps touched** | payroll backend (rate settings, history, navigation item), frontend (Payroll → Settings → TDS rates), migration V305 (tables, action and grants) |
| **Status** | Ready |
| **Approved by** | Founder, in chat 2026-12-05 |
| **Depends on** | — |
| **Size** | M |
| **Build order** | Not in `docs/target-state/09-build-order.md`; W-125 is new (founder, 2026-12-05) |

## Founder decisions (2026-12-05)

| Question | Decision |
|---|---|
| Who sets the TDS rates for consultants and contractors | **The company.** The app suggests the legal rate per payment kind |
| Suggested rates | Professional fees 10%; technical services / call centre 2%; contractor individual or HUF 1%; contractor firm or company 2%; director sitting fees 10% with no threshold; no PAN 20% |
| Company rate below the suggestion | Allowed, with a **warning**; who changed what and when is recorded |
| Thresholds | Stored as **editable data**, not code: ₹50,000 a year for professional and technical; contractor ₹30,000 a bill or ₹1,00,000 a year |
| Where | Payroll → Settings → **TDS rates** (`/payroll/settings/tds-rates`), a new tab next to TDS and TDS deductor |
| Company rate below the suggestion (2026-12-05) | Confirmed: allowed with a **warning** and a **required reason**, kept in the history |
| Professional and technical threshold (2026-12-05) | **Pre-filled at ₹50,000** a year. It stays editable data |
| Raising a threshold (2026-12-05) | **HR, tenant admin and payroll officer** may raise a threshold above the suggestion, with a **required reason** kept in the history. A new action `payroll.tds_rate.manage` covers every save and reset on this screen, granted to those three roles and platform admin |

## 1. Problem

Payroll has no rate for any payment that is not salary. Salary TDS is a slab engine spread over the months left (`code/backend/payroll/src/main/java/com/infinevo/payroll/tds/TdsSpread.java:46-66`). The bills of W-125.7 need a flat rate and a threshold per payment kind, set by the company, with the legal figure beside it.

## 2. Scope

**In scope**

| # | What |
|---|---|
| 1 | **Suggested values as reference data**: five payment kinds with their Act reference (s.393(1) Table Sl. No. and sub-item), suggested rate, threshold rule, thresholds and no-PAN rate, dated by `effective_from` so a later Finance Act adds rows instead of editing code |
| 2 | **Company values**: per kind, the company's rate, single-bill threshold, yearly threshold and no-PAN rate. A kind with no saved row uses the suggestion |
| 3 | **Warning** when the company rate or no-PAN rate is below the suggestion, or a threshold is above it. Either case needs a **reason** to save (400 without one) |
| 4 | **History**: every save and every reset, with before and after values, who and when, and the reason |
| 5 | **Read service** for W-125.6 and W-125.7: `TdsPayeeRateService.effective(kindCode)` returns company values, suggestion and the source of each |
| 6 | **Screen**: Payroll → Settings → TDS rates |

**Out of scope**: royalty, non-compete, s.393(1) Sl. 6(ii) (payment by an individual or HUF, Form 141), non-residents (Form 144); Form 140 payment codes (W-125.10 adds them when Protean's layout arrives); rates dated per company (a bill snapshots the rate it used, W-125.7).

**Payment kinds seeded** (effective from 2026-04-01; values from the research notes, `.claude/outputs/research_notes/TDS for consultants and contractors/tds_law_2026.md:51-61`)

| Code | Name | Sl. No. | Sub-item | Rate | Threshold rule | Single bill | Year | No PAN |
|---|---|---|---|---|---|---|---|---|
| `PROFESSIONAL_FEES` | Professional fees | 6(iii) | D(b) | 10.00 | `ANNUAL` | — | 50,000 | 20.00 |
| `TECHNICAL_FEES` | Technical services, call centre | 6(iii) | D(a) | 2.00 | `ANNUAL` | — | 50,000 | 20.00 |
| `CONTRACTOR_INDIVIDUAL` | Contractor – individual or HUF (incl. manpower supply) | 6(i) | D(a) | 1.00 | `SINGLE_OR_ANNUAL` | 30,000 | 1,00,000 | 20.00 |
| `CONTRACTOR_OTHER` | Contractor – firm, company, others (incl. manpower supply) | 6(i) | D(b) | 2.00 | `SINGLE_OR_ANNUAL` | 30,000 | 1,00,000 | 20.00 |
| `DIRECTOR_FEES` | Director sitting fees (not salary) | 6(iii) | D(b) | 10.00 | `NONE` | — | — | 20.00 |

Manpower supply sits under the contractor kinds because the Finance Act 2026 made it "work" (`tds_law_2026.md:202,212`); the help article says so.

## 3. Flow

```
Payroll → Settings → TDS rates → table of kinds (suggested | company | thresholds | no PAN | warning)
  → Edit a row → Save (reason asked if a rate is below or a threshold above the suggestion) → history row
  → Reset to suggestion → company row removed → history row
  → History drawer: date, who, field, before → after, reason
```

## 4. Backend changes

| Module | File | Change |
|---|---|---|
| payroll | `tdsrate/TdsPaymentKind.java`, `TdsPaymentKindRule.java` (read-only entities on `reference`) | The kinds and their dated suggestions |
| payroll | `tdsrate/TdsPayeeRateSetting.java` (`@Audited`), `TdsPayeeRateHistory.java` | Company values; history row per save or reset, as `PtHistory` (`code/backend/payroll/src/main/java/com/infinevo/payroll/statutory/pt/PtHistory.java:21-24`) |
| payroll | `tdsrate/TdsPayeeRateService(Impl).java` | `list()`, `save(kind, request)`, `reset(kind)`, `history(kind)`, `effective(kind, onDate)`. Rates 0–100, thresholds ≥ 0, `BigDecimal` compared with `compareTo` |
| payroll | `tdsrate/TdsPayeeRateController.java` | `/api/v1/payroll/settings/tds-rates`: `GET`, `PUT /{kind}`, `DELETE /{kind}/override`, `GET /{kind}/history` — the shape of `ProfessionalTaxController` (`code/backend/payroll/src/main/java/com/infinevo/payroll/statutory/pt/ProfessionalTaxController.java:28,52,60,67`) |

Permissions: one new action, `payroll.tds_rate.manage` (founder, 2026-12-05), so HR can raise a threshold without holding every payroll setting. `PUT` and `DELETE` need it. `GET` takes `payroll.tds_rate.manage`, `payroll.settings.manage` or `payroll.statutory_report.read` (as `TaxDeductorController.java:44-47`). Granted in V305 to `platform-admin`, `tenant-admin`, `payroll-officer` and `hr` by a function + `AFTER INSERT ON core.tenant` trigger + backfill, the pattern of `core/V302__letter_templates.sql:122-181` (role codes `:141-148`, platform tenant skipped `:134`).

Menu: the payroll settings item is gated on `payroll.settings.manage` (`code/backend/payroll/src/main/java/com/infinevo/payroll/navigation/PayrollNavigation.java:115-121`), which HR does not hold. So a new item `payroll.tds_rates` (`/payroll/settings/tds-rates`, target `GET /api/v1/payroll/settings/tds-rates`, action `payroll.tds_rate.manage`, shape of `SETTLEMENTS`, `PayrollNavigation.java:38-44`) mounts the route for HR. Inside `SettingsLayout`, a user without `payroll.settings.manage` sees only the TDS rates tab.

## 5. Frontend changes

| Area | Change |
|---|---|
| `code/frontend/src/payroll/settings/TdsRatesScreen.jsx` + `tdsRateService.js` | Table of the five kinds; inline edit; amber warning tag per row; reason box when a rate is below or a threshold above the suggestion; Reset; History drawer |
| `SettingsLayout.jsx` | New item `/payroll/settings/tds-rates`, "TDS rates", after TDS deductor (`code/frontend/src/payroll/settings/SettingsLayout.jsx:77-81`); only this item shown to a user without `payroll.settings.manage` |
| `payroll/index.js` | Route wrapped in `SettingsLayout`, as the TDS deductor route (`code/frontend/src/payroll/index.js:215-218`) |

## 6. Database changes (V305, `code/backend/migration/src/main/resources/db/migration/payroll/V305__tds_payee_rates.sql`)

| Table | Tenant-aware? | Notes |
|---|---|---|
| `reference.tds_payment_kind` (code PK, name, act_section, table_sl_no, sub_item, sort_order) | **No** — national law, `reference` (D-08; precedent `reference/V004__reference_tax_masters.sql:1-13`) | Seeded with five rows |
| `reference.tds_payment_kind_rule` (kind_code FK, effective_from, effective_to NULL, suggested_rate NUMERIC(5,2), threshold_rule CHECK IN ('NONE','ANNUAL','SINGLE_OR_ANNUAL'), single_bill_threshold NUMERIC(19,4) NULL, annual_threshold NUMERIC(19,4) NULL, no_pan_rate NUMERIC(5,2)) | **No** | Unique (kind_code, effective_from); seeded from 2026-04-01 |
| `payroll.tds_payee_rate_setting` (tenant_id, kind_code FK, rate_percent, single_bill_threshold, annual_threshold, no_pan_rate_percent, audit columns) | **Yes**, `tenant_id` + RLS | Unique `uk_tds_payee_rate_setting_tenant_kind (tenant_id, kind_code)`, shape of `payroll.org_pt_override` (`payroll/V065__org_pt_override.sql:4-15`) |
| `payroll.tds_payee_rate_history` (tenant_id, kind_code, operation CHECK IN ('SET','RESET'), before JSONB, after JSONB, below_suggestion, reason, changed_at, changed_by UUID) | **Yes**, `tenant_id` + RLS | Index `(tenant_id, kind_code, changed_at DESC)`, as `payroll/V067__pt_history.sql:4-16` |

Also in V305: `reference.action` row `payroll.tds_rate.manage`; `core.grant_tds_rate_actions(p_tenant_id)` + tenant trigger + backfill, as V302 (§4 Permissions).

Grants to `app_user`: `SELECT` on the reference tables; `SELECT, INSERT, UPDATE, DELETE` on the setting; `SELECT, INSERT` only on the history (rows are never changed). One script names all three schemas (`reference`, `payroll`, `core` for the grants), as `core/V302__letter_templates.sql:121` writes to `reference` from `core/`.

## Standing rules

| Rule | This part |
|---|---|
| `tenant_id` + RLS outside `reference` | Both payroll tables, the history included; the two reference tables carry none (`ReferenceSchemaIT` still passes) |
| Flyway, schema-qualified | V305 only; every statement names `reference.`, `payroll.` or `core.` |
| Money / `BigDecimal` | Thresholds NUMERIC(19,4) (`Money`, `code/backend/shared/src/main/java/com/infinevo/shared/money/Money.java:26`); rates NUMERIC(5,2) |
| Index on `tenant_id` + lookup | Both unique/lookup indexes lead with `tenant_id` |
| Expand / contract | New tables only |
| Module boundary | payroll code only; the migration adds one action and its grants to core's catalogue, as V302 does |
| GAP_INVENTORY | No overlap (grep for 194, consultant, contractor, vendor, 206AA, 26Q, 16A: no hits) |

## AI helper

| Screen / step | Brings |
|---|---|
| TDS rates | **Help article** `code/backend/core/src/main/resources/help/articles/tds-rates.md`, route `/payroll/settings/tds-rates`, plus the `sub-routes.json` entry (as `/payroll/settings/tds`, `sub-routes.json:66-69`) so `HelpArticlesMatchTheMenuTest` passes |
| Rates in force | **Read tool** `tds_payee_rates`: per kind, the company rate, suggestion, thresholds and the last change (date, role, reason wrapped as other people's text) |
| Change one rate or threshold | **Action behind Confirm** `tds_payee_rate_set` (W-114.8 pattern, `AiActionExecutor`, `code/backend/core/src/main/java/com/infinevo/core/ai/action/AiActionExecutor.java:12`): same checks as the screen, reason required when a rate is below or a threshold above the suggestion, caller's `payroll.tds_rate.manage` |

## 7. Tests

| Type | Covers |
|---|---|
| Unit `TdsPayeeRateServiceTest` | Suggestion used with no row; save writes history; rate below the suggestion without reason refused; professional threshold raised from 50,000 to 75,000 without reason refused, with reason saved and in history; threshold lowered needs no reason; reset deletes and writes history; `effective` picks the rule in force on a date |
| Unit `TdsPayeeRateControllerTest` | `payroll.tds_rate.manage` needed on PUT/DELETE; GET also open to `payroll.settings.manage` and `payroll.statutory_report.read`; 400 on rate > 100 |
| Unit `PayrollNavigationTest` | `payroll.tds_rates` item shown to a holder of `payroll.tds_rate.manage` |
| IT `TdsPayeeRateIT` | V305 applies; five seeded kinds, professional and technical at 50,000; `hr`, `payroll-officer` and `tenant-admin` hold `payroll.tds_rate.manage` in every tenant and a new tenant; tenant A cannot read tenant B's setting or history (RLS) |
| Frontend `TdsRatesScreen.test.jsx`, `SettingsLayout.test.jsx` | Warning and reason box for a rate below and a threshold above the suggestion; reset; menu item present; only TDS rates shown without `payroll.settings.manage` |

## 8. Verification

```bash
cd code/backend && ./mvnw -pl payroll -am test -Dtest='TdsPayeeRateServiceTest,TdsPayeeRateControllerTest,PayrollNavigationTest' -Dsurefire.failIfNoSpecifiedTests=false
# Expected: BUILD SUCCESS, 0 failures
cd code/backend && ./mvnw verify -Dit.test='TdsPayeeRateIT,ReferenceSchemaIT' -Dfailsafe.failIfNoSpecifiedTests=false
# Expected: BUILD SUCCESS; ReferenceSchemaIT still finds no tenant_id in reference
cd code/backend && ./mvnw -pl app -am test -Dtest=HelpArticlesMatchTheMenuTest -Dsurefire.failIfNoSpecifiedTests=false
# Expected: BUILD SUCCESS
cd code/frontend && npm test -- src/payroll/settings/TdsRatesScreen.test.jsx src/payroll/settings/SettingsLayout.test.jsx
# Expected: all tests pass
```

By hand: set Professional fees to 5% → amber warning, reason asked; save → History shows 10.00 → 5.00, your name, the reason; Reset → back to 10% with a RESET row. As HR, raise the professional yearly threshold to ₹75,000 → warning, reason asked; save → History shows 50,000 → 75,000 with the reason.

## 9. Risks

| Risk | Mitigation |
|---|---|
| The professional threshold figure in law changes | Pre-filled at ₹50,000 (founder, 2026-12-05). It is editable data: a company can change it, and a later rule row corrects the suggestion without code |
| D(a)/D(b) letters come from two blogs only | Stored as data on the reference row, shown only as a label |
| A company lowers a rate or raises a threshold by mistake | Warning, required reason, full history |
| HR can now change rates as well as thresholds | One action for the screen keeps it simple; every change below or above the suggestion needs a reason and is in the history |

## 10. Rollback

Revert the code; drop the four tables, the grant function and trigger, and the action row. No other table refers to them until W-125.6 ships.
