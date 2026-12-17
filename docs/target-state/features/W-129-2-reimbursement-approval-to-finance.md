# Feature: Reimbursement approval goes to finance

| Field | Value |
|---|---|
| **Feature ID** | W-129.2 |
| **Owner** | nobody yet |
| **Apps touched** | migration (core) |
| **Status** | Ready |
| **Approved by** | Founder direction in chat 2026-12-17; management brief `.claude/outputs/2026-12-17-tenant-admin-as-it-admin-brief.md` |
| **Depends on** | nothing. Must be on `main` before W-129.3 |
| **Build order** | Not in `docs/target-state/09-build-order.md`. Database lane: `.2` then `.3` |
| **Flyway** | `V317` (`core/`) |
| **Size** | S |

## 1. Problem

A reimbursement claim goes to the `tenant-admin` role for approval. Once the tenant admin is an IT admin (W-129.3) he would be approving amounts he is not meant to see.

- The seeded step: `code/backend/migration/src/main/resources/db/migration/core/V145__timesheet_approval_per_project.sql:51-59`
- Finance already holds `core.approval.decide`: `code/backend/migration/src/main/resources/db/migration/core/V174__finance_approval_actions.sql:3-5`

## 2. Scope

**In scope**
- New tenants: the `REIMBURSEMENT` step is seeded with `"assignee": "finance"`.
- Existing tenants: the definition changes to `finance` only where it is still the untouched seed and the tenant's `finance` role is not archived and has at least one active user.
- Pending `REIMBURSEMENT` steps waiting on the `tenant-admin` role move to the `finance` role in those same tenants.

**Out of scope**
- A tenant that edited its reimbursement approval. It keeps what it set.
- A tenant with no active finance user. It keeps `tenant-admin` and the migration logs its id with `RAISE NOTICE`.
- Any other approval flow.

## 3. Flow

```
employee submits claim --> approval instance --> step for role finance --> every finance user's inbox (W-126.5)
```

## 4. Backend changes

None in Java. The role queue from W-126.5 already delivers a role step to every holder.

## 5. Frontend changes

None.

## 6. Database changes

| Migration | Tables | Tenant-aware? | Reversible? |
|---|---|---|---|
| `V<next>__reimbursement_approval_to_finance.sql` | replace `core.seed_approval_definitions` (the one current copy is V145's, `V145__timesheet_approval_per_project.sql:6-8`); `UPDATE core.approval_definition`; `UPDATE core.approval_step SET assignee_role_id` (`code/backend/migration/src/main/resources/db/migration/core/V315__approval_step_role_queue.sql:4-5`) | yes, existing tables with RLS | data change only; no column dropped |

- [x] No new table.
- [x] Every statement names `core.`.
- [x] The seed function is copied whole from V145 with one word changed, as V145 did to V089.

The trap: match "untouched seed" on the exact `steps` JSON, the way V145 did for timesheets. Do not update a definition by flow type alone.

## 7. Standing rules

Creates no table. No money column. No cross-module reference. No destructive step.

## 8. Gaps overlapped

None in `legacy/docs/GAP_INVENTORY.md`.

## 9. Verification

```
cd code/backend && mvn -pl migration test
```
Expected: the migration applies, and new assertions pass
- a new tenant's `REIMBURSEMENT` definition has `"assignee": "finance"`
- a tenant with the seed definition and one active finance user is changed, and its pending step has the finance role id
- a tenant with an edited definition is unchanged
- a tenant with no active finance user is unchanged

```
cd code/backend && mvn -pl core -am test -Dtest='ApprovalServiceRoleQueueIT'
```
Expected: green, unchanged; the role queue already delivers a role step to every holder.

## 10. AI helper

No new screen. Help article `approval-definitions` changes the reimbursement line from tenant admin to finance. No tool, no action.
