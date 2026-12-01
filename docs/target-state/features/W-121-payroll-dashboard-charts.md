# Feature: Payroll Dashboard Charts & Layout

> Spec for Item #3 (Part 1: Payroll) of the self-service & dashboard enhancement batch.
> Split from #3 (`W-121` Payroll vs `W-122` HRMS) per `.claude/skills/plan-feature/SKILL.md` size cap (1 backend module / 1 frontend area per ticket).
> Follows `docs/target-state/features/TEMPLATE.md`.

| Field | Value |
|---|---|
| **Feature ID** | `W-121` · `FE-PAYROLL` |
| **Owner** | krushna |
| **Apps touched** | `code/frontend` (`package.json`, `src/shared/ui`, `src/payroll/dashboard`) |
| **Related gaps** | Manager dashboard audit (plain cards/tables, no chart library installed) |
| **Status** | Draft *(pending manager / founder approval before coding — `CONVENTIONS.md` rule 1)* |
| **Approved by** | *(pending)* |
| **Approved on** | — |

---

## Size cap

| Axis | This spec | Limit |
|---|---|---|
| Backend module (`core`, `hrms`, `payroll`, `shared`) | none (all data already returned by `GET /v1/payroll/dashboard`) | 1 |
| Flyway migration | none | 1 |
| Externally testable behaviour | `/payroll/dashboard` renders 4 top KPI tiles (with MoM net-pay arrow), 4 interactive charts (`months`, `statutory`, `included vs skipped`), and existing detail tables at the bottom | 1 |
| Frontend area | `payroll/dashboard` (+ `recharts` dependency and shared semantic colour tokens) | 1 |

---

## 1. Problem

| # | Today | Evidence |
|---|---|---|
| 1 | `/payroll/dashboard` renders only text/number cards (`CurrentRunCard`, `HeadcountCard`, `StatutoryTiles`) and two tables (`YearTable`) with no visual charts. | `code/frontend/src/payroll/dashboard/DashboardPage.jsx:85-109`, `CurrentRunCard.jsx:41-52`, `HeadcountCard.jsx:15-35` |
| 2 | No chart library is installed in `code/frontend/package.json`. | `code/frontend/package.json:20-34` |
| 3 | The API already returns monthly `gross`, `deductions`, `tax`, `net_pay`, `statutory` breakdown (`epf`, `esi`, `professional_tax`, `tds`), and `employees.as_at_run` (`included`, `skipped`, `skipped_by_reason`). | `code/frontend/src/payroll/dashboard/dashboardFixture.js:5-69`, `PayrollDashboardResponse.java` |

---

## 2. Scope

**In scope**

- Install `recharts` (`^2.15.x`, React 18 compatible, MIT) in `code/frontend/package.json`.
- Add shared semantic dashboard chart colour palette in `src/shared/ui/chartColors.js` so Payroll (`W-121`), HRMS (`W-122`), and Portal (`W-123`) share one colour meaning everywhere: Green (`paid / done / net pay`), Amber (`pending / in progress`), Red (`overdue / skipped`), Blue (`gross / info`).
- Re-structure `/payroll/dashboard` layout: **4 big KPI tiles at top** → **Charts in the middle** → **Tables (`StatutoryTiles`, `YearTable`) at the bottom**.
- Add all **5 requested visualizations**:
  1. **Change-from-last-month arrow** on Current Run / Net Pay KPI tile (e.g., `"↑ 3.3% vs Aug 2026"`).
  2. **Monthly payroll bar chart** (`gross`, `deductions`, `net_pay` per month).
  3. **Net pay trend line** (month-to-month `net_pay` trend).
  4. **Statutory donut** (share of EPF [employee + employer], ESI [employee + employer], Professional Tax, TDS).
  5. **Included vs skipped ring** (`included` vs `skipped`, showing `skipped_by_reason` breakdown in tooltip/legend).
- Make bars/slices clickable to navigate straight to the relevant pay run (`/payroll/runs/${payrun_id}`) or statutory screen.

**Out of scope**

- Any backend change to `GET /v1/payroll/dashboard` (`PayrollDashboardServiceImpl.java`).
- HRMS dashboard charts and new HRMS server data (`W-122`).
- Recharts installation duplicated across packages (installed once in `code/frontend`).

---

## 3. Decisions

| Point | Choice | Why |
|---|---|---|
| Chart library | `recharts` (`^2.15.x`) | Pure React SVG components, works cleanly with React `18.3.1` (`package.json:28`) and Vite 8, light bundle compared to `@ant-design/charts` (G2Plot), easy to unit-test in Vitest/jsdom |
| Shared colour meaning | `CHART_COLORS` constant in `src/shared/ui/chartColors.js`: `positive/paid` `#16a34a` (green), `pending/warning` `#d97706` (amber), `danger/skipped` `#dc2626` (red), `primary/gross` `#2563eb` (blue), `muted` `#64748b` (slate) | Enforces *"One colour meaning everywhere"* across `W-121`, `W-122`, and `W-123` |
| Month-over-month (MoM) calculation | Compare `current_run` (or latest month in `months` sorted ascending by `period`) against the immediately preceding entry in `months` (or `recent_runs`). Show `"Net pay ↑ X.X% from <PrevMonth>"` (or `↓`); hide when `< 2` periods or prior `net_pay <= 0` | Uses existing `months` / `recent_runs` (`dashboardFixture.js:29-62`); never invents fallback figures (`DEBT-028`) |
| Statutory donut math | Sum `epf.employee + epf.employer`, `esi.employee + esi.employer`, `professional_tax.employee`, `tds.employee` (`dashboardFixture.js:64-69`); omit 0-value slices from ring while listing `₹ 0.00` in `StatutoryTiles` below; show empty state if all 4 are 0 | Prevents zero-angle SVG artefacts while preserving `DEBT-028` honest zero display in `StatutoryTiles.jsx:15-18` |
| Click navigation | Bar/point click on `months` → `/payroll/runs/${entry.payrun_id}`; Included/Skipped ring click → `/payroll/runs/${as_at_run.payrun_id}`; Statutory donut slice click → `/payroll/settings/epf`, `/payroll/settings/esi`, `/payroll/settings/professional-tax`, or `/payroll/tax/tds-return` | Every route verified in `code/frontend/src/payroll/index.js:107-190`; turns every chart into a direct shortcut |
| Existing cards & tests | Keep `CurrentRunCard`, `HeadcountCard`, `StatutoryTiles`, and `YearTable` intact below/alongside new chart & KPI row so existing `CurrentRunCard.test.jsx`, `HeadcountCard.test.jsx`, `StatutoryTiles.test.jsx`, `YearTable.test.jsx` remain green | Zero regression on existing Payroll dashboard functionality (`POLL_MS`, `Payment due` alert, `Compute progress`) |

---

## 4. Flow

```
[Payroll Officer opens /payroll/dashboard]
   --> GET /v1/payroll/dashboard?fy={fy} (unchanged)
   --> DashboardPage renders:
         1. SetupCard (unchanged)
         2. Top 4 KPI Tiles:
              [Net Pay + MoM % Arrow] [Gross Pay] [Deductions & Tax] [Paid / Active Employees]
         3. Middle Charts Grid (2x2):
              - Monthly Payroll Bar Chart (Gross / Deductions / Net Pay) --click--> /payroll/runs/:id
              - Net Pay Trend Line (month-to-month)                       --click--> /payroll/runs/:id
              - Statutory Donut (EPF / ESI / PT / TDS)                   --click--> statutory / TDS route
              - Included vs Skipped Ring (with skip reasons breakdown)   --click--> /payroll/runs/:id
         4. Bottom Detail Section (unchanged):
              CurrentRunCard + HeadcountCard + StatutoryTiles + YearTable
```

---

## 5. Backend changes

None. Uses existing `GET /api/v1/payroll/dashboard` (`PayrollDashboardResponse.java`) unchanged.

---

## 6. Frontend changes

Paths are under `code/frontend/`.

| File | Change |
|---|---|
| `package.json` | Add `"recharts": "^2.15.4"` (exact version resolved at install) to `dependencies` |
| `src/shared/ui/chartColors.js` (new) | Export semantic palette (`CHART_COLORS`) and `formatCompactMoney` helper for chart axis ticks |
| `src/payroll/dashboard/PayrollKpiRow.jsx` (new) | 4 KPI tiles at top (`Net Pay` with MoM `%` arrow helper `computeMomChange(currentRun, months)`, `Gross Pay`, `Deductions & Tax`, `Active / Included Employees`) |
| `src/payroll/dashboard/PayrollChartsGrid.jsx` (new) | 2×2 chart cards (`MonthlyPayrollChart`, `NetPayTrendChart`, `StatutoryDonutChart`, `IncludedSkippedRingChart`) using `recharts` + `CHART_COLORS` + `onClick` `useNavigate()` shortcuts |
| `src/payroll/dashboard/CurrentRunCard.jsx` | Optional `momChange` badge prop beside Net Pay (or rendered in `PayrollKpiRow` + `CurrentRunCard`) |
| `src/payroll/dashboard/DashboardPage.jsx` | Render `PayrollKpiRow` → `PayrollChartsGrid` → existing `CurrentRunCard` / `HeadcountCard` / `StatutoryTiles` / `YearTable` when `!noRuns` |

**Routes added**

None.

---

## 7. Database changes

> Flyway only. Never `ddl-auto`. See `CONVENTIONS.md` rule 4.

None. Creates no table, no migration, no backend code (`BigDecimal` formatting uses `@shared/ui/format.js` `formatMoney`).

---

## 8. Tests

| Type | File | Covers |
|---|---|---|
| Unit (FE) | `src/payroll/dashboard/PayrollKpiRow.test.jsx` (new) | Computes `+3.3%` up arrow from Aug (`1105000`) to Sep (`1140952.5`), down arrow when net pay drops, hides arrow with 1 month or 0 prior net pay |
| Unit (FE) | `src/payroll/dashboard/PayrollChartsGrid.test.jsx` (new) | Renders all 4 chart cards from `dashboardFixture()`; handles empty/zero statutory gracefully; clicking month bar/run ring navigates to `/payroll/runs/run-9`; clicking statutory slice navigates to statutory route |
| Unit (FE) | `src/payroll/dashboard/DashboardPage.test.jsx` | Existing tests pass; KPI row and charts render above `YearTable` when runs exist, and stay hidden when `noRuns` is true |

---

## 9. Verification

```bash
cd infinevo-platform/code/frontend
npm install
npx vitest run src/payroll/dashboard
npm run lint
npm run build
git -C ../.. diff --stat -- code/backend
```

Expected: Vitest passes, ESLint (`--max-warnings 0`) passes, Vite build succeeds, and `git diff` under `code/backend` prints nothing.

| Check | Expected | Result |
|---|---|---|
| `/payroll/dashboard` with ≥ 2 months | Top 4 tiles with MoM arrow (`Net pay up X% from ...`), 4 charts in middle, tables at bottom | *(pending)* |
| Click a month bar or Included/Skipped ring | Navigates to `/payroll/runs/:payrunId` | *(pending)* |
| Click a statutory slice | Navigates to corresponding statutory / TDS screen | *(pending)* |
| Tenant with no pay runs | Shows `No pay run yet` empty state without rendering empty broken charts | *(pending)* |

---

## 10. Risks

| Risk | Likelihood | Mitigation |
|---|---|---|
| `recharts` `ResponsiveContainer` renders 0×0 width in Vitest jsdom | High | Provide explicit fallback `minWidth`/`minHeight` or mock `ResponsiveContainer` cleanly in `PayrollChartsGrid.test.jsx` without breaking real browser responsiveness |
| Vite / Rollup bundle chunk warning from `recharts` | Medium | `PayrollDashboard` is already lazy-loaded (`payroll/index.js`), so `recharts` splits into its own async chunk rather than bloating initial bundle |

---

## 11. Rollback

Revert the feature commit(s) (`package.json`, `package-lock.json`, `src/shared/ui/chartColors.js`, `src/payroll/dashboard/*`). Zero backend or database impact.
