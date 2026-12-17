# Feature: Platform admin changes a company's tenant admin

| Field | Value |
|---|---|
| **Feature ID** | W-128 |
| **Owner** | Claude (standing approval, 2026-11-25) |
| **Apps touched** | core backend (`tenant`, `authz`), frontend (`core/admin`) |
| **Status** | Ready |
| **Approved by** | Founder, in chat 2026-12-17 (scope: add or replace admin; Claude writes and builds) |
| **Depends on** | W-12.1, W-73.2, W-73.4 (all on main) |
| **Build order** | New (2026-12-17) |
| **Flyway** | none |
| **Size** | S |

## 1. Problem

| Who | Can change who administers a company today | Where |
|---|---|---|
| The company's tenant admin | Yes. They can give `tenant-admin` to another user, but cannot remove their own and cannot remove the last active one | `code/backend/core/src/main/java/com/infinevo/core/authz/RoleServiceImpl.java:397-408` |
| Platform admin | No. They can only resend the first admin's invitation | `code/backend/core/src/main/java/com/infinevo/core/tenant/TenantController.java:101-106` |

When a company's admin leaves, typed the wrong email or is unreachable, the platform admin's only route is to impersonate the company in a bootstrap session and use Users & Access. That takes several steps, and nothing in the audit log records that the platform made the change.
Live example: on 2026-12-17, the Shreenidhi Finance company created 2026-11-23 (`e0f790be-…`) had a single tenant admin.

## 2. Scope

**In scope:** one behaviour. **On a company's page, a platform admin can make someone the company's tenant admin.** There are two ways:

| Way | What happens | Old admin |
|---|---|---|
| A. Existing user | An `ACTIVE` user of that company gets the `tenant-admin` role and keeps every role they already hold | Optional: also take `tenant-admin` away from one named current admin. They keep their other roles |
| B. New email | A `tenant-admin` invitation is sent to the address through the same path provisioning uses (`TenantServiceImpl.java:341-356`) | Not removed. The old admin stays until the new one accepts, so the company is never left without an admin. The platform admin comes back and uses way A to remove the old admin afterwards |

**Out of scope:** removing an admin without adding one, changing the admin's name or email, and anything about the `platform-admin` role.

**Rules**
- The platform tenant itself is refused, as `applyCountryTemplate` already does (`TenantServiceImpl.java:289-291`).
- Way A is refused (`409`) when the user is already an admin, is not `ACTIVE`, or belongs to another company (`404`).
- The removal is refused (`409`) when the named old admin does not hold `tenant-admin` or is the same person as the new admin.
- The new admin is added before the old one is removed, in one transaction, so `requireAnotherActiveAdmin` (`RoleServiceImpl.java:486-496`) always passes. The guard still runs.
- Way B is refused (`409`) when the email already belongs to a user of that company, with the message "Use an existing user". A duplicate pending invitation is refused by the invitation service itself (`TenantController.java:155-159`).

## 3. Flow

1. Platform admin opens Tenants, picks a company and finds the **Administrators** card on the Overview tab.
2. The card lists the current tenant admins and any admin invitation still waiting for an answer.
3. They click **Change administrator**. A modal offers two choices: *Existing user* (searchable select of the company's active users) and *Invite new email*.
4. *Existing user* shows a checkbox: "Also remove tenant admin from …". The old admin is picked from the current admins and nothing is ticked by default.
5. On **Save**, the card reloads and a success message names what was done. Errors show the server's message.

## 4. Backend changes (`core` only)

| File | New or changed | What |
|---|---|---|
| `core/tenant/TenantController.java` | changed | `GET /api/v1/tenants/{id}/users`: the company's users. `POST /api/v1/tenants/{id}/admins`: body `{ "user_account_id": uuid, "remove_user_account_id": uuid? }` or `{ "email": string }`, exactly one of the two. Both need `core.tenant.provision`. POST returns `200` with the new admin list |
| `core/tenant/TenantAdminService.java` + `Impl` | new | `listUsers(tenantId)` and `changeAdmin(tenantId, request, actorUserId)`. Same pattern as `resendAdminInvitation`: `platformTenant.requirePlatformTenant()`, existence check through `core.get_tenant_overview(?)` (`TenantServiceImpl.java:247-251`), then the work inside a `runAsTenant` block (`TenantServiceImpl.java:316-332`). Extract `runAsTenant` and `inviteAdministrator` into a small shared helper in the `tenant` package rather than copying them |
| `core/tenant/TenantUserResponse.java` | new | `user_account_id`, `email`, `first_name`, `last_name`, `status`, `tenant_admin` (boolean) |
| `core/authz/RoleService.java` + `Impl` | changed | New `grantTenantAdmin(UUID newAdmin, UUID removeFromOrNull)` on the bound tenant: adds the `tenant-admin` grant, flushes, then removes the old grant behind `requireAnotherActiveAdmin`, then `bumpAfterCommit(tenantId)` so the change takes effect on the next request on every replica. Reuses `tenantAdminRoleId`, `requireAccount` and the existing exceptions |
| audit | — | `core.user_role` is not `@Audited` (`core/authz/UserRole.java:19`), so write one `AuditChange` per grant and per removal with `AuditWriter.write` (as `AiActionServiceImpl.java:170` does). Write it **inside** `runAsTenant`, so the row lands in the company's audit log with the platform user as actor. Way B: the invitation is already the record |

Error mapping: `RoleService.NotFoundException` → `404`, `AdminGuardException`/`IllegalStateException` → `409`, a bad body → `400`. Use `ApiErrorResponse` as the existing handlers do.

## 5. Frontend changes (`core/admin` only)

| File | New or changed | What |
|---|---|---|
| `frontend/src/core/admin/tenantService.js` | changed | `listUsers(id)` and `changeAdmin(id, body)`, both `PLATFORM_ONLY`, as `resendAdminInvitation` (`tenantService.js:70-73`) |
| `frontend/src/core/admin/TenantAdminsCard.jsx` | new | The Administrators card and the Change administrator modal (§3). Ant Design, matching the other cards |
| `frontend/src/core/admin/TenantDetail.jsx` | changed | Render the card in the Overview, after the details block (`TenantDetail.jsx:317-335`). Hidden for the platform tenant |

## 6. Database changes

None. This adds no table, no Flyway script and no money. Reads and writes go through existing tables under their RLS (`core.user_account` V009, `core.user_role` V023), with the tenant bound by `runAsTenant`. `audit_log` rows use the existing table (V008).

| Standing rule | Impact |
|---|---|
| `tenant_id` + RLS on new tables | no new table |
| Flyway for schema change | no schema change |
| `Money`/`BigDecimal` | no money |
| Index on `tenant_id` (DEBT-018) | no new query shape. `idx_user_role_tenant_user_role` covers it |
| Expand / contract | nothing destructive. Only a role grant is removed, and only behind the last-admin guard |
| No cross-module reference | `core` only |

GAP_INVENTORY: no overlap. This is new capability.

## 7. Tests

| Test | Proves |
|---|---|
| `TenantAdminServiceIT` (Testcontainers) | Way A grants, keeps other roles and writes an audit row in the target tenant. With removal, the old admin loses only `tenant-admin`. Way B creates a `tenant-admin` invitation. Platform tenant refused. A non-active user, an existing admin or another company's user is refused. Removing yourself as the new admin is refused. An email that is already a user is refused |
| `RoleServiceImpl` unit | `grantTenantAdmin` adds before it removes. The guard still refuses when the result would leave no active admin |
| `TenantControllerTest` | Both endpoints need `core.tenant.provision` (`403` without it) and map the errors in §4 |
| `TenantAdminsCard.test.jsx` | Lists admins. The modal sends the right body for each way. The removal checkbox is shown only for way A. A server error message is shown |

## 8. Verification

```bash
cd code/backend && mvn -q -pl core -am test -Dtest='TenantAdminService*,RoleServiceImpl*,TenantController*' -Dsurefire.failIfNoSpecifiedTests=false
# expected: BUILD SUCCESS, 0 failures
cd code/frontend && npx vitest run src/core/admin
# expected: all admin tests pass
npx eslint src/core/admin && npx vite build
# expected: no errors
```
The ITs need Docker. If Docker is not available locally, CI's `backend` job is the evidence.

## 9. AI helper

None. Every new screen is on the platform admin's Tenants page. The helper serves HR, the payroll officer and the tenant admin inside a company (W-114). It is not a platform-staff tool, and helping one company's users change their own admin through the platform would bypass this card's permission. No help article: `HelpArticlesMatchTheMenuTest` covers tenant menus, and this adds no menu item.

## 10. Risks

- **Wrong tenant bound when writing the audit row:** `AuditWriter` refuses an unbound tenant, and a row written outside `runAsTenant` would land in the platform tenant. Mitigation: the IT reads the audit row back in the target tenant.
- **A removed admin's open session:** it keeps its rights until the cache bump reaches the replicas, which happens on the next request.

## 11. Rollback

Revert the branch. No data shape changes. Grants made through the feature are ordinary `core.user_role` rows, and the company's own admin can change them.
