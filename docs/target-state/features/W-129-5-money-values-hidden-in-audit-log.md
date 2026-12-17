# Feature: Money values hidden in the audit log

| Field | Value |
|---|---|
| **Feature ID** | W-129.5 |
| **Owner** | nobody yet |
| **Apps touched** | shared backend (`audit`, `authz`) |
| **Status** | Ready |
| **Approved by** | Founder direction in chat 2026-12-17; management brief `.claude/outputs/2026-12-17-tenant-admin-as-it-admin-brief.md` |
| **Depends on** | W-129.3 (`reference.action.is_money`) |
| **Build order** | Not in `docs/target-state/09-build-order.md`. Audit lane, after `.1` and once `.3` is on `main` |
| **Flyway** | none |
| **Size** | S |

## 1. Problem

Anyone with `core.audit.read` sees the old and new values of every audited change. Salary and pay run amounts are in there, so a tenant admin reads salaries from the audit screen without taking any role.

- The hide-list covers secrets, bank and identity numbers, not amounts: `code/backend/shared/src/main/java/com/infinevo/shared/audit/AuditWriter.java:58-96`
- Amounts are stored as plain text: `AuditWriter.java:362-370`
- Payroll entities are audited, for example `code/backend/payroll/src/main/java/com/infinevo/payroll/payrun/EmployeePayRunLine.java`

## 2. Scope

**In scope**
- In `GET /api/v1/audit`, a row whose `entity_schema` is `payroll` shows every value as `***` unless the caller holds at least one money permission.
- The row itself, the actor, the time and the list of changed columns stay visible.
- Values are hidden when read. What is stored does not change.

**Out of scope**
- Rows in `core` and `hrms`. Bank and identity numbers there are already withheld at write time.
- The audit report export. It never exports values: `code/backend/core/src/main/java/com/infinevo/core/report/source/AuditLogReportSource.java:26-28`.

## 3. Flow

```
GET /api/v1/audit --> AuditQueryService.search --> caller holds a money code? --> no: payroll values become ***
```

## 4. Backend changes

| Layer | File | Change |
|---|---|---|
| Lookup | `shared/authz/MoneyActions.java` (new) | cached read of `reference.action` codes where `is_money` |
| Service | `shared/audit/AuditQueryService.java:165-193` | mask `oldValues` and `newValues` of `payroll` rows when `PermissionService.currentActions()` holds no money code |

During an impersonation session the check uses the session's permissions, as `PermissionService` already does (`code/backend/shared/src/main/java/com/infinevo/shared/authz/PermissionService.java:65-68`).

The trap: mask in the service, not in the screen. The API is what a tenant admin can call.

## 5. Frontend changes

None. `AuditTab.jsx` shows what the API returns.

## 6. Database changes

None.

## 7. Standing rules

Creates no table. No migration. No money type touched. No cross-module reference; `shared` reads `reference.action` directly.

## 8. Gaps overlapped

None in `legacy/docs/GAP_INVENTORY.md`.

## 9. Verification

```
cd code/backend && mvn -pl shared -am test -Dtest='AuditQueryServiceTest'
```
Expected: green, with new tests
- caller with `core.audit.read` only: a `payroll.employee_pay_run_line` row comes back with `changedColumns` filled and every value `***`
- caller who also holds `payroll.salary.read`: the same row shows the amounts
- a `core.employee` row is unchanged for both callers

## 10. AI helper

No new screen. Any helper read of the audit log goes through `AuditQueryService`, so it follows the same rule. Help article `audit-log` gains one line: pay amounts show as `***` without payroll access. No tool, no action.
