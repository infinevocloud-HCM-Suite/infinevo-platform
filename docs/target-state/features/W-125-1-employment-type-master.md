# Feature: Employment type master, default type and nature

| Field | Value |
|---|---|
| **Feature ID** | W-125.1 |
| **Owner** | |
| **Apps touched** | core backend (`org`, `employee`, `ai/action`), migration (core), frontend (`src/core/org`, `src/core/employee`) |
| **Status** | Ready |
| **Approved by** | Founder, in chat 2026-12-05 |
| **Depends on** | nothing |
| **Build order** | Not in `docs/target-state/09-build-order.md`; W-125 is new (founder, 2026-12-05) |
| **Flyway** | `V304` (core) |
| **Size** | M |

## Founder decisions (2026-12-05)

| Question | Decision |
|---|---|
| Where types live | A per-company list on **Organisation → Employment types** (`/org/employment-types`), next to Departments, Designations and Work locations, copying the designation master |
| Starting list | Every company gets today's six (`PERMANENT`, `CONTRACT`, `PART_TIME`, `INTERN`, `PROBATION`, `CONSULTANT`) plus `FIXED_TERM` and `APPRENTICE`. Existing employees keep their type |
| Changes HR can make | Add and rename. A type in use can be made inactive, not deleted |
| Nature | Each type has a system nature from a fixed set: `EMPLOYEE`, `APPRENTICE`, `NON_EMPLOYEE`, `NON_EXEC_DIRECTOR`. `CONSULTANT` seeds as `NON_EMPLOYEE`, `APPRENTICE` as `APPRENTICE`, all others `EMPLOYEE`. `CONTRACT` stays `EMPLOYEE`; a company may switch it |
| Default | One default type per company, `PERMANENT` to start. A new employee gets it unless HR picks another. HR can change the default |
| AI helper | Every spec has an AI helper section (W-114.8 pattern) |

## 1. Problem

Employment type is a fixed Java enum of six values (`code/backend/core/src/main/java/com/infinevo/core/employee/detail/EmploymentType.java:22-29`), stored as text on `core.employee_employment.employment_type` (`EmployeeEmployment.java:83-84`) and pinned by a database CHECK (`code/backend/migration/src/main/resources/db/migration/core/V154__employee_profile_columns.sql:32-34`). The frontend holds a copy of the list (`code/frontend/src/core/employee/sectionFields.js:17-25`), and so does the AI create tool (`code/backend/core/src/main/java/com/infinevo/core/ai/action/EmployeeActionToolProvider.java:155-158,324-331`). A company cannot add Fixed-term or Apprentice, cannot say which types are not employees, and nothing in payroll or leave can branch on the type (leave refuses it: `LeavePolicyValidator.java:80-83`).

## 2. Scope

**In scope**

| # | What |
|---|---|
| 1 | `core.employment_type` master: code, name, nature, default flag, active flag, the `OrgMaster` audit columns (`code/backend/core/src/main/java/com/infinevo/core/org/OrgMaster.java:33-74`) |
| 2 | Eight seeded types per company with the natures above; `PERMANENT` is the default. New companies get them from an `AFTER INSERT ON core.tenant` trigger |
| 3 | Rules: one default per company; the default must be active; the default cannot be deactivated or deleted; the code is fixed once created (name, nature and active can change); a type in use cannot be deleted (409, as `AbstractOrgMasterServiceImpl.java:164-182`) |
| 4 | Employee record points at the type by id (`employment_type_id`). The old text column stays and is written alongside (expand step) |
| 5 | New employee without a type gets the company default (Add employee form, AI create, API) |
| 6 | Add employee form and Employment section read the list from the API instead of `EMPLOYMENT_TYPE_OPTIONS` |
| 7 | Core read port for other modules: `EmploymentNatureQuery` (nature of one employee, and of many in one query) so W-125.3 can keep non-employees out of the pay run |
| 8 | AI helper (§AI helper) |

**Out of scope**: leave eligibility by type (W-125.2); pay run exclusion (W-125.3); type change with an effective date (W-125.12); statutory defaults on the type (W-125.14); dropping the old text column (a later contract step, one release after this ships); employee import of the type.

**W-112 hiring mismatch, resolved here.** The unbuilt hiring spec stores `employment_type VARCHAR(32) DEFAULT 'FULL_TIME'` with the list `FULL_TIME, PART_TIME, CONTRACT, INTERN` (`docs/target-state/features/W-112-hiring.md:64,244`). `FULL_TIME` is not a type. When W-112 is built, `hrms.job_opening` takes `employment_type_id UUID REFERENCES core.employment_type(id)`, nullable, filled with the company default when not picked; `FULL_TIME` means `PERMANENT`. This spec does not edit W-112; whoever builds W-112 applies this line (hrms may reference `core`).

## 3. Flow

```
Organisation → Employment types → list (code, name, nature, default, active, in use)
  → New / Edit (name, nature, active) → Save
  → "Make default" on a row → previous default cleared in the same transaction
Add employee → Employment type select (default preselected) → Save
```

## 4. Backend changes

| Module | File | Change |
|---|---|---|
| core | `org/EmploymentType.java` (entity, extends `OrgMaster`) | Adds `nature` (`EmploymentNature` enum, stored as text) and `isDefault`. Replaces the enum of the same name in `employee/detail/`, which is deleted |
| core | `org/EmploymentNature.java` | `EMPLOYEE`, `APPRENTICE`, `NON_EMPLOYEE`, `NON_EXEC_DIRECTOR`, with `paidBySalary()` (true for the first two). Fixed in code; HR picks, never adds |
| core | `org/EmploymentType{Repository,Request,Response,Service,ServiceImpl,Controller}.java` | Same shape as the designation trio (`DesignationController.java:25-66`, `DesignationServiceImpl.java:15-48`) on `/api/v1/employment-types`. `countAssigned` counts `employee_employment` rows. Overrides: code fixed on update; default rules (§2 row 3); `POST /{id}/default` sets the default. Permissions `core.org.manage` (write) and `core.org.read` (list), as designations |
| core | `org/EmploymentNatureQuery.java` (public interface) + impl | `Map<UUID, EmploymentNature> naturesOf(UUID tenantId, Collection<UUID> employeeIds)` — one query per pay run (W-125.3) — and `natureOf(tenantId, employeeId)`. Both return the current nature. Dated reads ("nature on a date") are W-125.12's `EmploymentTypeHistoryQuery`. An employee with no type reads as `EMPLOYEE` (today: everyone is paid) |
| core | `employee/detail/EmployeeEmployment.java` | `@ManyToOne` to `EmploymentType` on `employment_type_id`; keeps writing the code into `employment_type` |
| core | `employee/detail/EmployeeEmploymentRequest.java`, `EmployeeEmploymentResponse.java`, `employee/EmployeeRequest.java` | `employmentTypeId` (UUID) replaces `employmentType`; the response also carries code, name and nature |
| core | `employee/detail/EmployeeEmploymentServiceImpl.java:121` | Checks the id is an active type of this tenant (400 naming the field) |
| core | `employee/EmployeeServiceImpl.java:202-220` | On create, a missing type becomes the company default, so every new employee has an Employment row. The "nothing written when all absent" rule (`:198-207`) no longer holds for the type |
| core | `ai/action/EmployeeActionToolProvider.java:155-158,214-215,324-331` | `employmentType` becomes "by its name, or its code" and is resolved with `resolve` (`:276`), like department (`:230-232`). Not given → default, shown on the card |
| core | `ai/action/EmployeeCreateExecutor.java:49,93,110,138,164` | Payload holds `employmentTypeId`. A pending intent written before deploy that holds a code is read by code |
| core | `ai/action/OrgMasterExecutors.java` | Fourth executor `core.org.employment_type.create` (code, name, nature) on the W-114.28 pattern (`:25-60`) |
| core | `navigation/NavigationCatalogue.java:142-170` | Item `core.org.employment_types`, `/org/employment-types`, `/api/v1/employment-types`, `core.org.manage` |

## 5. Frontend changes

| Area | Change |
|---|---|
| `src/core/org/EmploymentTypes.jsx` + `EmploymentTypeForm.jsx` + `employmentTypeService.js` | List and form on the `WorkLocations.jsx` / `WorkLocationForm.jsx` pattern (`code/frontend/src/core/org/WorkLocations.jsx`), not `MasterTable.jsx` (it holds only code and name, `MasterTable.jsx:26-40`). Columns: code, name, nature, default tag, active, in use. Nature help text says what each nature does |
| `src/core/index.js:143-147` | Routes `/org/employment-types`, `/new`, `/:id/edit` |
| `src/core/employee/sectionFields.js:17-25,293-296`, `EmployeeCreate.jsx:34,80,123,380-388` | Select loads active types from the API; Add employee preselects the default. `EMPLOYMENT_TYPE_OPTIONS` deleted |

## 6. Database changes

| Migration | Change | Tenant-aware? | Reversible? |
|---|---|---|---|
| `V304__employment_type_master.sql` | `core.employment_type` (`id`, `tenant_id`, `code VARCHAR(32)`, `name VARCHAR(128)`, `nature VARCHAR(24)` CHECK the four values, `is_default BOOLEAN`, `is_active`, four audit columns) | yes, `tenant_id` + `tenant_isolation` RLS (`V012__designation.sql:28-39`) | drop table |
| same | Indexes: unique `(tenant_id, code)`; `(tenant_id, is_active)`; unique partial `(tenant_id) WHERE is_default` | — | drop |
| same | `core.seed_employment_types(tenant)` + `AFTER INSERT ON core.tenant` trigger + backfill for every tenant (`V089__approval_definition.sql:34,167-187` pattern); skips the platform tenant (`V302__letter_templates.sql:134`) | — | drop function/trigger |
| same | `core.employee_employment.employment_type_id UUID NULL REFERENCES core.employment_type(id)` + index `(tenant_id, employment_type_id)`; backfilled by matching `employment_type` to `code` within the tenant | covered by the table's RLS (`V018`) | column stays nullable |
| same | `DROP CONSTRAINT ck_employee_employment_type` (`V154:32-34`) | — | widening only |

Every statement names its schema (`code/backend/migration/README.md` §Always name the schema). `GRANT SELECT, INSERT, UPDATE, DELETE ON core.employment_type TO app_user`.

## 7. Standing rules

| Rule | This part |
|---|---|
| `tenant_id` + RLS on every new table | `core.employment_type`: yes. No other new table |
| Flyway, schema-qualified | `V304`, core |
| Money | None |
| Index on `tenant_id` + lookups | §6 |
| Expand / contract | Expand only: text column kept and written; CHECK dropped. Contract (drop `employment_type` text) is a later ticket |
| No module references another | All core. W-125.3 (payroll) uses `EmploymentNatureQuery`, a core interface |
| GAP_INVENTORY overlap | None |

## AI helper

| Screen / step | What it gets |
|---|---|
| Organisation → Employment types | Help article `core/src/main/resources/help/articles/employment-types.md` (roles hr, tenant-admin; screen `/org/employment-types`); name `"core.org.employment_types": "Employment types"` in `help/screens.json`; sub-routes `/new` and `/:id/edit` in `help/sub-routes.json`. `HelpArticlesMatchTheMenuTest.java:125` count goes from 60 to 61 (rebase onto whatever count `main` has) |
| Add a type | Action behind Confirm, `core.org.employment_type.create`, the caller's `core.org.manage`; the card shows nature in words |
| Add employee (W-114.20) | Type by name; default filled and shown on the card |

No id goes to the model. No pay run step.

## 8. Verification

```bash
cd code/backend
./mvnw -pl core -am verify    # EmploymentTypeServiceTest, EmploymentTypeRlsIT, EmploymentTypeMigrationIT, EmployeeServiceImplTest, EmployeeDetailServiceTest, EmployeeActionToolProviderTest, OrgMasterActionToolProviderTest, NavigationServiceTest
./mvnw -pl app -am verify     # HelpArticlesMatchTheMenuTest
cd ../frontend
npm test -- src/core/org/EmploymentTypes.test.jsx src/core/org/EmploymentTypeForm.test.jsx src/core/employee/EmployeeCreate.test.jsx src/core/employee/tabs/SectionTab.test.jsx
npm run lint
```

| # | Check | Expected |
|---|---|---|
| 1 | `EmploymentTypeMigrationIT` | Each tenant has 8 types; `CONSULTANT` is `NON_EMPLOYEE`, `APPRENTICE` is `APPRENTICE`, rest `EMPLOYEE`; one default, `PERMANENT`; every existing row with a text type has the matching `employment_type_id`; a new tenant gets the 8 |
| 2 | `EmploymentTypeServiceTest` | Second default refused by service and by index; default cannot be deactivated or deleted; code change refused; delete of a used type is 409 |
| 3 | `EmploymentTypeRlsIT` | Tenant A cannot read or assign tenant B's type |
| 4 | `EmployeeServiceImplTest` | Create without a type stores the default; create with another tenant's id is 400 |
| 5 | `EmployeeActionToolProviderTest` | "Fixed term" resolves by name; no type → default on the card; old code payload still confirms |
| 6 | `HelpArticlesMatchTheMenuTest` | Green with 61 articles |
| 7 | Frontend tests | Add employee preselects Permanent; the list shows nature and default |

## 9. Risks

| Risk | Mitigation |
|---|---|
| Old release reads a new HR-added code into the deleted enum during the rollout window | Only the new release can create a type; old pods drain before HR uses the screen |
| Every new employee now gets an Employment row | Intended: the default is a real value. Tests that expect 404 on a fresh employee change |
| Seeded codes renamed by HR before W-125.14 seeds by code | Code is fixed after create; W-125.14 seeds by code and falls back to nature |
| HR changes the nature of a type in use (e.g. `CONTRACT` to `NON_EMPLOYEE`) and every holder moves at once, undated | The form shows how many employees hold the type and asks to confirm. Moving one person with a date is W-125.12 |
| W-112 builds with `FULL_TIME` | §2 line above; the W-112 builder reads it |

## 10. Rollback

Revert the code. The text column was written throughout, so the old enum still reads every row that holds one of the six codes. The table, trigger and new column stay (forward-only); a type with a new code reads as unknown in the old code, so rollback is safe only before HR adds a type.
