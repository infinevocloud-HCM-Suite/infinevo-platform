# Feature: Role Builder screen

| Field | Value |
|---|---|
| **Feature ID** | W-126.2 |
| **Owner** | krushna |
| **Apps touched** | frontend (`src/core/roles`), core backend (`authz`, help article) |
| **Status** | Ready |
| **Approved by** | Founder, in chat 2026-12-10 |
| **Depends on** | W-126.1 |
| **Build order** | New (founder 2026-12-10) |
| **Flyway** | none |
| **Size** | M |

## 1. Problem

`/roles` only lists roles: `rolesService.js` has one GET (`code/frontend/src/core/roles/rolesService.js:7`) and `RolesScreen.jsx` (123 lines) has no create, edit, clone or delete. The API has had all four since W-11.2 (`code/backend/core/src/main/java/com/infinevo/core/authz/RoleController.java:37-61`).

## 2. Scope

**In scope**
- Role table: Name, Code, Type (Protected / Configurable / Archived), Users, Permissions, actions Clone, Edit, Archive. Protected roles show Clone only.
- Role drawer: Name, auto code (read-only after create), "Copy from" dropdown (any role), permission list grouped by module then by resource (from the action code `module.resource.verb`, no new column), with a badge on `payroll.salary.*`, `payroll.run.view_amounts`, `payroll.payslip.*`, `payroll.bank_file.*`, `core.employee_bank.*` ("Salary data") and on `*.approve`, `*.publish`, `*.export` ("Payout").
- Dependency hint: ticking a `write`, `manage`, `approve` or `verify` verb suggests the matching `read` for the same resource. Hint only.
- Live menu preview: the drawer calls `GET /api/v1/navigation/preview?actions=a,b,c` and shows the screens the role would unlock.
- Show archived toggle.

**Out of scope**
- Assigning users to roles (already on `/users`). Approval set-up (`/approvals/definitions`).

## 3. Flow

```
tenant-admin --> /roles --> RoleBuilderDrawer --> POST/PUT /api/v1/roles, POST /clone --> RoleServiceImpl
                                              --> GET /api/v1/navigation/preview --> NavigationService (read-only)
```

## 4. Backend changes

| Layer | File | Change |
|---|---|---|
| Controller | `core/navigation/NavigationController.java` | `GET /preview?actions=` under `core.role.manage`: runs the existing feed builder against the given action set, returns screen labels and paths only |
| Help | `core/src/main/resources/help/roles-and-permissions.md` | rewrite for create, clone, edit, archive |

**API contract**

| Method | Path | Request | Response | Auth |
|---|---|---|---|---|
| GET | `/api/v1/navigation/preview?actions=` | | `[{label, path}]` | `core.role.manage` |

## 5. Frontend changes

| File | Change |
|---|---|
| `src/core/roles/rolesService.js` | create, update, clone, remove, listActions, previewMenu |
| `src/core/roles/RolesScreen.jsx` | table columns and actions above |
| `src/core/roles/RoleBuilderDrawer.jsx` | new |
| `src/core/roles/permissionGroups.js` | grouping, badges, dependency hints (pure functions, unit tested) |

**Routes added**: none, `/roles` exists.

## 6. Database changes

None.

## 7. Standing rules

Creates no table. No migration. No money. No cross-module reference: the preview uses the navigation feed `core` already owns.

## 8. Gaps overlapped

None.

## 9. Verification

```
cd code/frontend && npm test -- roles
```
Expected: green; tests for grouping, badges, hints, and that a Protected row has no Edit or Archive button.

```
cd code/backend && mvn -pl core test -Dtest='NavigationPreviewIT,HelpArticlesMatchTheMenuTest'
```
Expected: green.

Hand check on the dev environment: clone `payroll-officer` to "Payroll processor", untick `payroll.salary.read`, preview shows Pay runs but not Salary.

## 10. AI helper

Help article `roles-and-permissions` rewritten (checked by `HelpArticlesMatchTheMenuTest`). No read tool: `core.my_role_guide` already covers "what can I do". No Confirm action: changing permissions is a security step and stays on the screen.
