# Feature: Role changes in the audit log

| Field | Value |
|---|---|
| **Feature ID** | W-129.1 |
| **Owner** | nobody yet |
| **Apps touched** | core backend (`authz`), shared backend (`audit`) |
| **Status** | Ready |
| **Approved by** | Founder direction in chat 2026-12-17; management brief `.claude/outputs/2026-12-17-tenant-admin-as-it-admin-brief.md` |
| **Depends on** | nothing |
| **Build order** | Not in `docs/target-state/09-build-order.md`; W-129 is new (founder, 2026-12-17). Audit lane, built in parallel with the database lane (`.2`, `.3`): `.1` first, then `.4` and `.5` once `.3` is on `main` |
| **Flyway** | none |
| **Size** | S |

## 1. Problem

Giving a role, removing a role and changing what a role can do leave no audit row. A user can give himself the payroll role, look, and remove it again with no record.

- Audit is opt-in per entity: `code/backend/shared/src/main/java/com/infinevo/shared/audit/AuditEventListener.java:23,130`
- The three role entities do not opt in: `code/backend/core/src/main/java/com/infinevo/core/authz/Role.java:24`, `RoleAction.java:21`, `UserRole.java:19`
- A removed role is deleted outright: `code/backend/core/src/main/java/com/infinevo/core/authz/RoleServiceImpl.java:410`

## 2. Scope

**In scope**
- `@Audited` on `Role`, `RoleAction` and `UserRole`. Insert, update and delete each write one audit row.
- The audit list shows names, not ids, for these three tables: `role_name` for `role_id`, `user_email` for `user_account_id`. Added at read time.
- Help article `audit-log` gets one line: role changes are listed.

**Out of scope**
- Rows written by a migration or a seed function. They do not pass through Hibernate and stay unaudited.
- The notice to finance and payroll (W-129.4). Hiding money values (W-129.5).

## 3. Flow

```
PUT user roles --> RoleServiceImpl.replaceUserRoles --> core.user_role insert/delete --> AuditEventListener --> core.audit_log
GET /api/v1/audit --> AuditQueryService --> role_name, user_email added for the three role tables
```

## 4. Backend changes

| Layer | File | Change |
|---|---|---|
| Entity | `core/authz/Role.java`, `RoleAction.java`, `UserRole.java` | add `@Audited` |
| Port | `shared/audit/AuditNames.java` (new) | `roleName(tenantId, roleId)`; core implements it, as `RoleSource` is implemented for `MeController` (`code/backend/shared/src/main/java/com/infinevo/shared/identity/MeController.java:45`) |
| Service | `shared/audit/AuditQueryService.java` | for `core.role_action` and `core.user_role` rows, add `role_name` and `user_email` to the values shown |

The trap: every delete of these rows must stay an entity delete. They are today (`RoleServiceImpl.java:304,334,410`). A bulk JPQL or native delete would skip the audit.

Actor: the caller, as `AuditWriter` already resolves it, including "staff as tenant-admin (bootstrap)" (`code/backend/shared/src/main/java/com/infinevo/shared/audit/AuditWriter.java:229-230`).

## 5. Frontend changes

None. `AuditTab.jsx` already shows the values map.

## 6. Database changes

None.

## 7. Standing rules

Creates no table. No migration. No money. `shared` does not reference `core`; the name lookup is a port `core` implements.

## 8. Gaps overlapped

None in `legacy/docs/GAP_INVENTORY.md`.

## 9. Verification

```
cd code/backend && mvn -pl core -am test -Dtest='RoleAuditIT,RoleServiceImplTest'
```
Expected: green, with new tests
- giving a role to a user writes one `INSERT` row on `core.user_role` with the caller as actor
- removing it writes one `DELETE` row holding the role id and user id
- adding and removing a permission on `hr` writes one `INSERT` and one `DELETE` row on `core.role_action`
- renaming or archiving a role writes an `UPDATE` row on `core.role`
- `GET /api/v1/audit` returns `role_name` and `user_email` for those rows

## 10. AI helper

No new screen. Help article `audit-log` gains one line. No new tool and no action.
