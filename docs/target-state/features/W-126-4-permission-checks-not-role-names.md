# Feature: Replace role name checks with permission checks

| Field | Value |
|---|---|
| **Feature ID** | W-126.4 |
| **Owner** | krushna |
| **Apps touched** | hrms backend (`exit`), core backend (`ai/starter`, `ai/help`), frontend (`src/core/employee/tabs`, `src/shell/screens`) |
| **Status** | Ready |
| **Approved by** | Founder, in chat 2026-12-10 |
| **Depends on** | W-126.1 |
| **Build order** | New (founder 2026-12-10) |
| **Flyway** | none |
| **Size** | S |

## 1. Problem

Four places decide by role code, so a custom "Junior HR" role is invisible to them:

| Place | Evidence |
|---|---|
| Exit and clearance notices go to `hr`, `tenant-admin`, `payroll-officer` | `code/backend/hrms/src/main/java/com/infinevo/hrms/exit/ExitNotifier.java:35,38` |
| Reporting manager dropdown limited to `manager`, `hr`, `tenant-admin` | `code/frontend/src/core/employee/tabs/ReportingLineTab.jsx:79` |
| Welcome staff cards for `hr`, `manager`, `payroll-officer` | `code/frontend/src/shell/screens/Welcome.jsx:14` |
| AI starters and role guides keyed to seeded codes | `code/backend/core/src/main/java/com/infinevo/core/ai/starter/AiStarterRegistry.java:24-32`, `core/ai/help/HelpLibrary.java:71` |

## 2. Scope

**In scope**
- `ExitNotifier`: HR notices to users holding `hrms.exit.manage`; clearance notices to users holding `hrms.exit.manage` or `payroll.settlement.manage`. Needs a core read port `UsersHoldingAction` (core owns `core.user_role` and `core.role_action`; hrms may not read them directly).
- `ReportingLineTab.jsx`: candidates are employees whose user holds `core.approval.decide` or `core.leave.approve`. The employee search endpoint gains `?holdsAnyAction=` filter in core.
- `Welcome.jsx`: cards built from the navigation feed the shell already has; the `STAFF_ROLES` list goes.
- `AiStarterRegistry`: a starter is keyed by the action and screen it needs, not the role. `ROLE_ORDER` becomes an order by action group. A custom role holding `hrms.exit.manage` sees the HR starters.
- `HelpLibrary` role guides: the six shipped guides stay as named duty guides; a user is shown the guides whose required actions they hold. The seeded-code set becomes a map guide to required actions.
- A build test `NoRoleCodeCheckTest` fails on a string literal of any seeded role code in `hrms/`, `payroll/` and `core/ai/` main code, except `RoleServiceImpl` and the seed.

**Out of scope**
- Home path by role (D-35) already uses the feed. Keycloak realm roles.

## 3. Flow

```
exit recorded --> ExitNotifier --> UsersHoldingAction.find(tenantId, "hrms.exit.manage") --> notification
```

## 4. Backend changes

| Layer | File | Change |
|---|---|---|
| Port | `core/authz/UsersHoldingAction.java` | new read port, `List<UUID> userAccountIds(UUID tenantId, Set<String> actions)` |
| Impl | `core/authz/UsersHoldingActionImpl.java` | join `core.user_role` to `core.role_action`, archived roles excluded |
| Service | `hrms/exit/ExitNotifier.java` | use the port; constants removed |
| Controller | `core/employee/EmployeeSearchController` | `holdsAnyAction` filter |
| AI | `core/ai/starter/AiStarterRegistry.java`, `core/ai/help/HelpLibrary.java` | action-keyed |
| Test | `core/.../NoRoleCodeCheckTest.java` | build guard |

**API contract**

| Method | Path | Request | Response | Auth |
|---|---|---|---|---|
| GET | `/api/v1/employees/search?holdsAnyAction=a,b` | | existing shape | `core.employee.read` |

## 5. Frontend changes

| File | Change |
|---|---|
| `src/core/employee/tabs/ReportingLineTab.jsx` | search with `holdsAnyAction` |
| `src/shell/screens/Welcome.jsx` | cards from `useNavigation()` |

## 6. Database changes

None.

## 7. Standing rules

Creates no table. hrms reaches core only through the new port in `core`. No money.

## 8. Gaps overlapped

None.

## 9. Verification

```
cd code/backend && mvn -pl core,hrms test -Dtest='UsersHoldingActionImplTest,ExitNotifierTest,AiStarterRegistryTest,HelpLibraryTest,NoRoleCodeCheckTest'
```
Expected: green; a custom role `jr-hr` holding `hrms.exit.manage` receives the exit notice; `NoRoleCodeCheckTest` fails if `"payroll-officer"` is added back to `ExitNotifier`.

```
cd code/frontend && npm test -- ReportingLineTab Welcome
```
Expected: green; a user whose feed has Pay runs sees that card whatever their role code.

## 10. AI helper

Starters and role guides become permission-driven in this part. No new screen, no help article, no Confirm action.
