# Feature: Statutory defaults per employment type

| Field | Value |
|---|---|
| **Feature ID** | W-125.14 |
| **Owner** | |
| **Apps touched** | core backend (`org`), migration (core), frontend (`src/core/org`) |
| **Status** | Not needed — founder, 2026-12-06. Do not build |
| **Approved by** | Founder, in chat 2026-12-05 |
| **Depends on** | W-125.1 (the type master and its screen). W-125.15 (payroll uses the defaults) depends on this |
| **Build order** | Not in `docs/target-state/09-build-order.md`; W-125 is new (founder, 2026-12-05) |
| **Flyway** | `V311` (core) |
| **Size** | S |

## Founder decisions (2026-12-05)

| Question | Decision |
|---|---|
| Where the defaults live | On the employment type screen (Organisation → Employment types), one set per type |
| What they cover | PF, ESI, PT and LWF. The gratuity rule first listed here was dropped on 2026-12-05 (row below) |
| Who wins | They are defaults: payroll copies them into a new employee's statutory profile and HR can override per employee (W-125.15) |
| Non-employees | Natures `NON_EMPLOYEE` and `NON_EXEC_DIRECTOR` are outside the salary pay run, so their defaults are all off |
| AI helper | Every spec has an AI helper section |
| Gratuity by type, e.g. 1 year for fixed-term (2026-12-05) | **Not now.** No W-125.16. The gratuity calculation stays as it is, and the type holds no gratuity field |

## 1. Problem

A new employee's statutory profile starts with PF, PT, LWF and ESI all off (`code/backend/payroll/src/main/java/com/infinevo/payroll/salary/EmployeeStatutoryProfile.java:43-53`), whatever kind of employee they are, and HR ticks each one by hand. The labour codes (in force 21 Nov 2025) put registered apprentices outside PF and ESI (`.claude/outputs/research_notes/TDS for consultants and contractors/worker_classification.md:55-56,80,87-97`). The type master from W-125.1 has nowhere to hold this.

## 2. Scope

**In scope**

| # | What |
|---|---|
| 1 | Four yes/no fields on each employment type: `pf_default`, `esi_default`, `pt_default`, `lwf_default` |
| 2 | Seeded values (table below) for the eight types of every company, and for new companies through W-125.1's seed function |
| 3 | A new type HR adds starts from its nature: `EMPLOYEE` = all on; `APPRENTICE` and the two non-employee natures = all off |
| 4 | Rule: a non-employee nature cannot have any default on (400). Changing a type's nature to non-employee clears them |
| 5 | A "Statutory defaults" block on the type form, with one line saying these apply to new employees and HR can change them per employee |
| 6 | Core read port for payroll (the shape W-125.15 uses): `StatutoryDefaultsQuery.defaultsFor(UUID tenantId, UUID employeeId)` returning `Optional<StatutoryDefaults>` (`typeName`, `pf`, `esi`, `pt`, `lwf`), empty when the employee has no type; and `defaultsForType(UUID tenantId, UUID typeId)` for a given type, which W-125.13 uses with the conversion event's `toTypeId` because a planned (future-dated) conversion has not flipped the employee's stored type yet (W-125.12). **LWF is included**: the profile has the flag (`EmployeeStatutoryProfile.java:49-50`), so W-125.15 should copy it like PF, ESI and PT |

**Seeded values**

| Code | PF | ESI | PT | LWF |
|---|---|---|---|---|
| `PERMANENT`, `PROBATION`, `PART_TIME`, `CONTRACT`, `FIXED_TERM` | on | on | on | on |
| `INTERN` | off | off | on | off (open question 1) |
| `APPRENTICE` | off | off | off | off |
| `CONSULTANT` | off | off | off | off |

A seeded type whose code HR could not change (W-125.1 fixes the code) is matched by code; anything else takes its nature's values.

**Imported joiners.** Employee import does not publish `EmployeeCreatedEvent`: it creates with `create(request, false)` (`code/backend/core/src/main/java/com/infinevo/core/employeeimport/EmployeeImportServiceImpl.java:349`) and the event goes out only when onboarding starts (`EmployeeServiceImpl.java:153-156`). Core will **not** start publishing it on import in this part: onboarding also listens to that event (`code/backend/core/src/main/java/com/infinevo/core/onboarding/OnboardingServiceImpl.java:186`), so publishing it would give every imported row an onboarding checklist. Imported joiners get their defaults through W-125.15's pre-fill on first open. If the founder wants them saved at import, that is a later core part with its own event (e.g. `EmployeesImportedEvent`), open question 2.

**Out of scope**: payroll copying the defaults into the profile (W-125.15); gratuity by type: no gratuity field, and the gratuity calculation stays as it is (`code/backend/payroll/src/main/java/com/infinevo/payroll/gratuity/GratuityCalculator.java:19-20,92`: five years, or four years and 240 days, for everyone; founder, 2026-12-05); EPS (follows PF in payroll today); wage ceilings; an apprentice "registered on the portal" flag.

## 3. Backend changes

| Module | File | Change |
|---|---|---|
| core | `org/EmploymentType.java` (W-125.1) | Four fields |
| core | `org/EmploymentTypeRequest.java`, `EmploymentTypeResponse.java` | Carry the four fields; absent on create → nature's values |
| core | `org/EmploymentTypeServiceImpl.java` | Rule 4 in `validateExtra` / `applyExtra` (`AbstractOrgMasterServiceImpl.java:73-80`); implements `StatutoryDefaultsQuery` |
| core | `org/StatutoryDefaults.java` (public record) | `typeName, pf, esi, pt, lwf`; interface `org/StatutoryDefaultsQuery.java` beside it |

## 4. Frontend changes

| Area | Change |
|---|---|
| `src/core/org/EmploymentTypeForm.jsx` (W-125.1) | Four switches, disabled with a note when the nature is non-employee |
| `src/core/org/EmploymentTypes.jsx` | Compact column "PF · ESI · PT · LWF" |

## 5. Database changes

| Migration | Change | Tenant-aware? | Reversible? |
|---|---|---|---|
| `V311__employment_type_statutory_defaults.sql` | `ALTER TABLE core.employment_type ADD COLUMN pf_default BOOLEAN NOT NULL DEFAULT false`, same for `esi_default`, `pt_default`, `lwf_default`; no gratuity column | existing table, `tenant_id` + RLS from `V304` | columns stay (forward-only) |
| same | `UPDATE core.employment_type` to the seeded values (by code, then by nature) for every tenant | — | — |
| same | `CREATE OR REPLACE FUNCTION core.seed_employment_types` (W-125.1's function) so new tenants get the values | — | — |

No new table; no new index (lookups are by type id).

## 6. Standing rules

| Rule | This part |
|---|---|
| `tenant_id` + RLS | Creates no table; the columns sit on `core.employment_type`, which has both |
| Flyway, schema-qualified | `V311`, core |
| Money | None |
| Index | None needed |
| Expand / contract | Add columns with defaults; backfill in the same script |
| No module references another | Core holds the data; payroll reads it through `StatutoryDefaultsQuery` (W-125.15). The flags are plain yes/no, no payroll class in core |
| GAP_INVENTORY overlap | None |

## AI helper

| Screen / step | What it gets |
|---|---|
| Employment types form | The `employment-types.md` article (W-125.1) gains "Statutory defaults" steps. No new article, so the count in `HelpArticlesMatchTheMenuTest.java:125` is unchanged |
| Add a type (W-125.1 action `core.org.employment_type.create`) | The Confirm card lists the defaults the nature gives; the model may pass them, and rule 4 still applies |
| Read | None: the screen shows them |

## 7. Verification

```bash
cd code/backend
./mvnw -pl core -am verify    # EmploymentTypeServiceTest, EmploymentTypeMigrationIT, OrgMasterActionToolProviderTest
./mvnw -pl app -am verify     # HelpArticlesMatchTheMenuTest
cd ../frontend
npm test -- src/core/org/EmploymentTypeForm.test.jsx src/core/org/EmploymentTypes.test.jsx
npm run lint
```

| # | Check | Expected |
|---|---|---|
| 1 | `EmploymentTypeMigrationIT` | After `V311`, every tenant's eight types hold the seeded table above; a new tenant gets the same |
| 2 | `EmploymentTypeServiceTest` | New `EMPLOYEE` type with no defaults given → all on; `NON_EMPLOYEE` with PF on → 400; nature changed to `NON_EMPLOYEE` → all off |
| 3 | same | `defaultsFor` for a fixed-term employee returns all on; for an employee with no type returns empty; `defaultsForType(Permanent)` returns all on whatever the employee's stored type |
| 4 | `EmploymentTypeForm.test.jsx` | Switches disabled for a consultant-nature type; saved values round-trip |

## 8. Risks

| Risk | Mitigation |
|---|---|
| PF switched on by default for new staff changes today's behaviour | Applies only to new profiles (W-125.15); HR overrides per employee |
| Interns' status depends on facts, not the label (`worker_classification.md:94`) | Seed is a default; open question 1 |

## 9. Rollback

Revert the code. The columns stay with their values and are ignored.

## Open questions

| # | Question | Default if not answered |
|---|---|---|
| 1 | Intern defaults: PF and ESI off, PT on? | As seeded above |
| 2 | Should imported employees get a saved statutory profile at import (a new core import event)? | No: W-125.15 pre-fills on first open |
