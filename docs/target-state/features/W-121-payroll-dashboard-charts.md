# Feature: Payroll Dashboard Charts & Layout

> Spec for Item #3 (Part 1: Payroll) of the self-service & dashboard enhancement batch.
> Split from #3 (`W-121` Payroll vs `W-122` HRMS) per `.claude/skills/plan-feature/SKILL.md` size cap (1 backend module / 1 frontend area per ticket).
> Follows `docs/target-state/features/TEMPLATE.md`.

| Field | Value |
|---|---|
| **Feature ID** | `W-121` · `FE-PAYROLL` |
| **Owner** | krushna |
| **Apps touched** | `code/backend/payroll` (`dashboard`, one added field), `code/frontend` (`package.json`, `src/shared/ui`, `src/payroll/dashboard`) |
| **Related gaps** | Manager dashboard audit (plain cards/tables, no chart library installed) |
| **Status** | Draft — reviewed against the code and corrected 2026-12-01 (see "Review corrections" below). Not built |
| **Approved by** | *(pending)* |
| **Approved on** | — |

---

## Review corrections (2026-12-01)

| # | Was | Now |
|---|---|---|
| 1 | Charts assumed one row per month | `months[]` is one row per **pay run**, off-cycle runs included. The charts use regular runs only; the API gains `run_type` so the screen can tell (§3, §5) |
| 2 | Month-on-month arrow compared `current_run` with `months` | Those are two different sets (any status and year vs the selected year). The arrow now compares the last two regular runs of the charted series (§3) |
| 3 | Statutory slices opened settings and TDS screens | A dashboard viewer may not hold those screens and would land on Not Found. The donut is not clickable (§3) |
| 4 | New hex colours in `chartColors.js` | A second green and red, and it passed lint only because the hex rule covers `.jsx`. Colours now come from the theme tokens (§3) |
| 5 | Donut had no period label | It covers PAID runs of the whole year, unlike the bars; it says so (§3) |
| 6 | Four tiles on top of every old card | `HeadcountCard` is removed, its figures move to the fourth tile and the ring. **Proposed; founder to confirm** (§3) |
| 7 | Tile "Deductions & Tax" | Shows `deductions` with tax as a sub-line; the two are never added (§3) |
| 8 | `formatCompactMoney` in the colour file | Lives in `format.js` beside `formatMoney` (§6) |
| 9 | No AI helper section | Added (§12) |

---

## Size cap

| Axis | This spec | Limit |
|---|---|---|
| Backend module (`core`, `hrms`, `payroll`, `shared`) | `payroll` (one added field, `run_type`, on the dashboard's month rows) | 1 |
| Flyway migration | none | 1 |
| Externally testable behaviour | `/payroll/dashboard` renders 4 KPI tiles (with a change-from-last-month arrow), 4 charts, and the existing run card and tables below | 1 |
| Frontend area | `payroll/dashboard` (+ `recharts` dependency and a shared chart colour helper) | 1 |

---

## 1. Problem

| # | Today | Evidence |
|---|---|---|
| 1 | `/payroll/dashboard` renders only text/number cards (`CurrentRunCard`, `HeadcountCard`, `StatutoryTiles`) and two tables (`YearTable`) with no visual charts. | `code/frontend/src/payroll/dashboard/DashboardPage.jsx:85-109`, `CurrentRunCard.jsx:41-52`, `HeadcountCard.jsx:15-35` |
| 2 | No chart library is installed in `code/frontend/package.json`. | `code/frontend/package.json:20-34` |
| 3 | The API already returns, per pay run of the year, `gross`, `deductions`, `tax`, `net_pay`; the year's `statutory` breakdown (`epf`, `esi`, `professional_tax`, `tds`); and `employees.as_at_run` (`included`, `skipped`, `skipped_by_reason`). | `code/frontend/src/payroll/dashboard/dashboardFixture.js:5-69`, `PayrollDashboardResponse.java:36-91` |
| 4 | A month row does not say whether its run is regular or off-cycle, so the screen cannot draw one bar per month. | `PayrollDashboardResponse.java:61-68`, `PayRun.java:59-60` |

---

## 2. Scope

**In scope**

- Install `recharts` (`^2.15.x`, React 18 compatible, MIT) in `code/frontend/package.json`.
- Add `run_type` to each row of `months[]` in `GET /api/v1/payroll/dashboard`. Nothing else in the response changes.
- Add `src/shared/ui/chartColors.js`: one function that maps meanings to the theme's own tokens, used by Payroll (`W-121`), HRMS (`W-122`) and the portal (`W-123`).
- Re-structure `/payroll/dashboard`: **4 KPI tiles at top** → **charts in the middle** → **`CurrentRunCard`, `StatutoryTiles`, `YearTable` at the bottom**.
- The 5 requested visuals:
  1. **Change-from-last-month arrow** on the Net pay tile (e.g. `"↑ 3.3% vs Aug 2026"`).
  2. **Monthly payroll bar chart** (`gross`, `deductions`, `net_pay` per regular run).
  3. **Net pay trend line** (`net_pay` per regular run).
  4. **Statutory donut** (EPF, ESI, Professional Tax, TDS for the year's PAID runs).
  5. **Included vs skipped ring** (`included` vs `skipped`, with `skipped_by_reason` in the legend).
- A click on a bar, a trend point or the ring opens that pay run (`/payroll/runs/${payrun_id}`).

**Out of scope**

- Any other change to `GET /v1/payroll/dashboard`.
- A click-through from the statutory donut (see §3).
- HRMS dashboard charts and new HRMS server data (`W-122`).

---

## 3. Decisions

| Point | Choice | Why |
|---|---|---|
| Chart library | `recharts` (`^2.15.x`) | Pure React SVG components, works with React `18.3.1` (`package.json:28`), lighter than `@ant-design/charts`. No bundle-size check exists in `vite.config.js` or CI; the dashboard is lazy-loaded (`payroll/index.js:91-93`), so the library lands in its own chunk |
| Chart colours | `chartColors(token)` in `src/shared/ui/chartColors.js` returns `{ positive: token.colorSuccess, warning: token.colorWarning, danger: token.colorError, primary: token.colorPrimary, muted: token.colorTextSecondary }`. Each chart component calls `theme.useToken()` and passes the token in. **No hex value anywhere** | The theme already defines these colours (`shared/theme.js:10-15, 24`) and `StatusDot` / `STATUS_TAGS` already give them their meaning (`StatusDot.jsx:14-20`, `format.js:117-166`). The hex lint rule covers `.jsx` only (`.eslintrc.cjs:56-66, 146-152`); a `.js` file of hex values would pass lint while breaking the rule it exists for |
| Colour meaning | Green: paid, done, net pay. Amber: pending, in progress. Red: overdue, skipped. Blue: gross, information. Slate: neutral | "One colour meaning everywhere", shared with `W-122` and `W-123` |
| Which runs the charts show | `months[]` holds every COMPUTED, APPROVED or PAID run of the selected year, regular and off-cycle (`PayrollDashboardServiceImpl.java:99, 154-167`). The bar chart, the trend line and the tiles use the **regular** rows only (`run_type = REGULAR`), one per period, oldest first; if a period has two, the later row wins. A helper `regularSeries(months)` builds this once. Off-cycle runs stay in `YearTable`. Each chart card carries the note "Regular runs" | Two runs in one month would give two bars with the same label and a trend line that doubles back |
| Month-on-month arrow | Compare the **last two entries of `regularSeries(months)`**. Show `"↑ X.X% vs <period>"` or `↓`; hide the arrow when the series has fewer than 2 entries or the earlier net pay is `<= 0`. `current_run` and `recent_runs` are not used | `current_run` is the newest run of any status and any year, and may be a computing or off-cycle run with no comparable figure (`PayrollDashboardServiceImpl.java:87-88, 109-110`). In April the arrow hides (one month in the year); that is honest, not a defect |
| KPI tiles | All four describe the **last entry of `regularSeries(months)`** and name its period and status in the tile's caption: (1) Net pay, with the arrow; (2) Gross; (3) Deductions, with a sub-line "of which tax ₹…" from `tax`; (4) Employees: `included` paid, `skipped` skipped from `employees.as_at_run` (captioned with its own period), sub-line "`active_today` active today" | A tile without a period is a number nobody can check |
| Deductions and tax | Show `deductions` as the API gives it. `tax` is shown beside it, **never added to it** | In the fixture `gross − deductions = net_pay` with tax listed separately, so tax is already inside deductions (`dashboardFixture.js:25-27, 61`) |
| Old cards | **Proposed; founder to confirm.** `HeadcountCard` is removed: tile 4 and the ring show every figure it had. `CurrentRunCard` stays (status, compute progress, payment due). `StatutoryTiles` and `YearTable` stay | Otherwise the same numbers appear two or three times on one screen (`CurrentRunCard.jsx:41-52`, `HeadcountCard.jsx:15-35`) |
| Statutory donut | Sum `epf.employee + epf.employer`, `esi.employee + esi.employer`, `professional_tax.employee`, `tds.employee`; leave out zero slices; show the empty state if all four are 0. Card title: "Statutory, PAID runs, FY …", the same words as `StatutoryTiles.jsx:35`. **Not clickable** | `statutory` covers PAID runs of the whole year (`PayrollDashboardServiceImpl.java:102`), unlike the bars. The settings screens need `payroll.settings.manage` and the TDS return needs `payroll.tax.view`, while the dashboard needs only `payroll.run.read` (`PayrollNavigation.java:17-32, 90-109`); the shell does not mount routes outside the caller's menu (`shell/routes.js:63-76`), so a click would land on Not Found |
| Click navigation | Bar or trend point → `/payroll/runs/${row.payrun_id}`; ring → `/payroll/runs/${as_at_run.payrun_id}` | The pay run screen needs `payroll.run.read`, the same action as the dashboard |
| Arithmetic in the browser | The percentage and the donut shares are for display only, one decimal place. No amount shown as money is worked out in the browser; every rupee figure is the API's own, through `formatMoney` / `MoneyText` | `MoneyText.jsx:5-8` |

---

## 4. Flow

```
[Payroll Officer opens /payroll/dashboard]
   --> GET /v1/payroll/dashboard?fy={fy}   (months[] now carries run_type)
   --> DashboardPage renders:
         1. SetupCard (unchanged)
         2. 4 KPI tiles, all for the latest regular run of the year, period named:
              [Net pay + arrow] [Gross] [Deductions, of which tax] [Employees paid / skipped]
         3. Charts grid (2x2), "Regular runs":
              - Monthly payroll bars (Gross / Deductions / Net pay)    --click--> /payroll/runs/:id
              - Net pay trend line                                     --click--> /payroll/runs/:id
              - Statutory donut (EPF / ESI / PT / TDS, PAID runs, FY)  (no click)
              - Included vs skipped ring (skip reasons in the legend)  --click--> /payroll/runs/:id
         4. Bottom: CurrentRunCard + StatutoryTiles + YearTable (unchanged)
```

---

## 5. Backend changes

Paths are under `code/backend/payroll/src/main/java/com/infinevo/payroll/dashboard/`.

| Layer | File | Change |
|---|---|---|
| DTO | `PayrollDashboardResponse.java` | Add `@JsonProperty("run_type") PayRunType runType` to `MonthRow` (`:61-68`) |
| ServiceImpl | `PayrollDashboardServiceImpl.java` | Fill it from the run when the month rows are built (`:154-167`). No new query |

**API contract**

| Method | Path | Request | Response | Auth |
|---|---|---|---|---|
| `GET` | `/api/v1/payroll/dashboard` | `fy` | `200`: as today, plus `months[].run_type` (`REGULAR` or `OFF_CYCLE`) | `payroll.run.read`, unchanged |

---

## 6. Frontend changes

Paths are under `code/frontend/`.

| File | Change |
|---|---|
| `package.json` | Add `"recharts": "^2.15.4"` (exact version resolved at install) to `dependencies` |
| `src/shared/ui/chartColors.js` (new) | `chartColors(token)` as in §3. No hex values |
| `src/shared/ui/format.js` | Add `formatCompactMoney(value)` for axis ticks (`₹ 11.4 L`, `₹ 1.2 Cr`), beside `formatMoney` and built on the same `en-IN` formatter (`:14-17, 69-79`) |
| `src/payroll/dashboard/regularSeries.js` (new) | `regularSeries(months)` and `momChange(series)` as in §3; pure functions |
| `src/payroll/dashboard/PayrollKpiRow.jsx` (new) | The 4 tiles of §3 |
| `src/payroll/dashboard/PayrollChartsGrid.jsx` (new) | 2×2 chart cards (`MonthlyPayrollChart`, `NetPayTrendChart`, `StatutoryDonutChart`, `IncludedSkippedRingChart`) using `recharts`, `chartColors(token)` and `useNavigate()` for the three clickable charts |
| `src/payroll/dashboard/HeadcountCard.jsx`, `HeadcountCard.test.jsx` | Removed (§3, founder to confirm) |
| `src/payroll/dashboard/DashboardPage.jsx` | When `!noRuns`: `PayrollKpiRow` → `PayrollChartsGrid` → `CurrentRunCard` → `StatutoryTiles` → `YearTable`. When `noRuns`: the existing "No pay run yet" empty state and no tiles or charts |
| `src/payroll/dashboard/dashboardFixture.js` | Add `run_type` to each month row, and one off-cycle row so the tests cover it |

**Routes added**

None.

---

## 7. Database changes

> Flyway only. Never `ddl-auto`. See `CONVENTIONS.md` rule 4.

None. Creates no table and no migration. `run_type` already exists on `payroll.pay_run`.

---

## 8. Tests

| Type | File | Covers |
|---|---|---|
| Unit (BE) | The existing dashboard service test in `code/backend/payroll/src/test/java/com/infinevo/payroll/dashboard/` | A regular and an off-cycle run of one period come back as two rows with the right `run_type` |
| Unit (FE) | `src/payroll/dashboard/regularSeries.test.js` (new) | Off-cycle rows are left out; two regular rows of one period keep the later one; `+3.3%` from Aug (`1105000`) to Sep (`1140952.5`); a drop gives a down arrow; no arrow with one entry or an earlier net pay of 0 |
| Unit (FE) | `src/payroll/dashboard/PayrollKpiRow.test.jsx` (new) | Each tile names its period; tax is shown beside deductions and not added |
| Unit (FE) | `src/payroll/dashboard/PayrollChartsGrid.test.jsx` (new) | Renders the 4 chart cards from `dashboardFixture()`; all-zero statutory shows the empty state; clicking a month bar or the ring navigates to `/payroll/runs/run-9`; the donut has no click handler |
| Unit (FE) | `src/payroll/dashboard/DashboardPage.test.jsx` | Existing tests pass; tiles and charts render above `YearTable` when runs exist and are absent when `noRuns` |
| Lint | `npm run lint` | No hex colour in any new file, `.js` included (checked by eye in review, since the rule covers `.jsx` only) |

---

## 9. Verification

```bash
# run from the repository root
mvn -f code/backend/pom.xml -pl payroll test -Dtest='PayrollDashboard*Test'

cd code/frontend
npm install
npx vitest run src/payroll/dashboard src/shared/ui
npm run lint
npm run build
grep -rnE "#[0-9a-fA-F]{3,8}\b" src/shared/ui/chartColors.js src/payroll/dashboard/*.js*   # expect no output
```

| Check | Expected | Result |
|---|---|---|
| `/payroll/dashboard` with ≥ 2 regular runs in the year | 4 tiles naming the period, arrow on Net pay, 4 charts, run card and tables below | *(pending)* |
| A month with a regular and an off-cycle run | One bar for the month; the off-cycle run appears only in the table | *(pending)* |
| Click a month bar or the ring | Opens `/payroll/runs/:payrunId` | *(pending)* |
| Click a statutory slice | Nothing happens | *(pending)* |
| Tenant with no pay runs | `No pay run yet`, no tiles, no empty charts | *(pending)* |

---

## 10. Risks

| Risk | Likelihood | Mitigation |
|---|---|---|
| `recharts` `ResponsiveContainer` renders 0×0 in Vitest jsdom | High | Mock `ResponsiveContainer` in the chart tests, or give the charts a fixed `minHeight` |
| The founder keeps `HeadcountCard` | Medium | Then tile 4 is dropped instead and the row has three tiles; no other part of this spec depends on the choice |
| `deductions` turns out not to include tax in the compute | Low | The tile shows both figures as given and adds nothing, so it is right either way |

---

## 11. Rollback

Revert the feature commit(s) (`package.json`, `package-lock.json`, `src/shared/ui/chartColors.js`, `src/shared/ui/format.js`, `src/payroll/dashboard/*`, the `run_type` field). The added JSON field is harmless to older screens. No database impact.

---

## 12. AI helper

| Brings | What |
|---|---|
| Help article | `payroll-dashboard.md` in `code/backend/core/src/main/resources/help/articles/` is updated: what each tile and chart shows, that the charts cover regular runs only, and that the statutory donut covers PAID runs of the year |
| Read tool | None. `payroll.payrun_summary` (`W-114.21`) already answers the month's figures and the change from last month |
| Action behind Confirm | None. The helper takes no pay run step |
