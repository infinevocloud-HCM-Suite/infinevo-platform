# Feature: Role approval steps go to every holder of the role

| Field | Value |
|---|---|
| **Feature ID** | W-126.5 |
| **Owner** | krushna |
| **Apps touched** | core backend (`approval`), migration (core), frontend (`src/core/approvals` inbox) |
| **Status** | Ready |
| **Approved by** | Founder, in chat 2026-12-10 |
| **Depends on** | W-126.1 |
| **Build order** | New (founder 2026-12-10) |
| **Flyway** | `V311` (core) |
| **Size** | M |

## 1. Problem

An approval step of kind `ROLE` is given to the first active employee holding the role (`code/backend/core/src/main/java/com/infinevo/core/approval/CoreApproverResolver.java:94-100`). `core.approval_step` stores one `assignee_employee_id` (`ApprovalStep.java:57-58`, `V091__approval_step.sql`). A "Senior HR" step with three holders always lands on one person; if they are away it waits.

## 2. Scope

**In scope**
- `core.approval_step.assignee_role_id UUID NULL` with FK `(tenant_id, assignee_role_id)` to `core.role (tenant_id, id)`. A `ROLE` step sets it and leaves `assignee_employee_id` null until decided.
- Inbox query: pending steps where `assignee_employee_id = me` OR `assignee_role_id IN (my roles)`. Index `(tenant_id, assignee_role_id, decision)`.
- Decide: the first holder to approve or reject sets `assignee_employee_id` to themselves under the existing row lock; a second decision gets `409 ALREADY_DECIDED`. History shows "decided by X on behalf of role Y".
- Self-approval guard: the requester is excluded even if they hold the role.
- Escalation and delegation (existing) apply to the role queue only after a holder has claimed it; until then the 3-day escalation goes to the role's queue plus the requester's manager, as today for a single assignee.
- Existing pending `ROLE` steps keep their single assignee; nothing is rewritten.

**Out of scope**
- Amount thresholds on steps (step 6 of the proposal, not in W-126).

## 3. Flow

```
request --> ApprovalService.start --> CoreApproverResolver (ROLE -> role id) --> approval_step(assignee_role_id)
holder  --> /approvals inbox --> GET /api/v1/approvals/inbox (me OR my roles) --> POST /{stepId}/decide (claims, decides)
```

## 4. Backend changes

| Layer | File | Change |
|---|---|---|
| Resolver | `core/approval/CoreApproverResolver.java` | `ROLE` returns a `Resolved.role(roleId)`; `ApproverResolver` result type gains the role case |
| Entity | `core/approval/ApprovalStep.java` | `assigneeRoleId` |
| Repository | `ApprovalStepRepository` | inbox query by employee or role set |
| Service | `core/approval/ApprovalService.java` | claim-on-decide, self-approval guard, 409 |
| DTO | `ApprovalHistoryResponse`, inbox response | `assigneeRoleName`, `decidedOnBehalfOfRole` |
| Delegation | `core/approval/DelegationService` | unchanged for employee steps; role steps skipped until claimed |

**API contract**

| Method | Path | Change | Auth |
|---|---|---|---|
| GET | `/api/v1/approvals/inbox` | includes role-queue steps for the caller's roles | `core.approval.decide` |
| POST | `/api/v1/approvals/steps/{id}/decide` | 409 `ALREADY_DECIDED` when another holder decided first | `core.approval.decide` |

## 5. Frontend changes

| File | Change |
|---|---|
| `src/core/approvals/Inbox*.jsx` | "For role: Senior HR" tag on queue items; 409 shown as "Already decided by a colleague", row refreshes |
| `src/core/approvals/History*.jsx` | "on behalf of role" line |

## 6. Database changes

| Migration | Tables | Tenant-aware? | Reversible? |
|---|---|---|---|
| `V311__approval_step_role_queue.sql` | `core.approval_step` add `assignee_role_id UUID NULL`, FK `(tenant_id, assignee_role_id) REFERENCES core.role(tenant_id, id)`, index `idx_approval_step_role_pending (tenant_id, assignee_role_id, decision)`; CHECK that a pending step has one of the two assignees | yes, existing RLS | expand only |

- [x] No new table. `approvedAmount` stays `BigDecimal`.

## 7. Standing rules

Creates no table. Composite FK keeps the role in the same tenant. Index tenant-leading. No cross-module reference: payroll and hrms call the approval engine through the existing core ports.

## 8. Gaps overlapped

None.

## 9. Verification

```
cd code/backend && mvn -pl core test -Dtest='CoreApproverResolverTest,ApprovalServiceRoleQueueIT,ApprovalInboxIT'
```
Expected: green, with
- a `ROLE` step for `senior-hr` with three holders appears in all three inboxes
- holder A approves: step decided by A, B and C no longer see it, B's decide returns 409
- the requester holding `senior-hr` does not see their own request
- a step created before V311 with `assignee_employee_id` set behaves as before

```
cd code/frontend && npm test -- approvals
```
Expected: green.

## 10. AI helper

`W-114.18` approvals tool lists the caller's inbox through the same query, so role-queue items appear with no change to the tool's rules; the Confirm card's re-check gets the 409 and says "already decided". No new screen, no help article change beyond one line in `approvals-inbox`.
