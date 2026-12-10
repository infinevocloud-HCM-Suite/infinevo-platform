# Feature: Unlock the operational roles and add role clone

| Field | Value |
|---|---|
| **Feature ID** | W-126.1 |
| **Owner** | krushna |
| **Apps touched** | core backend (`authz`), migration (core) |
| **Status** | Ready |
| **Approved by** | Founder, in chat 2026-12-10 (role split proposal, steps 1-5 as one ticket) |
| **Depends on** | nothing |
| **Build order** | Not in `docs/target-state/09-build-order.md`; W-126 is new (founder, 2026-12-10) |
| **Flyway** | `V309` (core) |
| **Size** | S |

## Founder decisions (2026-12-10)

| Question | Decision |
|---|---|
| Which roles stay locked | `platform-admin`, `tenant-admin`, `employee`. A tenant must never be able to lock itself out |
| Which roles open up | `hr`, `manager`, `payroll-officer`, `finance`: rename, change permissions, archive. Code stays fixed |
| Delete | A role with users is archived, not deleted. Archived roles are hidden from assignment and keep their history |
| Clone | Any role, locked or not, can be copied into a new editable role |
| Who may do it | `core.role.manage`, which stays with `tenant-admin` only. A role manager may not grant an action they do not hold themselves |

## 1. Problem

Seven seeded roles are `is_system = true` (`code/backend/migration/src/main/resources/db/migration/core/V021__role.sql:9,20`) and `RoleServiceImpl` refuses to edit or delete any of them (`code/backend/core/src/main/java/com/infinevo/core/authz/RoleServiceImpl.java:187-188,226-227`). A company that wants a Junior HR who cannot see salaries has to build a role from 100+ checkboxes with no copy to start from.

## 2. Scope

**In scope**
- `is_system` stays true only for `platform-admin`, `tenant-admin`, `employee`. V309 flips the other four to false for every tenant and the seed function `core.seed_system_roles` (V022) seeds them that way for new tenants.
- `core.role.archived_at` (nullable). Archived roles are excluded from `GET /api/v1/roles` by default (`?includeArchived=true` shows them), from user role assignment, and from the AI role guide.
- `POST /api/v1/roles/{id}/clone` with `{ name }`: copies every `core.role_action` row to a new role with an auto code (slug of the name, unique per tenant).
- `delete()` archives when `core.user_role` has rows for the role; deletes when it has none.
- Escalation guard in `create`, `update`, `clone`: the caller must hold every action they grant, else `403 ACTION_NOT_HELD` listing the codes. `tenant-admin` holders bypass (they hold everything in effect).

**Out of scope**
- The screen (W-126.2). Permission split (W-126.3). Role name checks elsewhere (W-126.4).

## 3. Flow

```
tenant-admin --> /roles (W-126.2) --> POST /api/v1/roles/{id}/clone --> RoleServiceImpl.clone --> core.role, core.role_action
```

## 4. Backend changes

| Layer | File | Change |
|---|---|---|
| Controller | `core/authz/RoleController.java` | add `clone`, `includeArchived` query on list |
| Service | `core/authz/RoleService.java`, `RoleServiceImpl.java` | `clone`; `update` and `delete` allow non-system; archive path; escalation guard |
| Entity | `core/authz/Role.java` | `archivedAt` |
| Repository | `RoleRepository` | `findByTenantIdAndArchivedAtIsNull` |
| DTO | `RoleResponse` | `archivedAt`, `userCount`, `protected` (= `isSystem`) |

**API contract**

| Method | Path | Request | Response | Auth |
|---|---|---|---|---|
| POST | `/api/v1/roles/{id}/clone` | `{name}` | `RoleResponse` 201 | `core.role.manage` |
| GET | `/api/v1/roles?includeArchived=` | | `[RoleResponse]` | `core.role.read` |
| PUT | `/api/v1/roles/{id}` | unchanged | 409 only for the three locked roles | `core.role.manage` |
| DELETE | `/api/v1/roles/{id}` | | 204; archives if in use | `core.role.manage` |

## 5. Frontend changes

None in this part.

## 6. Database changes

| Migration | Tables | Tenant-aware? | Reversible? |
|---|---|---|---|
| `V309__role_unlock_and_archive.sql` | `core.role` add `archived_at TIMESTAMPTZ NULL`; `UPDATE core.role SET is_system=false WHERE code IN ('hr','manager','payroll-officer','finance')`; replace `core.seed_system_roles` | yes, existing table with RLS | expand only |

- [x] No new table. `tenant_id` and RLS already on `core.role`.
- [x] No money columns.
- [x] Every statement names `core.`.

## 7. Standing rules

Creates no table. No cross-module reference. No money. Index: none new, `archived_at` is a filter after the tenant index.

## 8. Gaps overlapped

`D-32` / `D-73` (custom role assignment) is already fixed; this part builds on it. No GAP_INVENTORY IDs.

## 9. Verification

```
cd code/backend && mvn -pl core -am test -Dtest='RoleServiceImplTest,RoleControllerIT'
```
Expected: green, with new tests
- editing `hr` succeeds, editing `tenant-admin` gives 409
- clone of `payroll-officer` has the same action codes and `system=false`
- delete of a role with one user sets `archivedAt` and the list hides it
- a manager holding only `core.role.manage` and `core.employee.read` gets 403 granting `payroll.salary.read`

```
cd code/backend && mvn -pl migration test
```
Expected: V309 applies; `SELECT code, is_system FROM core.role` shows only three true per tenant.

## 10. AI helper

No new screen. `core.my_role_guide` (W-114.12) skips archived roles. No help article change; the roles article is updated in W-126.2.
