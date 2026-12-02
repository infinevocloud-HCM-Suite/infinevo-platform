# Feature: Bulk Approvals Inbox

> Spec for Item #2 of the self-service & dashboard enhancement batch (Enhancement #1 in manager's table).
> Follows `docs/target-state/features/TEMPLATE.md` and `.claude/skills/plan-feature/SKILL.md`.

| Field | Value |
|---|---|
| **Feature ID** | `W-120` · `CORE-APPROVAL` |
| **Owner** | krushna |
| **Apps touched** | `code/backend/core` (`approval`), `code/frontend/src/core/approvals` |
| **Related gaps** | Manager enhancement request #1 (`Approvals inbox`: tick several rows, approve or reject all at once with one comment) |
| **Status** | Implemented & verified locally *(unit tests, frontend tests, lint, and build green; `ApprovalBulkDecideIT` compiled, skipped locally without Docker; uncommitted)* |
| **Approved by** | *(pending)* |
| **Approved on** | — |

---

## Review corrections (2026-12-01)

| # | Change |
|---|---|
| 1 | New rule for several ticked steps of the **same request** (a timesheet has one step per project; overtime creates both steps at once) — §3 |
| 2 | The selected steps are locked before they are checked, so a decision made at the same moment elsewhere cannot be overwritten — §3, §5 |
| 3 | One allow-list of five flow types on both sides; the frontend deny-list is dropped — §3, §6 |
| 4 | More than 50 ticked rows: the buttons are disabled with a message — §3, §6 |
| 5 | The success message no longer promises every request has changed status; the after-commit step can fail and is retried — §3, §10 |
| 6 | `decrementPendingCountBy` dropped: nothing reads the count but the inbox, which reloads it — §6 |
| 7 | The reject comment and the 1000 limit are enforced by the server for bulk only, stated as such — §3 |
| 8 | Verification commands run from the repository root — §9 |
| 9 | AI helper section added — §12 |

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
- Add `bulkDecide` to `approvalService.js`. After a bulk action the inbox reloads its rows and its count with the existing `loadPending`; `approvalSlice.js` is not changed.

**Out of scope**

- Bulk-approving `REIMBURSEMENT`, `PROOF_OF_INVESTMENT` (which require per-item `approvedAmount` in `DecideModal.jsx:20-21, 75-95`), or `PAY_RUN` (high-impact financial run review; excluded by policy just like `W-114.18`).
- Bulk reassignment (`POST /api/v1/approvals/{instanceId}/reassign`).
- AI helper bulk approvals (`ApprovalToolProvider.java`).
- HRMS dashboard `ApprovalsCard.jsx` (stays a read-only summary widget linking to `/approvals`).

---

## 3. Decisions

| Point | Choice | Why |
|---|---|---|
| Allowed flow types for bulk | One allow-list on both sides: `LEAVE`, `WORK_FROM_HOME`, `REGULARIZATION`, `OVERTIME`, `TIMESHEET`. Anything else — `REIMBURSEMENT`, `PROOF_OF_INVESTMENT`, `PAY_RUN`, a row with no flow type (`ApprovalStepResponse.java:70`), or a type added to `ApprovalFlowType` later — has its checkbox disabled with a tooltip and is refused `400` by the server. The same five the AI helper may decide (`ApprovalItemReader.java:27-32`) | `REIMBURSEMENT` and `PROOF_OF_INVESTMENT` require per-request `approvedAmount` (`DecideModal.jsx:20-21, 75-95`); `PAY_RUN` must never be blindly bulk-approved without inspecting run totals (`W-114.18`) |
| Execution semantics | **All-or-nothing** inside a single `@Transactional` method in `ApprovalService.bulkDecide` | Reuses existing `decide(...)` authorization, sequential step-order check, and `OutcomeDispatcher.dispatchAfterCommit(...)` (`OutcomeDispatcher.java:63-79` registers one after-commit callback per instance). If a row was already decided/withdrawn before the call, the transaction rolls back, the UI shows the error and reloads the inbox |
| Locking | `bulkDecide` first loads every selected step with a row lock (`SELECT … FOR UPDATE`, ordered by id), then checks them | `decide` reads a step with no lock and neither entity has a version column (`ApprovalService.java:185-191, 244-247`), so two decisions at the same moment both pass the "not decided" check and the last write wins. One call holding up to 50 steps makes that window wide. The lock makes the second caller wait and then fail cleanly. Single `decide` is not changed by this ticket |
| Several selected steps of one request | Steps are grouped by approval instance before anything is decided. **Approve:** each selected step of the instance is decided in step order. **Reject:** only the first selected step of the instance is decided, with the comment; `decide` then closes the instance and marks its other open steps rejected, as it does today (`ApprovalService.java:249-265`). The other selected steps of that instance are not decided a second time. They count in `decidedCount` | A manager of several projects holds several steps of one timesheet (`V145__timesheet_approval_per_project.sql:38-42`), and overtime creates both steps at once (`ApprovalService.java:114-118, 131-134`). Without this rule a bulk reject fails on the second step with "already decided" and rolls back everything |
| What "done" means | `200` means every selected step is decided and committed. The request itself (the leave, the WFH day) changes status in the after-commit handler, which can fail and is retried by the sweep (`OutcomeDispatcher.java:141-163`, `EscalationSweep.java:60`); the leave handler can also turn an approval into a rejection when it now overlaps an approved leave (`LeaveApprovalOutcomeHandler.java:65-87`). Same as single decide. The success message says "N approvals recorded", not "N requests approved" | The screen must not promise what the server has not yet done |
| Maximum batch size | Cap at `50` steps per bulk request (`MAX_BULK_SIZE = 50`) on backend and frontend. With more than 50 ticked the two bulk buttons are disabled and the toolbar reads "Select 50 or fewer" | Bounds transaction duration and post-commit `OutcomeDispatcher` work. With a filter on, the inbox loads up to 100 rows on one page (`Inbox.jsx:84-86`), so select-all can pass 50 |
| Comment rules | Single `comment` (max `1000` chars) applied to every selected step: optional for `APPROVED`, **required** (non-blank) for `REJECTED`. `bulkDecide` enforces both on the server | The same rule `DecideModal.jsx:98-117` applies in the browser. Single `decide` enforces neither on the server today (`ApprovalService.java:244-245`); bulk is stricter on purpose and single decide is left alone |
| Duplicate `stepIds` | Reject duplicate `stepId` entries or deduplicate? Reject with `400 IllegalArgumentException` (and frontend uses `rowKey="id"` so duplicates cannot come from UI) | Prevents double-processing errors |
| Filter & selection interaction | `preserveSelectedRowKeys: false` (Ant Design `Table`); changing `flowTypeFilter` or `nameFilter`, or changing page, clears the selection. Only rows on screen can be ticked | Ensures a manager never accidentally approves hidden rows filtered out of view |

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
                     2. Load all steps in tenant WITH A ROW LOCK (ordered by id); verify
                        all exist, undecided, caller is assignee (or core.approval.manage
                        for unassigned), flowType in ALLOWED_BULK_FLOW_TYPES,
                        sequential order OK
                     3. Group by approval instance. Per instance:
                          APPROVED -> internal decide logic per selected step, in step order
                          REJECTED -> internal decide logic on the first selected step only;
                                      it closes the instance and its other open steps
                        (updates step + instance, activates next sequential step if any,
                        registers outcomeDispatcher.dispatchAfterCommit per completed instance)
               --> 200 OK { decidedCount }
   --> Clears selection, shows "N approvals recorded", reloads pending table and count (loadPending)
```

---

## 5. Backend changes

Paths are under `code/backend/core/src/main/java/com/infinevo/core/approval/`.

| Layer | File | Change |
|---|---|---|
| DTO | `ApprovalBulkDecideRequest.java` (new) | Record `(List<UUID> stepIds, ApprovalDecision decision, String comment)`, no checks in the constructor. `bulkDecide` checks for null and throws `IllegalArgumentException` with a plain message, which the controller already maps to `400 VALIDATION_FAILED` (`ApprovalController.java:92-108`). A check in the constructor would surface as the generic "request body could not be read" (`ApprovalController.java:110-117`) |
| Repository | `ApprovalStepRepository.java` | Add `findAllForUpdate(tenantId, ids)`: `@Lock(PESSIMISTIC_WRITE)`, ordered by id |
| DTO | `ApprovalBulkDecideResponse.java` (new) | Record `(int decidedCount, ApprovalDecision decision)` |
| Service | `ApprovalService.java` | Add `ALLOWED_BULK_FLOW_TYPES` (`LEAVE`, `WORK_FROM_HOME`, `REGULARIZATION`, `OVERTIME`, `TIMESHEET`), `MAX_BULK_SIZE = 50`, and `@Transactional public ApprovalBulkDecideResponse bulkDecide(ApprovalBulkDecideRequest request)`. Load the steps with `findAllForUpdate`; validate request & every step (tenant match, undecided, assignee/`core.approval.manage` check, flowType allowed, sequential ordering); group by instance and apply the rule in §3 through the shared step-decision helper used by `decide(...)` (`:180-335`). `decide` keeps its behaviour |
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
| `BulkDecideModal.jsx` (new) | Modal taking `{ open, decision, steps, onCancel, onSuccess }`. Displays selected count + compact scrollable list of `{summary} — {subjectEmployeeName}`, single `Comment` `TextArea` (`id="input-bulk-decide-comment"`, required if `REJECTED`, max 1000 chars), calls `approvalService.bulkDecide({ stepIds: steps.map(s => s.id), decision, comment })` |
| `Inbox.jsx` | Add `BULK_FLOW_TYPES = new Set(['LEAVE', 'WORK_FROM_HOME', 'REGULARIZATION', 'OVERTIME', 'TIMESHEET'])` and `selectedRowKeys` / `selectedSteps` state. Configure `Table` `rowSelection={{ selectedRowKeys, onChange, preserveSelectedRowKeys: false, getCheckboxProps: (record) => ({ disabled: !BULK_FLOW_TYPES.has(record.flowType) }) }}` (only when `canDecide`). Both bulk buttons are disabled, with the text "Select 50 or fewer", while more than 50 rows are ticked. Render bulk toolbar above `Table` when `selectedRowKeys.length > 0` with `Approve Selected ({n})` (`id="btn-bulk-approve"`), `Reject Selected ({n})` (`id="btn-bulk-reject"`), and `Clear` (`id="btn-bulk-clear"`). Clear selection on filter change, page change, and bulk success; after success or error call the existing `loadPending`, which also resets the count |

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
| Unit (BE) | `code/backend/core/src/test/java/com/infinevo/core/approval/ApprovalBulkDecideTest.java` (new) | (1) Bulk approve 3 `LEAVE`/`WFH` steps updates all 3, completes instances, dispatches 3 outcomes; (2) Bulk reject requires non-blank comment (`400` when blank); (3) Rejects `REIMBURSEMENT`, `PROOF_OF_INVESTMENT`, or `PAY_RUN` step with `IllegalArgumentException`; (4) Empty `stepIds`, `> 50` steps, or duplicate `stepIds` rejected; (5) Unauthorized caller (`AccessDeniedException`) or already-decided step rolls back / throws before mutating other steps; (6) two steps of one timesheet: approve decides both, reject decides the first and leaves the second closed by the instance with `decidedCount = 2`; (7) a step with no flow type is refused; (8) a blank comment on reject and a comment over 1000 characters are refused by the service |
| Integration (BE) | `code/backend/core/src/test/java/com/infinevo/core/approval/ApprovalBulkDecideIT.java` (new, extends `AbstractIntegrationTest`) | Real PostgreSQL + RLS: bulk approve 2 leave requests in one call records both steps and, once the after-commit handlers have run, both `LeaveRequest`s are `APPROVED`; mixed valid + already-decided step rolls back completely (`0` steps changed in DB); bulk reject of both overtime steps of one request succeeds |
| Unit (FE) | `code/frontend/src/core/approvals/Inbox.test.jsx` | Existing tests pass; `REIMBURSEMENT` / `PAY_RUN` / no-flow-type checkbox is disabled while `LEAVE` checkbox is enabled; 51 ticked rows disable both bulk buttons; selecting rows reveals bulk toolbar; clicking `Approve Selected` / `Reject Selected` opens `BulkDecideModal`; rejecting without comment shows validation error; confirming calls `approvalService.bulkDecide` once with selected `stepIds`, `decision`, and `comment`, clears selection, and reloads pending list |

---

## 9. Verification

```bash
# Backend unit & integration tests (core)
# run from the repository root
mvn -f code/backend/pom.xml -pl core test -Dtest='Approval*Test'
mvn -f code/backend/pom.xml -pl core verify -Dit.test=ApprovalBulkDecideIT

# Frontend tests, lint, and build
cd code/frontend
npx vitest run src/core/approvals
npm run lint
npm run build
```

| Check | Expected | Result |
|---|---|---|
| `/approvals` — tick 3 `LEAVE` rows, click **Approve Selected (3)** | Modal opens, optional comment, "3 approvals recorded" on confirm, the three rows leave the list and the count drops by 3 | *(pending)* |
| `/approvals` — tick 2 `WFH` rows, click **Reject Selected (2)** without comment | Modal blocks submit until comment is entered; once entered, both rejected with that comment | *(pending)* |
| `/approvals` — `REIMBURSEMENT` / `PAY_RUN` row | Checkbox is disabled; individual Approve/Reject buttons still work | *(pending)* |
| `/approvals` — tick two project steps of one timesheet, **Reject Selected (2)** | Succeeds; the timesheet is rejected once, with the comment on the first step | *(pending)* |

---

## 10. Risks

| Risk | Likelihood | Mitigation |
|---|---|---|
| Another decision or a withdrawal on 1 of N selected steps while the manager is looking at the modal | Medium | The steps are locked before they are checked (§3), so a decision committed earlier is seen and the whole call rolls back with a clear error; `Inbox.jsx` calls `loadPending()` on error so stale rows vanish. Two single `decide` calls at the same moment still race as they do today; not changed here |
| An after-commit handler fails for some of the N | Low | Same as single decide: logged, retried by the sweep; the request stays pending until then. The success message speaks of approvals recorded (§3) |
| Sequential multi-stage workflow (e.g. 2-stage WFH `V186`) where manager holds Stage 1 | Low | `bulkDecide` delegates to the exact sequential-next-step logic in `ApprovalService.decide` (`:269-320`), so Stage 1 advances to Stage 2 rather than prematurely approving the request |

---

## 11. Rollback

Revert the feature commit(s). No database migrations or schema changes exist; single-step `POST /api/v1/approvals/steps/{stepId}/decide` and `DecideModal.jsx` remain untouched.

---

## 12. AI helper

| Brings | What |
|---|---|
| Help article | `approve-request.md` in `code/backend/core/src/main/resources/help/articles/` gains a short part: tick rows, approve or reject them together with one comment, which kinds of request cannot be ticked and why |
| Read tool | None |
| Action behind Confirm | None. `core.propose_approval_decision` (`W-114.18`) stays one decision per card; a bulk decision from chat is not offered |

