# Feature: Tenant admin without money permissions

| Field | Value |
|---|---|
| **Feature ID** | W-129.3 |
| **Owner** | nobody yet |
| **Apps touched** | migration (reference, core), core backend (`authz`, help) |
| **Status** | Ready |
| **Approved by** | Founder direction in chat 2026-12-17; management brief `.claude/outputs/2026-12-17-tenant-admin-as-it-admin-brief.md` |
| **Depends on** | W-129.2 (reimbursement to finance). W-129.1 is built in parallel and does not block this part (founder, 2026-12-17) |
| **Build order** | Not in `docs/target-state/09-build-order.md`. Database lane: `.2` then `.3` |
| **Flyway** | `V318` (`reference/`) |
| **Size** | M |

## Founder decisions (2026-12-17)

| Question | Decision |
|---|---|
| What the tenant admin is | An IT admin, not the owner. He sets up the organisation, users and roles |
| Can he see money | Not by default. He may give himself a payroll or finance role; that is audited (W-129.1) and notified (W-129.4) |
| Is he blocked from taking the role | No. A logged step, not a wall |

## Defaults taken, open to change

| Question | Default in this spec |
|---|---|
| What counts as money | Every `payroll.*` permission except employee self-service, plus `core.employee_bank.*` and `core.pay_input.*`. Payroll settings, salary structures and TDS rates are included |
| Today's tenant admins | **Founder, 2026-12-17: cleared at once, in every company, the migrated company included.** No carry-over role |

## 1. Problem

`tenant-admin` is seeded with every permission, so every tenant admin sees salaries, pay runs and bank details.

- The seed: `code/backend/migration/src/main/resources/db/migration/core/V313__role_unlock_and_archive.sql:42-44`
- About 40 later migrations grant new permissions to it for new tenants, by name or by `r.is_system`, for example `core/V284__fnf_permissions.sql:32-46` and `payroll/V307__payee_bills.sql:250-253`
- Our own setup session takes its permissions from this role: `code/backend/migration/src/main/resources/db/migration/core/V164__user_account_disable.sql:92-101`

## 2. Scope

**In scope**
- `reference.action.is_money` marks the money permissions. A trigger sets it for any payroll permission a later migration adds, so no ticket has to remember.
- A database guard drops any grant of a money permission to the seeded `tenant-admin` role. One rule covers every past and future migration.
- Existing grants of money permissions to `tenant-admin` are removed.
- Nothing is added to keep the old access. Whoever runs payroll must hold a payroll role; a tenant admin can give himself one.
- A bootstrap session (our staff, before the tenant has a user) holds the `tenant-admin` permissions plus every money permission.
- Help article `roles/tenant-admin.md` drops the two payroll settings lines.
- Local seed: `admin.acme` also gets `payroll-officer` and `finance` (the one-person company; smoke and load tests sign in as it). `admin.globex` stays tenant admin only.
- Browser suite: the tenant admin's home after setup is `/hrms/dashboard`, not `/payroll/dashboard`.

**Money permissions (`is_money = true`)**

| Group | Codes |
|---|---|
| All of `payroll.*` | except `*_own` codes and `payroll.tax_declaration.submit` |
| Core | `core.employee_bank.read`, `core.employee_bank.update`, `core.pay_input.read`, `core.pay_input.write`, `core.pay_input.lock` |

**Out of scope**
- Stopping the tenant admin from assigning any role, to himself or others. Kept on purpose: `code/backend/core/src/main/java/com/infinevo/core/authz/RoleServiceImpl.java:386-411`.
- Stopping him from editing a role's money permissions. The tenant-admin bypass in the escalation guard stays: `RoleServiceImpl.java:601-603`. Both are audited by W-129.1.
- The Role Builder's "Salary data" badge keeps its own list (`code/frontend/src/core/roles/permissionGroups.js:53-64`). Reading it from `is_money` is a later tidy-up.
- The `platform-admin` role. Unchanged.
- The setup checklist. Six of its eight steps are payroll (`code/backend/core/src/main/java/com/infinevo/core/setup/SetupStepCatalogue.java:31-39`). An IT-only admin cannot do them; they tick by themselves when the payroll officer does the work, or the admin skips them. A hint on the checklist is a later frontend ticket.

## 3. Flow

```
any migration or seed --> INSERT core.role_action (tenant-admin, money code) --> guard trigger --> row dropped
platform staff --> bootstrap session --> core.resolve_impersonation --> tenant-admin codes + money codes
```

## 4. Backend changes

| Layer | File | Change |
|---|---|---|
| Service | `core/authz/RoleServiceImpl.java:568-572` | Javadoc only: tenant admins no longer "hold everything"; the bypass is the IT admin's right to manage roles |
| Help | `core/src/main/resources/help/roles/tenant-admin.md:15-16` | remove the bank file template and TDS settings lines |
| Test | `migration/.../TenantAdminWithoutMoneyIT.java` (new) | the catalogue rule, a new company, a company that existed before, the guard, a later payroll action, a bootstrap session |
| Test | `migration/.../RoleCatalogueIT.java`, `W125PayeeTdsMigrationIT.java` | they asserted a tenant admin who holds everything |

## 5. Frontend changes

None. Menus follow permissions, so payroll items leave the tenant admin's menu on their own.

## 6. Database changes

| Migration | Tables | Tenant-aware? | Reversible? |
|---|---|---|---|
| `V318__tenant_admin_without_money.sql` | `reference.action` add `is_money BOOLEAN NOT NULL DEFAULT false` and a trigger that sets it; trigger on `core.role_action`; replace `core.resolve_impersonation`; delete from `core.role_action` | yes, existing tables with RLS; `reference.action` has no tenant | column is additive; the removed grants are not kept anywhere, a tenant admin gets them back by taking a payroll role |

Order inside the one script:
1. Add and fill `is_money`; add the trigger that sets it for later payroll permissions.
2. Delete the money grants from the seeded `tenant-admin` role, in every tenant.
3. Create the guard: `BEFORE INSERT OR UPDATE` on `core.role_action`, returns `NULL` when the action is money and the role is `code = 'tenant-admin' AND is_system`. Same "drop the row" pattern as the impersonate guard (`code/backend/migration/src/main/resources/db/migration/reference/V083__action_impersonate.sql:13-17`).
4. Replace `core.resolve_impersonation`: the bootstrap branch returns the `tenant-admin` codes plus every `is_money` code.

- [x] No new table.
- [x] No money column.
- [x] Every statement names its schema.

Traps:
- Nothing warns when the last person with payroll access loses it. In a company where the tenant admin runs payroll, payroll stops on deploy until someone is given a payroll role. Check the live company before deploying.
- The guard must drop, not refuse. A refusal breaks every older seed function that grants to `tenant-admin`.
- The permission cache lives in Redis, not in the database, so a migration cannot bump it (`code/backend/shared/src/main/java/com/infinevo/shared/authz/PermissionCache.java:64`). A change made by this script is seen within 10 minutes. An admin who is signed in during the deploy keeps payroll screens for up to 10 minutes.

## 7. Standing rules

Creates no table. `Money` types not touched. No cross-module reference. Expand only: one new column, no column dropped.

## 8. Gaps overlapped

None in `legacy/docs/GAP_INVENTORY.md`.

## 9. Verification

```
cd code/backend && mvn -pl migration test
```
Expected: the migration applies, and new assertions pass
- a new tenant's `tenant-admin` holds no `is_money` code and still holds `core.role.manage`, `core.user.manage`, `core.org.manage`
- an existing tenant's admin holds no money code, and the tenant has its seven seeded roles and no other
- `INSERT INTO core.role_action` of `payroll.salary.read` for `tenant-admin` leaves no row and raises no error
- `core.resolve_impersonation` for a bootstrap session returns `payroll.salary.read`

```
cd code/backend && mvn -pl core -am test -Dtest='HelpArticlesMatchTheMenuTest,NavigationServiceTest'
```
Expected: green; a user with only `tenant-admin` gets no payroll menu item.

## 10. AI helper

No new screen. Role guide `roles/tenant-admin.md` is updated as above. The helper works on the caller's own permissions, so a tenant admin's helper stops answering salary and pay run questions with no code change. No new tool, no action.
