# Feature: Multi-row Leave Apply

> Spec for Item #1 of the self-service & dashboard enhancement batch.
> Follows `docs/target-state/features/TEMPLATE.md` and `.claude/skills/plan-feature/SKILL.md`.

| Field | Value |
|---|---|
| **Feature ID** | `W-119` · `CORE-LEAVE` |
| **Owner** | krushna |
| **Apps touched** | `code/backend/core` (`leave`), `code/frontend/src/core` (`portal`, `leave`) |
| **Related gaps** | Manager enhancement request #1 (multi-row leave submission) |
| **Status** | Draft — reviewed against the code and corrected 2026-12-01 (see "Review corrections" below). Code exists on `feature/krushna-w119-w123` (`ffa3ff6e`); it is not done until the two gaps listed there are closed |
| **Approved by** | *(pending)* |
| **Approved on** | — |

---

## Review corrections (2026-12-01)

| # | What changed in this spec | What the code on `ffa3ff6e` still owes |
|---|---|---|
| 1 | The running balance is keyed by leave type **and** leave year (§3) | The map is keyed by leave type only |
| 2 | `LeaveRequestBatchIT` is required, not optional (§8) | Not written; only the unit test exists |
| 3 | Overlap between rows is refused for Save Draft too, stated as a deliberate difference (§3) | Nothing; the code already does it |
| 4 | Each row's own `submit` flag is ignored; only the batch flag counts (§3) | Nothing |
| 5 | The per-request day limit stays per row (§3, §10) | Nothing |
| 6 | Problem row 3 reworded: it is a tidy-up, not a defect | Nothing |
| 7 | Verification commands run from the repository root (§9) | Nothing |
| 8 | AI helper section added (§12) | The help article lines |

---

## Size cap

| Axis | This spec | Limit |
|---|---|---|
| Backend module (`core`, `hrms`, `payroll`, `shared`) | `core` | 1 |
| Flyway migration | none | 1 |
| Externally testable behaviour | Employee adds multiple leave rows on `/me/leave/apply` and submits them atomically; each row becomes its own `LeaveRequest`, or nothing is saved and failing rows turn red | 1 |
| Frontend area | `core` (`core/portal/ApplyLeave.jsx`, `core/leave/leaveRequestService.js`) | 1 |

---

## 1. Problem

| # | Today | Evidence |
|---|---|---|
| 1 | `/me/leave/apply` renders a single `LeaveRequestFields` block (`leaveTypeId`, `fromDate`, `toDate`, `isHalfDay`, `halfDayPeriod`, `reason`, `documentIds`) and submits one `POST /api/v1/leave-requests` call. Applying for non-contiguous days ("Monday and Friday off") or mixed types ("2 Casual + 1 Sick") forces the employee to fill and submit the form two or three times. | `code/frontend/src/core/portal/ApplyLeave.jsx:78-182`, `code/frontend/src/core/leave/LeaveRequestFields.jsx:66-179` |
| 2 | `LeaveRequestController` only exposes single-request creation (`POST /api/v1/leave-requests`). Looping single requests from the browser would partially save early rows even when a later row fails balance or overlap checks. | `code/backend/core/src/main/java/com/infinevo/core/leave/LeaveRequestController.java:59-66` |
| 3 | Not a defect, a tidy-up: `ApplyLeave.jsx` reads `err?.response?.data?.message || err?.message`. `apiClient` rejects with `{ code, message, fieldErrors, traceId }` directly on `err`, so the first half never matches and the message already shows through the fallback. The new code reads `err.message` and `err.fieldErrors` directly. | `code/frontend/src/core/portal/ApplyLeave.jsx:108`, `code/frontend/src/shared/api/client.js:128-139` |

---

## 2. Scope

**In scope**

- Update `ApplyLeave.jsx` (`/me/leave/apply`) so an employee can add, edit, and remove multiple leave rows on one screen and press **Submit** (or **Save Draft**) once.
- Add `POST /api/v1/leave-requests/batch` (`core.leave.apply`) to validate all rows atomically (including intra-batch date overlap and cumulative balance across rows of the same leave type) before saving any row.
- Persist each row as its own independent `core.leave_request` (and `core.leave_request_document` rows, plus `ApprovalService.start` when submitted) so approvals, balances, withdraw, cancel, and payroll LOP continue working unchanged.
- Highlight any failing row(s) in red with inline error messages when validation fails, keeping all entered rows intact so the employee can fix and re-submit.

**Out of scope**

- Bulk approve/reject in the manager/HR approvals inbox (separate spec).
- HR "Record Leave on Behalf" (`RecordLeave.jsx:14-108`, `POST /api/v1/leave-requests/on-behalf`).
- AI helper multi-row leave proposal (`LeaveActionToolProvider.java`).
- Database schema changes or a batch-group ID column (each row is intentionally independent).

---

## 3. Decisions

| Point | Choice | Why |
|---|---|---|
| All-or-nothing batch validation | Validate every row (`0..n-1`) before writing anything; if any row fails, save nothing and return `400 VALIDATION_FAILED` with `fieldErrors` for every failing row | Matches requirement: *"if one row has a problem (say, no balance), nothing is sent and that row is shown in red"*; reporting all failing rows at once avoids fixing one row only to discover the next row fails |
| Single-row vs multi-row API call | When `rows.length === 1`, `ApplyLeave.jsx` continues calling `POST /api/v1/leave-requests` (`leaveRequestService.create`); when `rows.length > 1`, it calls `POST /api/v1/leave-requests/batch` (`leaveRequestService.createBatch`). The `/batch` endpoint accepts `1..20` rows | Zero regression for single-row callers, `LeaveApplyExecutor`, and existing `ApplyLeave.test.jsx` unit tests |
| Maximum rows per submission | Cap at `20` rows (`MAX_BATCH_SIZE = 20`) enforced on both frontend and backend | Prevents oversized synchronous approval-start transactions |
| Intra-batch overlap check | No two rows in the same batch may have overlapping `[fromDate, toDate]` (`a.fromDate <= b.toDate && a.toDate >= b.fromDate`), for **Submit and for Save Draft**. Half days are not looked at: a morning row and an afternoon row on one date are refused | For Submit this matches the DB rule in `LeaveRequestRepository.findOverlapping` (`LeaveRequestRepository.java:23-35`) and `checkOverlap` (`LeaveRequestServiceImpl.java:633-644`), which also ignores half days. For Save Draft it is stricter than today on purpose: the DB rule looks only at PENDING and APPROVED rows, so two overlapping drafts can be saved one by one, but they could never both be submitted |
| Cumulative balance across rows | When `submit = true` and a policy uses `ExceedBalanceMode.YEAR_END_LIMIT`, accumulate `workingDays` of prior valid rows in the batch, keyed by **`(leaveTypeId, leave year of the row's fromDate)`**, and pass it as `additionalPendingDays` into `validateBalanceLimit`. A December row and a January row of the same type are never added together. `NO_LIMIT` and `MARK_AS_LOP` check nothing, as today (`LeaveRequestServiceImpl.java:599-606`) | Prevents 2 rows of 2 days each against a 3-day balance from both passing individually and overdrawing by 1 day |
| Error shape | Reuse `ApiErrorResponse` (`ApiErrorResponse.java:20-38`) with `code = "VALIDATION_FAILED"` and `fieldErrors` keyed as `"rows[0]"`, `"rows[1]"`, etc. | The same record the single-request handler answers with (`LeaveRequestController.java:231-241`) and the shape `apiClient` hands to the screen (`client.js:128-139`); no custom error envelope |
| Row-level `submit` | `LeaveApplyRequest.submit` inside a row is ignored; the batch's own `submit` decides for every row | One button press means one outcome for the whole screen |
| Per-request day limit | `maxDaysPerApplication` is checked per row, as today (`LeaveRequestServiceImpl.java:207-213`). Adjacent rows of one type are not added together | Two separate submissions already get past it today; joining rows is a policy change and its own ticket if wanted |
| Per-row half-day & attachments | Each row holds its own `isHalfDay`, `halfDayPeriod`, `reason`, and `documentIds` via an isolated per-row upload component (`LeaveAttachmentUpload`) | `LeaveRequestFields.jsx:36` stores `fileList` in a single `useState([])` and `ApplyLeave.jsx:26` stores a single `isHalfDay` boolean; both must be per-row for multi-row |

---

## 4. Flow

```
[Employee on /me/leave/apply]
   --> Adds rows (e.g. Row 1: CL 7-8 Dec, Row 2: SL 9 Dec, Row 3: CL 12 Dec)
   --> Clicks Submit (or Save Draft)
   --> Ant Design Form validates client-side required fields per row
   --> rows.length === 1 ? POST /api/v1/leave-requests : POST /api/v1/leave-requests/batch
         --> LeaveRequestController.createBatch
               --> LeaveRequestServiceImpl.createBatch (single @Transactional boundary)
                     --> Pass 1 (read-only checks, saves nothing):
                           For each row i:
                             - validateApply rules (dates, active type, half-day, eligibility,
                               policy limits, documents, workingDays, maxDays, DB overlap)
                             - intra-batch overlap against rows 0..i-1
                             - if submit=true: validateBalanceLimit + prior batch workingDays
                           If any row failed:
                             throw LeaveBatchValidationException(fieldErrors: {"rows[i]": msg})
                             --> 400 ApiErrorResponse --> frontend turns failing row(s) red
                     --> Pass 2 (all rows valid):
                           For each row i:
                             - save core.leave_request (PENDING or DRAFT)
                             - save core.leave_request_document rows
                             - if submit=true: approvalService.start(LEAVE, leave_request, empId)
               --> 201 List<LeaveRequestResponse>
   --> successMsg + navigate('/me/leave')
```

---

## 5. Backend changes

Paths are under `code/backend/core/src/main/java/com/infinevo/core/leave/`.

| Layer | File | Change |
|---|---|---|
| DTO | `LeaveBatchApplyRequest.java` (new) | Record `(List<LeaveApplyRequest> rows, @JsonProperty(defaultValue = "true") Boolean submit)` with `shouldSubmit()` helper matching `LeaveApplyRequest.java:22-24` |
| Exception | `LeaveBatchValidationException.java` (new) | Runtime exception carrying `Map<String, String> fieldErrors` (keyed `"rows[i]"`) and summary message |
| Service | `LeaveRequestService.java` | Add `List<LeaveRequestResponse> createBatch(UUID tenantId, UUID employeeId, LeaveBatchApplyRequest request)` |
| ServiceImpl | `LeaveRequestServiceImpl.java` | Extract shared helper `validateApplyRow(..., boolean submit, BigDecimal additionalPendingDays)` used by both `validateApply` (`:164-224`) and `createBatch`. Extend `validateBalanceLimit` (`:591-631`) with `BigDecimal additionalPendingDays` (zero for single-row calls). Implement `createBatch` with 2-pass all-or-nothing validation (including intra-batch date overlap and per-`leaveTypeId` cumulative `workingDays` tracking) followed by per-row persistence and `approvalService.start` |
| Controller | `LeaveRequestController.java` | Add `@PostMapping("/api/v1/leave-requests/batch")` (`@ResponseStatus(HttpStatus.CREATED)`, `@RequiresAction("core.leave.apply")`) and `@ExceptionHandler(LeaveBatchValidationException.class)` returning `400 BAD_REQUEST` with `ApiErrorResponse` |

**API contract**

| Method | Path | Request | Response | Auth |
|---|---|---|---|---|
| `POST` | `/api/v1/leave-requests/batch` | `LeaveBatchApplyRequest` | `201`: `List<LeaveRequestResponse>` / `400`: `ApiErrorResponse` | `core.leave.apply` + `TenantContext.require()` |

Request example:
```json
{
  "submit": true,
  "rows": [
    {
      "leaveTypeId": "11111111-1111-1111-1111-111111111111",
      "fromDate": "2026-12-07",
      "toDate": "2026-12-08",
      "isHalfDay": false,
      "halfDayPeriod": null,
      "reason": "Personal work",
      "documentIds": []
    },
    {
      "leaveTypeId": "22222222-2222-2222-2222-222222222222",
      "fromDate": "2026-12-09",
      "toDate": "2026-12-09",
      "isHalfDay": false,
      "halfDayPeriod": null,
      "reason": "Doctor appointment",
      "documentIds": []
    }
  ]
}
```

Error response example (`400 Bad Request`, nothing persisted):
```json
{
  "code": "VALIDATION_FAILED",
  "message": "One or more leave rows could not be submitted",
  "fieldErrors": {
    "rows[1]": "Requested leave exceeds allowable negative balance limit of 0 days"
  },
  "traceId": "a1b2c3d4",
  "timestamp": "2026-12-01T09:00:00Z"
}
```

---

## 6. Frontend changes

Paths are under `code/frontend/src/core/`.

| File | Change |
|---|---|
| `leave/leaveRequestService.js` | Add `async createBatch(body)` calling `apiClient.post('/v1/leave-requests/batch', body)` |
| `leave/LeaveRequestFields.jsx` | Export reusable `LeaveAttachmentUpload` sub-component (or keep `LeaveRequestFields` unchanged for `RecordLeave.jsx` and extract `LeaveAttachmentUpload` with per-instance `fileList` state) |
| `portal/ApplyLeave.jsx` | Replace single-request body with Ant Design `Form.List name="rows"` initialized to `[initialValues \|\| { isHalfDay: false }]` (supporting both flat `initialValues` and `{ rows: [...] }`). Each row renders a card (`data-testid="leave-row-{index}"`) with row number, `Remove` button (disabled when only 1 row exists), `Leave Type`, `From Date`, `To Date`, per-row `Half Day` switch + `Period`, `Reason`, and per-row `LeaveAttachmentUpload`. Add `+ Add Row` button (`id="btn-add-leave-row"`, disabled at 20 rows). Maintain `rowErrors` state (`{ [index]: message }`); when `createBatch` or `create` rejects, map `err?.fieldErrors` (`rows[i]`) to `rowErrors`, style failing row cards in red (`borderColor: token.colorErrorBorder`, `background: token.colorErrorBg`) with inline `<Alert type="error" data-testid="leave-row-error-{index}" />`, keep all values editable, and clear `rowErrors[index]` on field edit for that row. Read `err?.message \|\| err?.response?.data?.message` (`client.js:128-139`) |

**Routes added**

None. Existing route `/me/leave/apply` (`code/frontend/src/shell/routes.js:20`) stays unchanged.

---

## 7. Database changes

> Flyway only. Never `ddl-auto`. See `CONVENTIONS.md` rule 4.

None. Reuses existing `core.leave_request` (`V130__leave_request.sql`) and `core.leave_request_document` (`V131__leave_request_document.sql`) unchanged.

**Standing rules impact**

- Creates no table and requires no Flyway migration.
- Preserves `tenant_id` scoping (`TenantContext.require()`) and RLS on every `core.leave_request` insert.
- Preserves `BigDecimal` (`precision = 10, scale = 2`) for `working_days` and cumulative batch balance arithmetic (`compareTo`, `add`, `subtract` — no `double`/`float`).
- Crosses no module boundary (`core` only).

---

## 8. Tests

| Type | File | Covers |
|---|---|---|
| Unit (BE) | `code/backend/core/src/test/java/com/infinevo/core/leave/LeaveRequestBatchTest.java` (new) | (1) 3-row submit saves 3 `LeaveRequest`s and starts 3 approvals; (2) `submit=false` saves `DRAFT`s with 0 approvals and skips balance limit; (3) cumulative balance failure on row 3 throws `LeaveBatchValidationException` with `rows[2]` and zero saves/approvals; (4) intra-batch overlap flags `rows[1]` and saves nothing; (5) multiple invalid rows report all `rows[i]` keys together; (6) empty batch or `> 20` rows rejected; (7) two rows of one type in different leave years are not added together; (8) overlapping rows are refused with `submit=false` too |
| Integration (BE) | `code/backend/core/src/test/java/com/infinevo/core/leave/LeaveRequestBatchIT.java` (new, extends `AbstractIntegrationTest`). **Required; the ticket is not done without it** | Real PostgreSQL + RLS: multi-row submit persists separate rows; failure on row 2 rolls back row 1 cleanly (`0` rows committed in `core.leave_request`, `0` approval instances); a December row and a January row of one type are each checked against their own year |
| Unit (FE) | `code/frontend/src/core/portal/ApplyLeave.test.jsx` | Existing single-row tests pass unchanged (`create` called for 1 row); adding/removing rows; 2+ rows call `createBatch`; 400 `fieldErrors: { "rows[1]": "..." }` renders Row 2 in red (`leave-row-error-1`) without losing form data and clears on edit |

---

## 9. Verification

```bash
# Backend unit & integration tests (core)
# run from the repository root
mvn -f code/backend/pom.xml -pl core test -Dtest='LeaveRequest*Test'
mvn -f code/backend/pom.xml -pl core verify -Dit.test=LeaveRequestBatchIT

# Frontend tests, lint, and build
cd code/frontend
npx vitest run src/core/portal/ApplyLeave.test.jsx
npm run lint
npm run build
```

| Check | Expected | Result |
|---|---|---|
| `/me/leave/apply` — 1 row submit | Calls `POST /api/v1/leave-requests`, navigates to `/me/leave` | *(pending)* |
| `/me/leave/apply` — 3 rows (CL 2 days, SL 1 day, CL 1 day) | Calls `POST /api/v1/leave-requests/batch`, creates 3 separate requests visible in `/me/leave` | *(pending)* |
| `/me/leave/apply` — 1 bad row (no balance or overlap) | Nothing created in DB, bad row turns red with inline message, user fixes & re-submits | *(pending)* |
| Manager approvals inbox | Manager can approve Row 1 and reject Row 2 independently | *(pending)* |

---

## 10. Risks

| Risk | Likelihood | Mitigation |
|---|---|---|
| Two rows of the same leave type span two different leave years (e.g. Dec 2026 and Jan 2027) | Low | Decided in §3: the map is keyed by leave type and leave year. Known and left: the single-request path sums every PENDING row of the type with no year filter (`LeaveRequestServiceImpl.java:608-621`); this ticket does not change it |
| One submission splits a long leave into adjacent rows to stay under the per-request day limit | Low | Left as is (§3); the same is possible today with two submissions |
| Concurrent submit from two tabs bypassing `validateBalanceLimit` | Low | Same single-request concurrency profile as today; `@Transactional` holds row writes until commit |
| Existing `ApplyLeave.test.jsx` breakage from `Form.List` refactor | Medium | Keep `initialValues` flat-object compatibility and `id="btn-save-draft"` / `id="btn-submit-leave"` selectors intact; call `create()` when `rows.length === 1` |

---

## 11. Rollback

Revert the feature commit(s). No database migrations or schema changes exist, so rollback is code-only with zero data impact.

---

## 12. AI helper

| Brings | What |
|---|---|
| Help article | The existing apply-leave article in `code/backend/core/src/main/resources/help/articles/` gains two lines: several rows can be added before one Submit, and one bad row stops the whole submission |
| Read tool | None. No new data to read |
| Action behind Confirm | None. `core.propose_leave_request` (`W-114.8`) stays one request per card; a card that files several requests at once is not offered |

