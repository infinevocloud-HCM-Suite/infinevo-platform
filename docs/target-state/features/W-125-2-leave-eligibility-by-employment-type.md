# Feature: Leave policy eligibility by employment type

| Field | Value |
|---|---|
| **Feature ID** | W-125.2 |
| **Owner** | |
| **Apps touched** | core backend (`leave`), frontend (`src/core/leave`) |
| **Status** | Ready |
| **Approved by** | Founder, in chat 2026-12-05 |
| **Depends on** | W-125.1 (the type master and `employment_type_id`) |
| **Build order** | Not in `docs/target-state/09-build-order.md`; W-125 is new (founder, 2026-12-05) |
| **Flyway** | none |
| **Size** | S |

## Founder decisions (2026-12-05)

| Question | Decision |
|---|---|
| Where types live | Per-company master, W-125.1. Leave limits by it like it limits by department |
| Non-employees | Keep a person record, login and timesheets (so they can still be in or out of a leave policy by type) |
| AI helper | Every spec has an AI helper section |

## 1. Problem

A leave policy can be limited by department, designation, work location or named employees, but not by employment type. The validator refuses it outright: "employment_type dimension is not supported until employment type master exists" (`code/backend/core/src/main/java/com/infinevo/core/leave/LeavePolicyValidator.java:80-83`), and the allowed set leaves it out (`:13-14`). The database already accepts the value (`code/backend/migration/src/main/resources/db/migration/core/V128__leave_policy_eligibility.sql:14`, `V187__leave_policy_eligibility_employee.sql:17-18`), and W-16.1 planned it once a master exists (`docs/target-state/features/W-16-1-leave-types-policy.md:151-157`). W-125.1 creates that master.

## 2. Scope

**In scope**

| # | What |
|---|---|
| 1 | `employment_type` joins the allowed dimensions; the refusal at `LeavePolicyValidator.java:80-83` goes. `value_id` is a `core.employment_type.id` of this tenant, checked to exist (inactive allowed: an old policy may still name it) |
| 2 | `LeaveEligibilityServiceImpl` filters on it with AND, like the other dimensions (`LeaveEligibilityServiceImpl.java:92-123`). An employee with no type fails a policy limited by type, as a missing department does (`:94-97`) |
| 3 | Policy form: an "Employment types (Empty for All)" multi-select beside Work locations (`code/frontend/src/core/leave/PolicyForm.jsx:346`), read back (`:54-63`) and sent (`:119-122`) |

**Out of scope**: changing allocations when an employee's type changes (W-125.12 records the change; a re-run of allocation is HR's step); eligibility by nature instead of type.

## 3. Backend changes

| Module | File | Change |
|---|---|---|
| core | `leave/LeavePolicyValidator.java:13-14,80-87` | Add `employment_type` to `ALLOWED_DIMENSIONS`; delete the refusal; error text lists five dimensions |
| core | `leave/LeaveTypeServiceImpl.java:191,264-265` (validates, then saves eligibility rows) | For `employment_type`, the id must be a type of the current tenant (`EmploymentTypeRepository`, W-125.1); otherwise 400 |
| core | `leave/LeaveEligibilityServiceImpl.java:92-123` | New block: read the employee's `employment_type_id` from `EmployeeEmploymentRepository` (one read, only when the policy has the dimension) and test membership |

## 4. Frontend changes

| Area | Change |
|---|---|
| `src/core/leave/PolicyForm.jsx` | `employmentTypeIds` field; options from `employmentTypeService.list(true)` plus any inactive ids already on the policy |

## 5. Database changes

None. The CHECK already allows `employment_type` (`V187:17-18`); `tenant_id`, RLS and the index `(tenant_id, policy_id)` are unchanged (`V128:18-29`).

## 6. Standing rules

| Rule | This part |
|---|---|
| `tenant_id` + RLS | Creates no table |
| Flyway | No schema change |
| Money | None |
| Index | Existing `idx_leave_policy_eligibility_lookup` serves the read |
| Expand / contract | Widening only |
| No module references another | All core |
| GAP_INVENTORY overlap | None |

## AI helper

| Screen / step | What it gets |
|---|---|
| Leave types → policy | The existing `leave-types.md` article (`core/src/main/resources/help/articles/leave-types.md`) gains one step: "To limit a policy to some employment types, pick them under Employment types." No new article, so the count in `HelpArticlesMatchTheMenuTest.java:125` is unchanged |
| Read / action | None: there is no AI action for leave policies today, and this adds a field, not a screen |

## 7. Verification

```bash
cd code/backend
./mvnw -pl core -am verify    # LeavePolicyValidationTest, LeaveEligibilityServiceTest, LeavePolicyEligibilityIT
./mvnw -pl app -am verify     # HelpArticlesMatchTheMenuTest
cd ../frontend
npm test -- src/core/leave/PolicyForm.test.jsx
npm run lint
```

| # | Check | Expected |
|---|---|---|
| 1 | `LeavePolicyValidationTest` | `employmentTypeDimensionIsRefused` (`LeavePolicyValidationTest.java:195-222`) is replaced by one that accepts it; a blank or repeated row is still refused |
| 2 | `LeaveEligibilityServiceTest` | Policy limited to `INTERN`: intern eligible, permanent not, no-type not; combined with department is AND |
| 3 | `LeavePolicyEligibilityIT` (`:174` already lists the dimension) | Saving another tenant's type id is 400; round trip returns the row |
| 4 | `PolicyForm.test.jsx` | Picking two types sends two `employment_type` rows; editing shows them |

## 8. Risks

| Risk | Mitigation |
|---|---|
| Employees with no type lose a type-limited leave | Same rule as department; W-125.1 gives every new employee the default. HR sets the type on older rows |
| Type changes mid-year | Eligibility is checked at evaluation date, as today; balances already allocated stay |

## 9. Rollback

Revert the code. Rows with `employment_type` stay valid under the CHECK; the old validator refuses only new saves of that dimension and the old eligibility code ignores it (the policy then applies to everyone it otherwise matches).
