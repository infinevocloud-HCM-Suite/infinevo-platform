# Feature: Self-Service Portal "Home" Tab & Phone Section Picker

> Spec for Item #4 (Part 1: Home tab and phone navigation) of the self-service & dashboard enhancement batch.
> Part 2 (graphs inside the Leave, Payslip, Attendance and Tax tabs, PDF download from the payslip list, team calendar) is a later ticket. It has **no number yet**: it is not in `docs/trackers/DEV-TRACKER.md`.
> Follows `docs/target-state/features/TEMPLATE.md`.

| Field | Value |
|---|---|
| **Feature ID** | `W-123` · `SHELL-PORTAL` |
| **Owner** | krushna |
| **Apps touched** | `code/frontend/src/shell/portal` (new `MyHome.jsx`, `PortalLayout.jsx`), one export line in `code/frontend/src/hrms/index.js` |
| **Related gaps** | Manager self-service audit (no "my day at a glance" tab; 10 tabs in one strip on a phone) |
| **Status** | Draft — reviewed against the code and corrected 2026-12-01 (see "Review corrections" below). Not built |
| **Approved by** | *(pending)* |
| **Approved on** | — |

---

## Review corrections (2026-12-01)

| # | Was | Now |
|---|---|---|
| 1 | Home described as where employees land | Most do not land on `/me`: an employee with HRMS lands on `/hrms/dashboard`, a manager on approvals. Home is the landing page only for employees without the HRMS dashboard. Stated in §1. **Founder to confirm Home is still wanted** |
| 2 | Pending regularizations and overtime on Home | Their "mine" endpoints need a date range, have no status filter and no frontend service. Left out (§2) |
| 3 | "Open tax declaration window" to-do | No cheap read exists; the only source needs the tax year worked out in the browser. Left out (§2) |
| 4 | `holidaysService.list()`, called for everyone | It does not exist. The real call is `holidayService.between(...)`, it needs `core.holiday.read`, and it needs dates or December shows no January holidays (§3) |
| 5 | A bare Clock In / Clock Out button | `ClockCard` already does this and holds the stale-session rule. Home mounts `ClockCard` (§3) |
| 6 | A third copy of the "leave remaining" sum | One function, used by My Leave and Home (§3) |
| 7 | A second menu button and drawer on phones | The shell already has a menu drawer below 768 px. The portal gets a section picker (one dropdown) instead (§3) |
| 8 | "6–7 calls" | Up to 10 on load, listed in §4 |
| 9 | Payslip link `:latestId` | The id is `payrun_id`; the route is `/me/payslips/:payrunId` |
| 10 | "Regularize" shown on permission alone | Shown only when the caller's menu holds `/hrms/regularizations` (§3) |
| 11 | Follow-up called `W-124` | That number is not in the tracker; the reference is removed |
| 12 | No AI helper section | Added (§12) |

---

## Size cap

| Axis | This spec | Limit |
|---|---|---|
| Backend module (`core`, `hrms`, `payroll`, `shared`) | none | 1 |
| Flyway migration | none | 1 |
| Externally testable behaviour | `/me` opens on a **Home** tab (greeting, clock card, quick actions, Leave / WFH / Payslip tiles, pending requests, coming up, to do); below 768 px the tab strip becomes one section picker | 1 |
| Frontend area | `shell/portal` | 1 |

---

## 1. Problem

| # | Today | Evidence |
|---|---|---|
| 1 | `/me` opens on the first panel the server returns (My Profile), with no summary of the employee's day. | `code/frontend/src/shell/portal/PortalLayout.jsx:137-139, 166-205` |
| 2 | Balances, the latest net pay and pending requests each sit on a separate tab (`My Leave`, `My WFH`, `My Payslips`, `My Timesheet`, `Holiday Calendar`). | `code/frontend/src/shell/portal/portalService.js:94-148` |
| 3 | All portal tabs sit in one horizontal `<Tabs type="line">` strip. Not measured on a phone; Ant Design folds tabs that do not fit into a "more" dropdown, which hides most of ten tabs behind one small control. | `code/frontend/src/shell/portal/PortalLayout.jsx:223-236` |
| 4 | **Who sees `/me` first.** After sign-in the server sends an employee to `/hrms/dashboard` when that screen is in their menu, and to `/me` only otherwise; managers go to approvals. So Home is the first screen only for employees without the HRMS dashboard (for example a payroll-only customer). Everyone else reaches it from the My Portal menu item. | `code/backend/core/src/main/java/com/infinevo/core/navigation/NavigationService.java:216-258`, `code/frontend/src/shell/AppShell.jsx:61-64` |

---

## 2. Scope

**In scope**

- Add **Home** (`key: 'home'`) as the first tab in `PortalLayout.jsx` whenever `/v1/me/panels` returns at least one panel. `/me` opens on it and `/me/home` is valid.
- New `code/frontend/src/shell/portal/panels/MyHome.jsx`, built only from what the user holds:
  1. **Greeting:** employee name and today's date; the existing `ClockCard` when the HRMS module and `hrms.attendance.mark` are held.
  2. **Quick actions:** `Apply leave` (`/me/leave/apply`), `Apply WFH` (`/me/wfh/apply`), `View payslip` (`/me/payslips/:payrunId` of the latest payslip), `Regularize` (`/hrms/regularizations`), each under the rule in §3.
  3. **Three tiles:** Leave (days available, days pending, `Apply`), WFH (days left, `Apply`), Last payslip (period, net pay, `View`).
  4. **My pending requests:** `PENDING` leave and `PENDING` WFH requests in one list, oldest start date first, each opening its own request.
  5. **Coming up:** the next three holidays, and the employee's approved leave that has not ended.
  6. **To do:** this week's timesheet not submitted (timesheet panel held); onboarding tasks waiting (onboarding panel present).
- **Phone navigation:** below 768 px the tab strip is replaced by one full-width dropdown listing every tab the user holds.

**Out of scope**

- Pending regularizations and overtime on Home. `GET` "mine" for both needs `from` and `to`, has no status filter, and uses other actions (`core.attendance.read_own`, `hrms.overtime.request`); the frontend has no service for either (`RegularizationController.java:49-53`, `OvertimeRequestController.java:51-55`). They need a small backend read first; its own ticket.
- A tax declaration reminder. The only employee read is `GET /v1/me/tax-declaration/{fy}` (`MyTaxDeclarationController.java:46-47`), which needs the tax year worked out in the browser.
- Graphs inside the other tabs, PDF download from the payslip list, team calendar, and "who is approving" (the later, not yet numbered ticket).
- Any change to `PortalPanelService.java`. `home` is mounted in the frontend, like the holiday tab (`PortalLayout.jsx:193-204`).
- Changing where users land after sign-in.

---

## 3. Decisions

| Point | Choice | Why |
|---|---|---|
| Frontend-only `home` tab | Mounted in `PortalLayout.jsx` when `panels.length > 0`. `activeKey` (`:137-139`) falls back to `'home'` instead of `panels[0].code`, and the guard (`:141-147`) lets `'home'` through beside `holidays`, `tax`, `form-16`. A server panel whose code is `home` is ignored | `PortalPanelService.java` is untouched, so `PortalPanelDiscoveryIT` and `PortalPanelOrderTest` stay green. Server panel codes today are `profile`, `leave`, `wfh`, `documents`, `payslips`, `timesheet`, `fbp`, `onboarding`, `taxDeclaration`, `claims`; none is `home` |
| What gates each block | The panel code from `/v1/me/panels`, by the exact names above: leave blocks need `leave`, WFH blocks `wfh`, payslip blocks `payslips`, the timesheet to-do `timesheet`, the onboarding to-do `onboarding`. Nothing is fetched for a panel the user does not hold | The server already applied its three checks (module, permission, data) to build that list (`PortalPanelService.java:19-25`). A payroll-only customer fires no HRMS call |
| Clock | Mount the existing `ClockCard` (`hrms/attendance/ClockCard.jsx`), exported from `hrms/index.js`, when `useHasModule('HRMS') && useCan('hrms.attendance.mark')` | It already handles today, clock in, clock out and the rule for a session left open over 24 hours (`ClockCard.jsx:25, 41-71`). The portal reaches `hrms` only through `hrms/index.js` (`PortalLayout.jsx:22-23`) |
| "Regularize" button | Shown only when the navigation feed holds the path `/hrms/regularizations` (`useNavigation()`) | The shell mounts that route only for users whose menu has it (`hrms/index.js:82`, `shell/routes.js:28-44, 61-77`); a permission check alone could show a button that opens Not Found |
| Leave tile figure | Move the "remaining, not expired" sum out of `MyLeave.jsx` (`:280-293`) into `shell/portal/leaveTotals.js`; My Leave and Home both call it | One rule for the figure (`D-141`, `D-158`). `LeaveBalanceDetail.jsx:83-91` holds another copy; left alone in this ticket |
| Pending requests | Leave: `portalService.getLeaveRequests({ status: 'PENDING' })`. WFH: `portalService.getWfhRequests()` takes no filter and returns the caller's whole list (`MyWfhController.java:53-59`), so `PENDING` is picked in the browser. At most 10 rows shown, with "See all" to the tab | Uses what the endpoints offer (`portalService.js:94-109`) |
| Coming up | Holidays: `holidayService.between({ from: today, to: today + 90 days, … })` (`core/holiday/holidayService.js:3-11`), called only when `useCan('core.holiday.read')`, with the work location the Holiday Calendar screen passes; first three. Approved leave: `getLeaveRequests({ status: 'APPROVED' })`, keeping rows whose `toDate` is today or later, in the browser | With no dates the endpoint answers the current calendar year only (`HolidayCalendarController.java:80-92`). A role changed by the customer may lack `core.holiday.read` |
| To do | Timesheet: `portalService.getTimesheet()`; `data: null` means no sheet started this week, shown as "Start this week's timesheet"; a sheet not yet submitted as "Submit this week's timesheet". Onboarding: the `onboarding` panel is returned only when the employee has tasks, so its presence is the reminder; no extra call | `MyTimesheetController.java:44-58`; the onboarding provider's data check |
| Loading | `Promise.allSettled`; each block has its own loading, empty and error state | One failed call hides one block, not the page |
| Phone navigation | Below 768 px, read from the same width check the shell uses (`AppShell.jsx:119-120`), the tab strip is replaced by one full-width `Select` (`id="portal-section-picker"`) listing every tab; choosing one navigates as a tab click does. No drawer, no second menu button | The shell already puts its side menu in a drawer behind a header menu button on a phone (`AppShell.jsx:213-224`, `Header.jsx:197`); a second drawer would give two menus on one screen, and `phone.css:12-16` would open it full width |

---

## 4. Flow

```
[Employee opens /me]
   --> PortalLayout: GET /api/v1/me/panels
         --> panels.length > 0: Home tab first, activeKey = 'home'
         --> MyHome mounts; calls only what the held panels allow (Promise.allSettled):
               1. portalService.getProfile()                              always
               2. [HRMS + mark]  ClockCard's own "today" call
               3. [leave]        portalService.getLeaveBalances()
               4. [leave]        portalService.getLeaveRequests({status:'PENDING'})
               5. [leave]        portalService.getLeaveRequests({status:'APPROVED'})
               6. [wfh]          portalService.getWfhBalance()
               7. [wfh]          portalService.getWfhRequests()
               8. [payslips]     portalService.getPayslips(0, 1)
               9. [timesheet]    portalService.getTimesheet()
              10. [core.holiday.read] holidayService.between({from, to, ...})
   --> Renders greeting + ClockCard, quick actions, 3 tiles,
       pending requests, coming up, to do

[Below 768 px] tab strip --> one Select listing the same tabs
```

Up to 10 reads for an employee with every panel; 2 for one with only a profile.

---

## 5. Backend changes

None. Every call exists today: `GET /api/v1/me/employee`, `/v1/me/leave-balances`, `/v1/me/leave-requests`, `/v1/me/wfh-balance`, `/v1/me/wfh-requests`, `/v1/me/payslips`, `/v1/me/timesheet`, `/v1/hrms/attendance/today`, `/v1/holidays`. The payslip list holds PAID payslips only, newest first, with `net_pay` and `payrun_id` (`PayslipSummaryResponse.java`, `EmployeePayRunRepository.java:32-34`).

---

## 6. Frontend changes

Paths are under `code/frontend/src/`.

| File | Change |
|---|---|
| `shell/portal/panels/MyHome.jsx` (new) | The Home panel of §2, gated as in §3 |
| `shell/portal/leaveTotals.js` (new) | `leaveTotals(balances)` → `{ totalAllocation, totalRemainingActive, pendingDays }`, moved from `MyLeave.jsx` |
| `shell/portal/panels/MyLeave.jsx` | Uses `leaveTotals`; no visible change |
| `shell/portal/PortalLayout.jsx` | `home` tab (`HomeOutlined`, `MyHome`) first when `panels.length > 0`; `activeKey` default and guard as in §3; below 768 px the `Select` in place of the tab strip |
| `hrms/index.js` | Export `ClockCard` |

**Routes added**

None. `/me` and `/me/:panelId` (`shell/routes.js:18-19`) already serve `/me/home`.

---

## 7. Database changes

> Flyway only. Never `ddl-auto`. See `CONVENTIONS.md` rule 4.

None. Creates no table, no migration, no backend code.

---

## 8. Tests

| Type | File | Covers |
|---|---|---|
| Unit (FE) | `shell/portal/panels/MyHome.test.jsx` (new) | Greeting with the employee's name; each block absent, and its call not made, without its panel; no holiday call without `core.holiday.read`; pending leave and WFH in one list by start date; "Regularize" only when the feed holds its path; a `null` timesheet reads "Start this week's timesheet"; one rejected call leaves the other blocks standing; quick actions go to `/me/leave/apply`, `/me/wfh/apply`, `/me/payslips/:payrunId` |
| Unit (FE) | `shell/portal/leaveTotals.test.js` (new) | Expired balances are left out of the remaining total; `availableDays` wins over remaining minus pending |
| Unit (FE) | `shell/portal/PortalLayout.test.jsx` | Home is the default tab on `/me`; `/me/home` renders `MyHome`; `/me/profile` still works; `/me/unknown` still renders `Panel Not Available`; with `window.innerWidth` below 768 (the pattern in `AppShell.test.jsx:438-439`; `test/setup.js` answers `matchMedia` from it) the picker replaces the tab strip |
| e2e | `code/frontend/e2e/employee.spec.js` | Clicks every portal tab at 1440 px, so it will now also click Home and take a `me-home` screenshot; no assertion depends on the default tab. Runs in CI |

---

## 9. Verification

```bash
# run from the repository root
cd code/frontend
npx vitest run src/shell/portal
npm run lint
npm run build
git -C ../.. diff --stat -- code/backend   # expect no output
```

| Check | Expected | Result |
|---|---|---|
| Open `/me` | Home tab: greeting, clock card, quick actions, tiles, pending requests, coming up, to do | *(pending)* |
| Payroll-only employee opens `/me` | Profile and payslip blocks only; no HRMS call in the network tab | *(pending)* |
| Leave tile against My Leave | The same "remaining" figure on both | *(pending)* |
| December, holidays | January holidays appear under Coming up | *(pending)* |
| Viewport 375 px | One section picker in place of the tab strip; the shell's menu button is the only menu button | *(pending)* |

---

## 10. Risks

| Risk | Likelihood | Mitigation |
|---|---|---|
| Up to 10 reads when `/me` opens | Medium | Only held panels are fetched; `Promise.allSettled`; blocks fill in one by one. A single "my home" endpoint is the fix if it proves slow; not built here |
| `PortalLayout.test.jsx` expects My Profile first on `/me` | High | Those assertions are updated; the `/me/profile` test is kept |
| An employee with many WFH requests | Low | The whole list is fetched to pick the pending ones; a status filter on the endpoint is the fix if lists grow |
| A future server panel is given the code `home` | Low | The frontend ignores it (§3); note for whoever adds a panel provider |
| Few users land on `/me` (§1 row 4) | — | Founder's call whether Home is still wanted, or whether the tiles belong on the HRMS dashboard (`W-122`) instead |

---

## 11. Rollback

Revert the feature commit(s) (`MyHome.jsx`, `leaveTotals.js`, `MyLeave.jsx`, `PortalLayout.jsx`, the `ClockCard` export, tests). No backend or database impact.

---

## 12. AI helper

| Brings | What |
|---|---|
| Help article | One new article for the My Portal menu screen (`core.me` in `help/screens.json`) in `code/backend/core/src/main/resources/help/articles/`: what Home shows and where each tile leads. `HelpArticlesMatchTheMenuTest` checks it names only real screens |
| Read tool | None. `core.my_open_requests` (`W-114.17`) already answers the caller's open leave and WFH requests |
| Action behind Confirm | None. Home adds no step; apply leave and apply WFH from chat already exist (`W-114.8`, `W-114.17`) |
