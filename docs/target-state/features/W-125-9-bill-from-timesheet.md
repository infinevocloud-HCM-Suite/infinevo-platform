# Feature: Bill a consultant from approved timesheet hours

| Field | Value |
|---|---|
| **Feature ID** | W-125.9 |
| **Owner** | |
| **Apps touched** | payroll backend, frontend (the bills screen of W-125.7) |
| **Status** | Ready |
| **Approved by** | Founder, in chat 2026-12-05 |
| **Depends on** | W-125.7 (bills and their TDS), W-125.8 (approved hours port); W-125.6 (payee rate and employee link) through .7 |
| **Build order** | Not in `docs/target-state/09-build-order.md`; W-125 is new (founder, 2026-12-05) |
| **Size** | M |

## Founder decisions (2026-12-05)

| Question | Decision |
|---|---|
| Where a bill's amount comes from | A fixed fee, **or approved timesheet hours × the payee's hourly or daily rate** |
| Consultant | Keeps a person record, login and timesheets; is kept out of the salary pay run |
| TDS | On the bill amount excluding GST; GST shown separately. Rate and thresholds as W-125.7 works them out |

## 1. Problem

W-125.7 makes a bill from a fixed fee. A consultant paid by the hour or day already records hours in timesheets that a manager approves, but HR would have to add them up by hand. This part fills a bill from the approved hours.

## 2. Scope

**In scope**

| # | What |
|---|---|
| 1 | On the bills screen of W-125.7, **New bill → From timesheet**: pick the payee, the period (from, to; default last calendar month), see the hours, then create the bill |
| 2 | Only a payee **linked to an employee record** (W-125.6) with an **hourly or daily rate** can be billed this way. Otherwise a named error: "This payee has no linked person" / "Set an hourly or daily rate on the payee first" |
| 3 | Preview: approved hours, days worked, hours by project, hours still waiting for approval (warning), hours of this period already on a bill, rate, **amount** |
| 4 | Amount: hourly → approved hours × rate; daily → days worked × rate (a day counts when it has any approved hours). `Money`, rounded half-up to the paisa once, on the total |
| 5 | Creating the bill goes through W-125.7's create-bill service. That service does the TDS, the GST line, approval and payment exactly as for a fixed-fee bill. This part adds no TDS logic |
| 6 | The bill records its source (timesheet), period, quantity (hours or days), unit and rate, and one line per project (description = project name). The rate is copied from the payee when the bill is made; a later rate change does not move it |
| 7 | **No double billing.** A period that partly overlaps another non-cancelled timesheet bill of the same payee is refused. The same exact period may be billed again only for hours approved since: the new bill takes approved hours now − hours already billed for that period; zero refuses with "Nothing new to bill" |
| 8 | Hours and days are not editable on the bill (they come from approved timesheets). To change them, the timesheet is rejected and resubmitted, then a new bill is made |
| 9 | With no HRMS in the build (no `ApprovedTimesheetHours` bean) the button is hidden and the endpoints answer 409 "Timesheets are not available" |

**Out of scope**: billing by task; overtime multipliers; billing projects to clients; approving timesheets here; a payee rate history (W-125.6 owns the rate).

## 3. Flow

```
Bills → New bill → From timesheet → payee → period → preview (hours, days, pending, already billed, amount)
      → Create → W-125.7 draft bill (TDS, GST computed there) → approve → pay (W-125.7)
```

## 4. Backend changes

| Module | File | Change |
|---|---|---|
| payroll | `payee/bill/TimesheetBillService.java` (+Impl) — package as W-125.7 names it | Preview and create. Reads the payee (W-125.6) for its linked employee and rate; reads hours through `com.infinevo.core.timesheet.ApprovedTimesheetHours` (W-125.8), injected as optional by setter, as `SettlementServiceImpl.java:164-173` does for `ExitFacts`; calls W-125.7's create-bill service |
| payroll | `payee/bill/TimesheetBillController.java` | `GET /api/v1/payroll/payees/{payeeId}/timesheet-hours?from=&to=` (preview) and `POST /api/v1/payroll/payee-bills/from-timesheet` `{payeeId, from, to}`. Same permissions as W-125.7's bill read and create |
| payroll | W-125.7's overlap query | Find non-cancelled timesheet bills of the payee whose period overlaps `[from, to]` |

Concurrency: creating the bill locks the payee row (`PESSIMISTIC_WRITE`) before the overlap check, so two clicks cannot make two bills for one period (the same idea as `TdsChallanRepository.lockQuarter`, `code/backend/payroll/src/main/java/com/infinevo/payroll/challan/TdsChallanRepository.java:49-53`).

**What this part assumes from W-125.7.** The bill row carries `source` (`FIXED_FEE`, `TIMESHEET` or `OPENING`), `period_from`, `period_to`, `quantity`, `unit` (`HOUR`, `DAY`, `MONTH`, `LUMP_SUM`), `rate`, and bill lines with a description. If W-125.7 as built lacks any of them, they are added **to V307 before W-125.7 is built**, not in a new migration here.

## 5. Frontend changes

| Area | Change |
|---|---|
| Payroll → Bills (W-125.7's screen) | "From timesheet" in the New bill menu; drawer with payee picker (only linked payees with a rate), period, preview table (project, hours), warnings (pending hours, already billed), amount, Create. The created bill opens in W-125.7's bill view |

## 6. Database changes

None. The bill columns above belong to W-125.7's V307.

| Standing rule | Impact |
|---|---|
| `tenant_id` + RLS on new tables | Creates no table; every query filters `tenant_id` |
| Flyway, schema-qualified | No migration |
| Money / `BigDecimal` | Hours `BigDecimal` scale 2; rate and amount `Money` / `numeric(19,4)` as W-125.7 stores them; one rounding on the total |
| Index on `tenant_id` + lookup | Overlap query uses W-125.7's index on `(tenant_id, payee_id, period_from)`; if missing, it goes into V307 |
| Expand / contract | Additive |
| Module boundaries | Payroll reads hours only through the core port. No reference to `hrms` |

No overlapping `legacy/docs/GAP_INVENTORY.md` ids.

## 7. AI helper

| Step | What the helper brings |
|---|---|
| Bill from timesheet | **Read tool** `payee_timesheet_hours`: for a payee named by the user and a month, the approved hours, days, pending hours and what a bill would come to. Payee resolved by name; no id to the model; project names are other people's text, wrapped |
| Bill from timesheet | **Action behind a Confirm card** (W-114.8 pattern, caller's own bill-create permission): propose a timesheet bill for a payee and period; the card shows hours, rate, amount, TDS and GST as the preview computes them; Confirm creates a **draft** bill. Approving and paying stay on the screen |
| Help | Add a "Bill from timesheet hours" section to W-125.7's bills help article in `core/src/main/resources/help/` (`HelpArticlesMatchTheMenuTest` already covers the screen) |

## 8. Tests

| Type | Name | Covers |
|---|---|---|
| Unit | `TimesheetBillAmountTest` | Hourly and daily amounts; one rounding; daily counts days with hours |
| Unit | `TimesheetBillServiceImplTest` | No linked person; no rate; no port bean → 409; overlap refused; same-period top-up bills only new hours; zero new hours refused |
| IT | `TimesheetBillIT` | Approved hours in hrms → preview → create → W-125.7 bill with source `TIMESHEET`, period, quantity, rate, per-project lines and TDS computed by W-125.7; second click concurrent creates one bill; tenant isolation |
| Frontend | `TimesheetBillDrawer.test.jsx` | Payee list filtered; pending-hours warning; amount shown; Create calls the endpoint |
| AI | `PayeeBillAiToolProviderTest` | Read tool by name; propose card values; Confirm creates a draft only |

## 9. Verification

```
cd code/backend && ./mvnw -pl payroll -am verify -Dtest='TimesheetBill*Test,PayeeBillAiToolProviderTest' -Dit.test=TimesheetBillIT -Dsurefire.failIfNoSpecifiedTests=false
cd code/frontend && npx vitest run src/payroll/bills && npm run lint && npm run build
```

Expected: every listed test passes, `BUILD SUCCESS`, vitest all green, lint 0 errors. (Use the frontend folder W-125.7 creates if it is not `src/payroll/bills`.)

By hand: a consultant logs 3 days × 8 hours on two projects; the manager approves two days; the preview shows 16 approved, 8 pending; a bill at ₹2,000/hour comes to ₹32,000 with TDS from W-125.7.

## 10. Risks

| Risk | Mitigation |
|---|---|
| W-125.7 lands without the timesheet columns | §4 states them; the builder of .7 adds them to V307 |
| Hours approved after the bill | Same-period top-up bill for the difference (§2 row 7) |
| Rate changed between preview and create | Create re-reads the rate and the hours; the drawer shows the created bill's figures |

## 11. Rollback

Revert the code. Bills already made stay as ordinary W-125.7 bills.

## 12. Open questions

| Question | Blocks |
|---|---|
| Should a day with only a few hours count as half a day for a daily rate? Built: any approved hours = one day | Nothing; a rule can be added later |
