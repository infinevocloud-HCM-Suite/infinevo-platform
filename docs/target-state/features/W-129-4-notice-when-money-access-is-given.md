# Feature: Notice when money access is given

| Field | Value |
|---|---|
| **Feature ID** | W-129.4 |
| **Owner** | nobody yet |
| **Apps touched** | core backend (`authz`, `notification`), migration (core) |
| **Status** | Ready |
| **Approved by** | Founder direction in chat 2026-12-17; management brief `.claude/outputs/2026-12-17-tenant-admin-as-it-admin-brief.md` |
| **Depends on** | W-129.3 (`reference.action.is_money`) |
| **Build order** | Not in `docs/target-state/09-build-order.md`. Audit lane, after `.1` and once `.3` is on `main` |
| **Flyway** | next free version at build time, `core/` |
| **Size** | S |

## 1. Problem

An audit row (W-129.1) records that someone took a payroll role, but nobody is told. If the tenant admin is the only one who reads the audit log, the record catches nothing.

## 2. Scope

**In scope**
- A notice, in-app and email, when:
  - a user is given a role that holds at least one money permission, or
  - a money permission is added to a role that has users.
- Recipients: active users holding `payroll.run.approve` or `payroll.salary.manage`, found by permission, not by role name. The person who made the change and the person who gained access are left out.
- The notice says who gained access, which role, and who gave it.

**Out of scope**
- Blocking the change. A switch to turn the notice off (W-127 preferences do not list it).
- A tenant with no such recipient yet. Nothing is sent; the audit row is the record.

## 3. Flow

```
RoleServiceImpl.replaceUserRoles / update --> commit --> MoneyAccessNotifier --> UsersHoldingAction --> NotificationService.compose
```

## 4. Backend changes

| Layer | File | Change |
|---|---|---|
| Event | `core/notification/NotificationEvent.java` | add `MONEY_ACCESS_GIVEN("employee_name", "target_name", "role_name", "actor_name")` |
| Notifier | `core/authz/MoneyAccessNotifier.java` (new) | composes after commit in its own transaction, as `ExitNotifier` does (`code/backend/hrms/src/main/java/com/infinevo/hrms/exit/ExitNotifier.java:25-28`) |
| Service | `core/authz/RoleServiceImpl.java:410-412` and the `update` path at `:302-305` | call the notifier with the added roles or added codes |
| Repository | `core/authz/RoleActionRepository.java` | which of these role ids hold an `is_money` code |

Recipients come from `UsersHoldingAction` (`code/backend/core/src/main/java/com/infinevo/core/authz/UsersHoldingAction.java:19,25`). A recipient with no employee record is reached by email.

The trap: a notice that cannot be composed is logged and never undoes the role change (`code/backend/core/src/main/java/com/infinevo/core/notification/NotificationService.java:36-38`).

## 5. Frontend changes

None.

## 6. Database changes

| Migration | Tables | Tenant-aware? | Reversible? |
|---|---|---|---|
| `V<next>__money_access_given_notification.sql` | template rows for `MONEY_ACCESS_GIVEN`, in-app and email, for existing and new tenants; same shape as `code/backend/migration/src/main/resources/db/migration/core/V303__letter_issued_notification.sql` | yes, existing table with RLS | additive |

- [x] No new table.
- [x] Every statement names `core.`.

## 7. Standing rules

Creates no table. No money column. No cross-module reference: the permission codes are strings, the lookup is in `core`.

## 8. Gaps overlapped

None in `legacy/docs/GAP_INVENTORY.md`.

## 9. Verification

```
cd code/backend && mvn -pl core -am test -Dtest='MoneyAccessNotifierTest,RoleServiceImplTest'
```
Expected: green, with new tests
- tenant admin gives himself `payroll-officer`: the finance user gets one notice naming him as both target and actor; he gets none
- giving `manager` (no money permission) sends nothing
- adding `payroll.salary.read` to `hr`, which has users, sends one notice per recipient
- a failing template does not roll back the role change

```
cd code/backend && mvn -pl migration test
```
Expected: the template rows exist for every tenant.

## 10. AI helper

No new screen. Help article `roles` gains one line: finance and payroll are told when someone gains money access. No tool, no action.
