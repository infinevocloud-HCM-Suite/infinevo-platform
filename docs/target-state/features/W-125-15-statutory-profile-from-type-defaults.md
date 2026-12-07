# Feature: New statutory profiles start from the employment type's defaults

| Field | Value |
|---|---|
| **Feature ID** | W-125.15 |
| **Owner** | |
| **Apps touched** | payroll backend (statutory profile), frontend (statutory profile and salary setup drawers), help article |
| **Status** | Not needed — founder, 2026-12-06. Do not build |
| **Approved by** | Founder, in chat 2026-12-05 |
| **Depends on** | W-125.14 (statutory defaults per employment type, core) |
| **Build order** | W-125 is new (founder, 2026-12-05) and is not in `docs/target-state/09-build-order.md` |

## Founder decisions (2026-12-05)

| Question | Decision |
|---|---|
| Defaults | Each employment type carries statutory defaults (PF, ESI, PT, LWF) on the type screen (W-125.14) |
| Use | Payroll uses them when an employee's statutory profile is created; HR can override any tick |
| Gratuity by type (2026-12-05) | **Not now.** The type holds no gratuity rule (W-125.14) and the gratuity calculation stays as it is; no W-125.16 |

## 1. Problem

A new employee has no statutory profile row. The server then answers an empty profile with every eligibility off and TDS on (`code/backend/payroll/src/main/java/com/infinevo/payroll/salary/EmployeeStatutoryProfileServiceImpl.java:58-68`), and the drawers start from the same empty profile (`code/frontend/src/payroll/salary/statutoryProfileForm.js:23-35`). HR ticks PF, EPS, PT and ESI by hand for every joiner, and an untouched profile means no PF. The pay run uses the same answer (`statutory/payrun/StatutoryLineContributor.java:145-147`).

## 2. Scope

**In scope**

| # | What |
|---|---|
| 1 | **On employee create**: payroll listens to `EmployeeCreatedEvent` (`code/backend/core/src/main/java/com/infinevo/core/employee/EmployeeCreatedEvent.java:21`) after commit and writes the profile from the type's defaults, actor `system`. Covers the Add Employee form (`EmployeeController.java:92`) and the AI create action (`core/ai/action/EmployeeCreateExecutor.java:179`). **The import does not publish the event**: it calls `create(request, false)` (`core/employeeimport/EmployeeImportServiceImpl.java:349`) and the event is sent only when onboarding starts (`EmployeeServiceImpl.java:153-156`). Imported employees get row 3 instead |
| 2 | **Mapping**: PF default → `eligibleForPf` and `eligibleForEps`; ESI → `eligibleForEsi`; PT → `eligibleForPt`; LWF → `eligibleForLwf`. `contributesEpsOnHigherWages` and `director` stay off; `tdsApplicable` stays on (`V190__tds_switches.sql:31-32`) |
| 3 | **An existing employee with no row** (created before this ticket): `GET .../statutory-profile` returns the type's defaults with `saved: false` and `defaultsFrom: "<type name>"`. Nothing is written until HR saves. The pay run keeps reading through `get()`, which keeps today's answer, so no existing employee's pay changes |
| 4 | **HR overrides**: `PUT` is unchanged (`EmployeeStatutoryProfileServiceImpl.java:70-105`): HR's ticks win. A later change of the type's defaults does not touch saved profiles |
| 5 | **Drawers** (`StatutoryProfileDrawer.jsx`, `SalarySetupDrawer.jsx:440-455`) show "Pre-filled from Permanent's defaults. Save to apply." when `saved` is false |
| 6 | **One writer for the defaults**: `StatutoryDefaultsApplier.apply(employeeId)`, and `apply(employeeId, typeId)` so W-125.13 can call it on a conversion with the event's `toTypeId` (a planned conversion has not flipped the stored type yet, W-125.12) |

The listener runs after commit in its own transaction and never blocks the create: on failure it logs, and the profile falls back to row 3. There is no gratuity default (founder, 2026-12-05).

**Out of scope**: gratuity eligibility by type (not now, founder 2026-12-05; the gratuity calculation, `payroll/gratuity/GratuityServiceImpl.java:76,100`, keeps its rule); re-applying defaults when HR changes an employee's type; bulk "apply defaults" to existing employees.

## 3. What payroll needs from core (W-125.14)

| Item | Shape |
|---|---|
| Read port | `Optional<StatutoryDefaults> defaultsFor(UUID tenantId, UUID employeeId)` → `pf`, `esi`, `pt`, `lwf` booleans and the type name, no gratuity field. Empty when the employee has no type: payroll then keeps today's empty profile |
| Read port | `StatutoryDefaults defaultsForType(UUID tenantId, UUID typeId)`, same fields, for W-125.13's conversion step |

If W-125.14 names it differently, use its name.

## 4. Backend changes

| Module | File | Change |
|---|---|---|
| payroll | `salary/StatutoryDefaultsApplier.java` (new) | Reads the port (by employee, or by the given type), writes a profile only if none exists |
| payroll | `salary/EmployeeCreatedStatutoryListener.java` (new) | `@TransactionalEventListener(AFTER_COMMIT)`, `REQUIRES_NEW`, tenant bound from the event (pattern of `payroll/scheduled/EmployeeTerminatedListener.java:25-46`) |
| payroll | `salary/EmployeeStatutoryProfileService(Impl).java` | `getForForm(employeeId)`: row 3; `get()` unchanged |
| payroll | `salary/EmployeeStatutoryProfileController.java` | `GET` (`:40`) calls `getForForm` |
| payroll | `salary/StatutoryProfileResponse.java` | `saved`, `defaultsFrom` |

## 5. Frontend changes

| Area | Change |
|---|---|
| Employee › Salary tab drawers | `profileFormValues` (`statutoryProfileForm.js:38-55`) unchanged; the two drawers show the row 5 line |

## 6. Database changes

| Migration | Tables | Tenant-aware? | Reversible? |
|---|---|---|---|
| none | none (`payroll.employee_statutory_profile` already has `tenant_id` and its RLS policy, V050) | — | — |

Standing rules: creates no table; no Flyway script; no money; no index; nothing destructive.

## 7. Tests

| Type | Covers |
|---|---|
| Unit `StatutoryDefaultsApplierTest` | Permanent (PF, ESI, PT on) → ticks set, EPS follows PF; type with no defaults → nothing written; existing row → untouched; `apply(employeeId, Permanent's id)` for a Consultant-typed employee → Permanent's ticks |
| Unit `EmployeeStatutoryProfileServiceTest` | `getForForm` with no row → defaults, `saved=false`; `get()` with no row → empty profile as today |
| Integration `StatutoryProfileIT` | Create an employee → profile row with defaults; `PUT` overrides; tenant isolation |
| Frontend `StatutoryProfileDrawer.test.jsx`, `SalarySetupDrawer.test.jsx` | Line shown only when `saved` is false |

## 8. Verification

```
cd code/backend
mvn -pl payroll -am test -Dtest='StatutoryDefaultsApplierTest,EmployeeStatutoryProfileServiceTest,StatutoryProfileControllerTest,StatutoryProfileIT' -Dsurefire.failIfNoSpecifiedTests=false
  → Tests run: …, Failures: 0, Errors: 0 … BUILD SUCCESS
mvn -pl app -am test -Dtest=HelpArticlesMatchTheMenuTest -Dsurefire.failIfNoSpecifiedTests=false
  → BUILD SUCCESS
cd ../frontend
npx vitest run src/payroll/salary/StatutoryProfileDrawer.test.jsx src/payroll/salary/SalarySetupDrawer.test.jsx
  → all passed
```

## 9. AI helper

| Step | What the helper brings |
|---|---|
| Statutory profile | **Help**: one paragraph in `core/src/main/resources/help/articles/assign-salary.md`: new joiners' PF, ESI and PT start from their type; change them on the profile |
| Read / action | None new: the AI create action (W-114.20) creates through core, so the listener covers it; ticking a box is a one-click screen task |

## 10. Risks

| Risk | Mitigation |
|---|---|
| A joiner gets PF the company did not want | Defaults are the company's own (W-125.14); the drawer shows them before the first salary |
| Listener fails silently | Logged with tenant and employee; the drawer still pre-fills (row 3) |
| Imported joiners get no saved profile | They pre-fill on first open (row 3). Covering them too needs core to publish an event on import, which is a core change: open question for W-125.14 |

No GAP_INVENTORY item overlaps.

## 11. Rollback

Revert the code. Profiles written by the listener stay; they are ordinary saved profiles HR can edit.
