# Feature: Bulk Approvals Inbox

> Spec for Item #2 of the self-service & dashboard enhancement batch (Enhancement #1 in manager's table).
> Follows `docs/target-state/features/TEMPLATE.md` and `.claude/skills/plan-feature/SKILL.md`.

| Field | Value |
|---|---|
| **Feature ID** | `W-120` · `CORE-APPROVAL` |
| **Owner** | krushna |
| **Apps touched** | `code/backend/core` (`approval`), `code/frontend/src/core/approvals` |
| **Related gaps** | Manager enhancement request #1 (`Approvals inbox`: tick several rows, approve or reject all at once with one comment) |
| **Status** | Draft *(pending manager / founder approval before coding — `CONVENTIONS.md` rule 1)* |
| **Approved by** | *(pending)* |
| **Approved on** | — |

---

## Size cap

| Axis | This spec | Limit |
|---|---|---|
| Backend module (`core`, `hrms`, `payroll`, `shared`) | `core` | 1 |
| Flyway migration | none | 1 |
| Externally testable behaviour | Approver ticks multiple eligible pending rows in `/approvals` and approves or rejects them all at once with one comment via `POST /api/v1/approvals/steps/bulk-decide` | 1 |
| Frontend area | `core/approvals` | 1 |

---

## 1. Problem

| # | Today | Evidence |
|---|---|---|
| 1 | `/approvals` (`Inbox.jsx`) renders a `Table` with no row selection (`rowSelection`). Every row has individual **Approve** and **Reject** buttons (`handleOpenDecide(record, decision)`), forcing managers and HR to open `DecideModal` and confirm once per row — painful especially after multi-row leave requests (`W-119`) or high-volume attendance/WFH approvals. | `code/frontend/src/core/approvals/Inbox.jsx:103-109, 191-218, 270-288`, `code/frontend/src/core/approvals/DecideModal.jsx:10-49` |
| 2 | `ApprovalController` only exposes single-step decision (`POST /api/v1/approvals/steps/{stepId}/decide`). | `code/backend/core/src/main/java/com/infinevo/core/approval/ApprovalController.java:84-90` |

---

## 2. Scope

**In scope**

- Add multi-row checkbox selection on `/approvals` (`Inbox.jsx`) for non-money, non-pay-run approval flows (`LEAVE`, `WORK_FROM_HOME`, `REGULARIZATION`, `OVERTIME`, `TIMESHEET`).
- Add a contextual bulk-action toolbar when 1 or more rows are selected (**Approve Selected (N)**, **Reject Selected (N)**, **Clear**) and a single confirmation modal (`BulkDecideModal.jsx`) with one shared comment field.
- Add `POST /api/v1/approvals/steps/bulk-decide` (`core.approval.decide`) in `ApprovalController` / `ApprovalService` to decide all selected steps atomically in one `@Transactional` call and dispatch outcomes after commit.
- Update `approvalSlice.js` / `approvalService.js` so pending badge count and inbox rows refresh cleanly after bulk action.

**Out of scope**

- Bulk-approving `REIMBURSEMENT`, `PROOF_OF_INVESTMENT` (which require per-item `approvedAmount` in `DecideModal.jsx:20-21, 75-95`), or `PAY_RUN` (high-impact financial run review; excluded by policy just like `W-114.18`).
- Bulk reassignment (`POST /api/v1/approvals/{instanceId}/reassign`).
- AI helper bulk approvals (`ApprovalToolProvider.java`).
- HRMS dashboard `ApprovalsCard.jsx` (stays a read-only summary widget linking to `/approvals`).

---

## 3. Decisions

| Point | Choice | Why |
|---|---|---|
| Allowed flow types for bulk | `LEAVE`, `WORK_FROM_HOME`, `REGULARIZATION`, `OVERTIME`, `TIMESHEET`. Disallow `REIMBURSEMENT`, `PROOF_OF_INVESTMENT`, and `PAY_RUN` (checkbox disabled in UI with tooltip; rejected `400` on backend) | `REIMBURSEMENT` and `PROOF_OF_INVESTMENT` require per-request `approvedAmount` (`DecideModal.jsx:20-21, 75-95`); `PAY_RUN` must never be blindly bulk-approved without inspecting run totals (`W-114.18`) |
| Execution semantics | **All-or-nothing** inside a single `@Transactional` method in `ApprovalService.bulkDecide` | Reuses existing `decide(...)` authorization, sequential step-order check, and `OutcomeDispatcher.dispatchAfterCommit(...)` (`OutcomeDispatcher.java:63-79` registers one after-commit callback per instance). If a row was already decided/withdrawn concurrently, transaction rolls back, UI shows the error, and reloads the inbox |
| Maximum batch size | Cap at `50` steps per bulk request (`MAX_BULK_SIZE = 50`) on backend and frontend | Bounds transaction duration and post-commit `OutcomeDispatcher` work |
| Comment rules | Single `comment` (max `1000` chars) applied to every selected step: optional for `APPROVED`, **required** (non-blank) for `REJECTED` | Matches `DecideModal.jsx:98-117` |
| Duplicate `stepIds` | Reject duplicate `stepId` entries or deduplicate? Reject with `400 IllegalArgumentException` (and frontend uses `rowKey="id"` so duplicates cannot come from UI) | Prevents double-processing errors |
| Filter & selection interaction | `preserveSelectedRowKeys: false` (Ant Design `Table`); changing `flowTypeFilter` or `nameFilter` clears/drops hidden rows from selection | Ensures a manager never accidentally approves hidden rows filtered out of view |

---

## 4. Flow

```
[Manager / HR on /approvals (Inbox.jsx)]
   --> Ticks checkboxes on eligible rows (e.g. 3 Leave + 2 WFH rows)
   --> Bulk toolbar appears: "5 selected | Approve Selected (5) | Reject Selected (5)"
   --> Clicks Approve Selected or Reject Selected
   --> BulkDecideModal opens: shows selected count + item preview + 1 Comment box
         (Comment required if Reject; optional if Approve)
   --> Confirms
   --> POST /api/v1/approvals/steps/bulk-decide { stepIds, decision, comment }
         --> ApprovalController.bulkDecideSteps (@RequiresAction("core.approval.decide"))
               --> ApprovalService.bulkDecide (@Transactional):
                     1. Validate batch size (1..50), no duplicates, decision != null,
                        if REJECTED -> comment non-blank, length <= 1000
                     2. Load all steps in tenant; verify all exist, undecided,
                        caller is assignee (or core.approval.manage for unassigned),
                        flowType in ALLOWED_BULK_FLOW_TYPES, sequential order OK
                     3. Call internal decide logic per step (updates step + instance,
                        activates next sequential step if any, registers
                        outcomeDispatcher.dispatchAfterCommit per completed instance)
               --> 200 OK { decidedCount }
   --> Clears selection, updates pending count, shows successMsg, reloads pending table
```

---

## 5. Backend changes

Paths are under `code/backend/core/src/main/java/com/infinevo/core/approval/`.

| Layer | File | Change |
|---|---|---|
| DTO | `ApprovalBulkDecideRequest.java` (new) | Record `(List<UUID> stepIds, ApprovalDecision decision, String comment)` with null checks (`stepIds` non-null, `decision` non-null) |
| DTO | `ApprovalBulkDecideResponse.java` (new) | Record `(int decidedCount, ApprovalDecision decision)` |
| Service | `ApprovalService.java` | Add `ALLOWED_BULK_FLOW_TYPES` (`LEAVE`, `WORK_FROM_HOME`, `REGULARIZATION`, `OVERTIME`, `TIMESHEET`), `MAX_BULK_SIZE = 50`, and `@Transactional public ApprovalBulkDecideResponse bulkDecide(ApprovalBulkDecideRequest request)`. Validate request & every step (tenant match, undecided, assignee/`core.approval.manage` check, flowType allowed, sequential ordering) before applying decisions via shared step-decision helper used by `decide(...)` (`:180-335`) |
| Controller | `ApprovalController.java` | Add `@PostMapping("/api/v1/approvals/steps/bulk-decide")` with `@RequiresAction("core.approval.decide")` returning `ResponseEntity<ApprovalBulkDecideResponse>` |

**API contract**

| Method | Path | Request | Response | Auth |
|---|---|---|---|---|
| `POST` | `/api/v1/approvals/steps/bulk-decide` | `ApprovalBulkDecideRequest` | `200`: `ApprovalBulkDecideResponse` / `400` or `403` or `404`: `ApiErrorResponse` | `core.approval.decide` + `TenantContext.require()` |

Request example:
```json
{
  "stepIds": [
    "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
    "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"
  ],
  "decision": "APPROVED",
  "comment": "Approved for sprint release week"
}
```

Response example (`200 OK`):
```json
{
  "decidedCount": 2,
  "decision": "APPROVED"
}
```

---

## 6. Frontend changes

Paths are under `code/frontend/src/core/approvals/`.

| File | Change |
|---|---|
| `approvalService.js` | Add `async bulkDecide(body)` calling `apiClient.post('/v1/approvals/steps/bulk-decide', body)` |
| `approvalSlice.js` | Add `decrementPendingCountBy(state, action)` reducer (subtracts `Number(action.payload) \|\| 0`, clamped at `0`) alongside existing `decrementPendingCount` |
| `BulkDecideModal.jsx` (new) | Modal taking `{ open, decision, steps, onCancel, onSuccess }`. Displays selected count + compact scrollable list of `{summary} — {subjectEmployeeName}`, single `Comment` `TextArea` (`id="input-bulk-decide-comment"`, required if `REJECTED`, max 1000 chars), calls `approvalService.bulkDecide({ stepIds: steps.map(s => s.id), decision, comment })` |
| `Inbox.jsx` | Add `NON_BULK_FLOW_TYPES = new Set(['REIMBURSEMENT', 'PROOF_OF_INVESTMENT', 'PAY_RUN'])` and `selectedRowKeys` / `selectedSteps` state. Configure `Table` `rowSelection={{ selectedRowKeys, onChange, preserveSelectedRowKeys: false, getCheckboxProps: (record) => ({ disabled: NON_BULK_FLOW_TYPES.has(record.flowType) }) }}` (only when `canDecide`). Render bulk toolbar above `Table` when `selectedRowKeys.length > 0` with `Approve Selected ({n})` (`id="btn-bulk-approve"`), `Reject Selected ({n})` (`id="btn-bulk-reject"`), and `Clear` (`id="btn-bulk-clear"`). Clear selection on filter change, page change, and bulk success; on bulk error reload pending list |

**Routes added**

None. Existing `/approvals` route stays unchanged.

---

## 7. Database changes

> Flyway only. Never `ddl-auto`. See `CONVENTIONS.md` rule 4.

None. Reuses existing `core.approval_instance` (`V090`) and `core.approval_step` (`V091`) unchanged.

**Standing rules impact**

- Creates no table and requires no Flyway migration.
- Preserves `tenant_id` scoping (`TenantContext.require()`) and existing assignee / `core.approval.manage` authorization checks (`ApprovalService.java:193-211`).
- Handles `OutcomeDispatcher.dispatchAfterCommit(...)` per decided instance; no module boundary crossed (`core` dispatches to registered `ApprovalOutcomeHandler` beans after commit, identical to single `decide`).

---

## 8. Tests

| Type | File | Covers |
|---|---|---|
| Unit (BE) | `code/backend/core/src/test/java/com/infinevo/core/approval/ApprovalBulkDecideTest.java` (new) | (1) Bulk approve 3 `LEAVE`/`WFH` steps updates all 3, completes instances, dispatches 3 outcomes; (2) Bulk reject requires non-blank comment (`400` when blank); (3) Rejects `REIMBURSEMENT`, `PROOF_OF_INVESTMENT`, or `PAY_RUN` step with `IllegalArgumentException`; (4) Empty `stepIds`, `> 50` steps, or duplicate `stepIds` rejected; (5) Unauthorized caller (`AccessDeniedException`) or already-decided step rolls back / throws before mutating other steps |
| Integration (BE) | `code/backend/core/src/test/java/com/infinevo/core/approval/ApprovalBulkDecideIT.java` (new, extends `AbstractIntegrationTest`) | Real PostgreSQL + RLS: bulk approve 2 leave requests in one call marks both `LeaveRequest`s `APPROVED` via `OutcomeDispatcher`; mixed valid + already-decided step rolls back completely (`0` steps changed in DB) |
| Unit (FE) | `code/frontend/src/core/approvals/Inbox.test.jsx` | Existing tests pass; `REIMBURSEMENT` / `PAY_RUN` checkbox is disabled while `LEAVE` checkbox is enabled; selecting rows reveals bulk toolbar; clicking `Approve Selected` / `Reject Selected` opens `BulkDecideModal`; rejecting without comment shows validation error; confirming calls `approvalService.bulkDecide` once with selected `stepIds`, `decision`, and `comment`, clears selection, and reloads pending list |

---

## 9. Verification

```bash
# Backend unit & integration tests (core)
mvn -f infinevo-platform/code/backend/pom.xml -pl core test -Dtest=Approval*Test
mvn -f infinevo-platform/code/backend/pom.xml -pl core verify -Dit.test=ApprovalBulkDecideIT

# Frontend tests, lint, and build
cd infinevo-platform/code/frontend
npx vitest run src/core/approvals/Inbox.test.jsx src/core/approvals/approvalSlice.test.js src/core/approvals/approvalService.test.js
npm run lint
npm run build
```

| Check | Expected | Result |
|---|---|---|
| `/approvals` — tick 3 `LEAVE` rows, click **Approve Selected (3)** | Modal opens, optional comment, all 3 approved on confirm, badge count drops by 3 | *(pending)* |
| `/approvals` — tick 2 `WFH` rows, click **Reject Selected (2)** without comment | Modal blocks submit until comment is entered; once entered, both rejected with that comment | *(pending)* |
| `/approvals` — `REIMBURSEMENT` / `PAY_RUN` row | Checkbox is disabled; individual Approve/Reject buttons still work | *(pending)* |

---

## 10. Risks

| Risk | Likelihood | Mitigation |
|---|---|---|
| Concurrent withdrawal or delegate decision on 1 of N selected steps right before manager clicks Confirm | Medium | Atomic `@Transactional` rollback returns a clear error naming the step; `Inbox.jsx` calls `loadPending()` on error so stale rows vanish immediately |
| Sequential multi-stage workflow (e.g. 2-stage WFH `V186`) where manager holds Stage 1 | Low | `bulkDecide` delegates to the exact sequential-next-step logic in `ApprovalService.decide` (`:269-320`), so Stage 1 advances to Stage 2 rather than prematurely approving the request |

---

## 11. Rollback

Revert the feature commit(s). No database migrations or schema changes exist; single-step `POST /api/v1/approvals/steps/{stepId}/decide` and `DecideModal.jsx` remain untouched.
