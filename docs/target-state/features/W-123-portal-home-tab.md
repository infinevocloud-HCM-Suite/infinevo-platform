# Feature: Self-Service Portal "Home" Tab & Mobile Menu

> Spec for Item #4 (Part 1: Home Tab + Mobile Navigation, recommended to build first).
> Follow-up Item #4 Part 2 (`W-124`: Leave/Payslip/Attendance/Tax tab graphs, Payslip list PDF download, Team calendar) is split out per `.claude/skills/plan-feature/SKILL.md` size cap.
> Follows `docs/target-state/features/TEMPLATE.md`.

| Field | Value |
|---|---|
| **Feature ID** | `W-123` · `SHELL-PORTAL` |
| **Owner** | krushna |
| **Apps touched** | `code/frontend/src/shell/portal` (new `MyHome.jsx` panel + `PortalLayout.jsx` responsive menu) |
| **Related gaps** | Manager self-service audit (no "my day at a glance" landing tab; 10 horizontal tabs overflow on mobile) |
| **Status** | Draft *(pending manager / founder approval before coding — `CONVENTIONS.md` rule 1)* |
| **Approved by** | *(pending)* |
| **Approved on** | — |

---

## Size cap

| Axis | This spec | Limit |
|---|---|---|
| Backend module (`core`, `hrms`, `payroll`, `shared`) | none (frontend aggregates existing `/v1/me/*`, `/v1/hrms/*`, and `/v1/holidays` endpoints) | 1 |
| Flyway migration | none | 1 |
| Externally testable behaviour | `/me` opens on a **Home** tab showing greeting + clock action, Leave/WFH/Payslip tiles, quick actions, pending requests, and upcoming holidays/leaves; on mobile viewports, portal tabs collapse into a side drawer menu | 1 |
| Frontend area | `shell/portal` | 1 |

---

## 1. Problem

| # | Today | Evidence |
|---|---|---|
| 1 | `/me` opens straight onto whichever panel the server returns first (typically `My Profile`) with no summary landing view ("my day at a glance"). | `code/frontend/src/shell/portal/PortalLayout.jsx:137-139, 166-205` |
| 2 | Employees must click across separate tabs (`My Leave`, `My WFH`, `My Payslips`, `My Timesheet`, `Holiday Calendar`) to check balances, latest net pay, or pending requests. | `code/frontend/src/shell/portal/portalService.js:94-148` |
| 3 | All portal tabs render in one horizontal `<Tabs type="line">` bar (`PortalLayout.jsx:223-236`), which overflows / squeezes when 10+ tabs are enabled on a phone screen. | `code/frontend/src/shell/portal/PortalLayout.jsx:223-236` |

---

## 2. Scope

**In scope**

- Add **Home** (`key: 'home'`) as the first tab in `PortalLayout.jsx` whenever `/v1/me/panels` returns ≥ 1 panel, making `/me` default to `home` (and `/me/home` valid).
- Create `code/frontend/src/shell/portal/panels/MyHome.jsx` composed strictly from panels/modules the user actually holds:
  1. **Greeting strip:** Employee name, today's date, and Clock In / Clock Out button (shown when `HRMS` module + `hrms.attendance.mark` is held).
  2. **Quick action buttons:** `Apply leave` (`/me/leave/apply`), `Apply WFH` (`/me/wfh/apply`), `Regularize` (`/hrms/regularizations`), `View payslip` (`/me/payslips/:latestId`) — each shown only if the corresponding panel/permission is held.
  3. **Summary tiles (3 cards):**
     - **Leave tile:** Active days available + pending days + `Apply` button (`portalService.getLeaveBalances()`).
     - **WFH tile:** Days left + `Apply` button (`portalService.getWfhBalance()`).
     - **Last payslip tile:** Latest period & net pay + `View` button (`portalService.getPayslips(0, 1)`).
  4. **My pending requests:** Combined, date-sorted list of `PENDING` Leave (`getLeaveRequests`), `PENDING` WFH (`getWfhRequests`), and (when HRMS held) pending Regularizations / Overtime, with status tag and click-through to detail.
  5. **Coming up:** Next upcoming tenant holidays (`/v1/holidays`) + employee's upcoming `APPROVED` leaves.
  6. **To do:** Actionable reminders derived from existing endpoints — unsubmitted current-week timesheet (`getTimesheet()`), incomplete onboarding tasks (`MyOnboarding` / `/v1/me/onboarding`), and open tax declaration window (when `taxDeclaration` panel is held).
- **Mobile responsive navigation in `PortalLayout.jsx`:** On screens `< md` (`Grid.useBreakpoint()`), replace the horizontal tab strip with a **Menu** button + Ant Design `<Drawer>` vertical `<Menu>` listing all entitled tabs so 10+ tabs remain usable on phones.

**Out of scope**

- Graphs inside `My Leave`, `My Payslips`, `My Attendance`, and `Tax` tabs, direct PDF download from `MyPayslips` list (note: single-payslip `Download / Print PDF` already exists in `PayslipPage.jsx:137-145`), Team Calendar, and `"Who is approving"` server projection — queued as **`W-124`**.
- Modifying backend `PortalPanelService.java` panel list (keeps `PortalPanelDiscoveryIT` and `PortalPanelOrderTest` green; `home` is mounted on the frontend like `holidayTab` at `PortalLayout.jsx:193-204`).

---

## 3. Decisions

| Point | Choice | Why |
|---|---|---|
| Frontend-only `home` tab (like `holidayTab`) | Mount `home` in `PortalLayout.jsx` when `panels.length > 0` (before `tabItems`), and allow `panelId === 'home'` in the guard (`PortalLayout.jsx:141-147`) | Avoids changing `PortalPanelService.java` and keeps `PortalPanelDiscoveryIT` / `PortalPanelOrderTest` green; if `panels` is empty, `portal-empty` still renders |
| Permission & module gating per Home block | Each Home block checks `panels.some(p => p.code === ...)` and `useCan(...)` / `useHasModule(...)` before fetching or rendering | Matches `PortalPanelService` 3-gate model (`PortalPanelService.java:19-25`): a Payroll-only tenant never fires HRMS calls or shows broken cards |
| Resilient parallel loading | Use `Promise.allSettled([...])` in `MyHome.jsx` | One failing widget (e.g. holidays or WFH) shows its own empty/retry state rather than breaking the entire Home screen |
| Clock In / Clock Out reuse | Call existing `attendanceService` (`src/hrms/attendance/attendanceService.js`) when `hasHrms && canClock` | Reuses existing `TodayResponse` and clock-in/out endpoints without duplicating API logic |
| Mobile menu threshold | `screens.md === false` (`< 768px`, Ant Design `Grid.useBreakpoint()`) renders Drawer side menu; `>= 768px` keeps standard `<Tabs>` | Clean responsive switch with zero CSS hacks |

---

## 4. Flow

```
[Employee opens /me]
   --> PortalLayout fetches GET /api/v1/me/panels
         --> panels.length > 0: prepends Home tab (activeKey = 'home')
         --> MyHome mounts, checks held panels & permissions, fires Promise.allSettled:
               - portalService.getProfile()
               - [if HRMS + mark] attendanceService.today()
               - [if leave panel] portalService.getLeaveBalances() + getLeaveRequests()
               - [if wfh panel] portalService.getWfhBalance() + getWfhRequests()
               - [if payslips panel] portalService.getPayslips(0, 1)
               - [if timesheet panel] portalService.getTimesheet()
               - holidaysService.list()
   --> Renders Greeting + Clock button, Quick Actions, 3 Summary Tiles,
       Combined Pending Requests, Coming Up, and To Do list
```

---

## 5. Backend changes

None. All data comes from existing endpoints (`GET /api/v1/me/employee`, `/v1/me/leave-balances`, `/v1/me/leave-requests`, `/v1/me/wfh-balance`, `/v1/me/wfh-requests`, `/v1/me/payslips`, `/v1/me/timesheet`, `/v1/hrms/attendance/today`, `/v1/holidays`).

---

## 6. Frontend changes

Paths are under `code/frontend/src/shell/portal/`.

| File | Change |
|---|---|
| `panels/MyHome.jsx` (new) | Employee Home dashboard panel: Greeting strip (name, today's date, Clock In/Out), Quick Action buttons, Leave / WFH / Last Payslip summary tiles, combined Pending Requests table/list, Coming Up (holidays + approved leave), and To Do checklist |
| `PortalLayout.jsx` | Add `home` tab (`HomeOutlined`, `MyHome`) as first tab when `panels.length > 0`; default `activeKey` to `'home'` on `/me`; allow `panelId === 'home'` in access guard (`:141-147`); add `< md` responsive `<Drawer>` + `<Menu>` navigation replacing horizontal `<Tabs>` bar on mobile |

**Routes added**

None (`/me` and `/me/:panelId` in `code/frontend/src/shell/routes.js:18-19` already handle `/me/home`).

---

## 7. Database changes

> Flyway only. Never `ddl-auto`. See `CONVENTIONS.md` rule 4.

None. Creates no table, no migration, no backend code.

---

## 8. Tests

| Type | File | Covers |
|---|---|---|
| Unit (FE) | `code/frontend/src/shell/portal/panels/MyHome.test.jsx` (new) | Renders greeting with employee name; hides Leave/WFH/Payslip/Clock blocks when user lacks those panels/permissions; renders combined pending requests sorted by date; Clock In/Out button triggers `attendanceService` and refreshes state; Quick Action buttons navigate to `/me/leave/apply`, `/me/wfh/apply`, `/me/payslips/:id` |
| Unit (FE) | `code/frontend/src/shell/portal/PortalLayout.test.jsx` | Existing tests updated for `Home` as default first tab on `/me`; `/me/home` renders `MyHome`; `/me/unknown` still renders 403 `Panel Not Available`; mobile breakpoint (`md: false`) renders menu drawer trigger instead of horizontal tab bar |

---

## 9. Verification

```bash
cd infinevo-platform/code/frontend
npx vitest run src/shell/portal
npm run lint
npm run build
```

| Check | Expected | Result |
|---|---|---|
| Open `/me` | Opens on **Home** tab showing greeting, summary tiles, quick actions, pending requests, coming up, to-do | *(pending)* |
| Payroll-only employee opens `/me` | Home tab shows Profile/Payslips/Leave tiles only; no HRMS clock or timesheet calls/errors | *(pending)* |
| Resize viewport to 375px (`< md`) | Horizontal 10-tab bar becomes a compact Menu button opening a vertical Drawer | *(pending)* |

---

## 10. Risks

| Risk | Likelihood | Mitigation |
|---|---|---|
| Extra network calls on `/me` load (up to 6–7 parallel reads) | Medium | Fetch only blocks whose panel/permission is held; use `Promise.allSettled` so slow/optional widgets never block the page |
| Existing `PortalLayout.test.jsx` expects first panel (`My Profile`) to render immediately on `/me` | High | Update `PortalLayout.test.jsx` assertions for `Home` as first tab and keep `/me/profile` direct navigation test passing |

---

## 11. Rollback

Revert the feature commit(s) (`MyHome.jsx`, `PortalLayout.jsx`, `PortalLayout.test.jsx`). Zero backend or database impact.
