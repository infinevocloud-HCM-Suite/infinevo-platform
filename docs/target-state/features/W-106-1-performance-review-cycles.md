# Feature: Performance Review Cycles & Manager Ratings

| Field | Value |
|---|---|
| **Feature ID** | `W-106.1` · `HRMS-PERFORMANCE` |
| **Promoted to** | `docs/target-state/features/W-106-1-performance-review-cycles.md` — **`W-106-1` with hyphens**, never `W-106.1` |
| **Owner** | krushna (`dev-krushna`) |
| **Apps touched** | `code/backend/hrms`, `code/backend/migration`, `code/backend/app` (one test), `code/frontend` (`src/hrms/performance`, `src/shell/portal`) |
| **Related gaps** | founder 2026-11-13 product roadmap ("Priority 2 — competing with Keka: `W-106` Performance reviews and goals") |
| **Status** | Built on `dev-claude-w1061` (2026-12-02) from krushna's code on `feature/krushna-specs`, brought up to this spec. §13 lists where the build differs. |
| **Approved by** | founder |
| **Approved on** | 2026-11-19 |
| **Blocked by** | nothing |

---

## Size cap — this ticket splits

| Ticket | Scope | Size |
|---|---|:---:|
| **`W-106.1`** (this spec) | Review cycles, self-review, manager rating on a fixed 1–5 scale, HR progress and closure | M |
| **`W-106.2`** | Employee goals and OKRs, check-ins, link to a review cycle | M |

`W-106.2` shows an employee's linked goals on the review. Nothing in this spec depends on goals.

---

## 1. Problem

| # | What is missing today |
|---|---|
| 1 | HR cannot start a quarterly or annual review; appraisals live in spreadsheets. |
| 2 | Managers cannot rate their direct reports in the system, although `core.reporting_line` already knows who reports to whom. |
| 3 | Employees have no self-service screen to write a self-review or to read their manager's rating. |

---

## 2. Scope

### In scope

| Area | What is delivered |
|---|---|
| Cycles | HR creates a cycle (name, period, self-review deadline, manager-review deadline), activates it, edits its deadlines, closes it. |
| Reviews | Activation creates one review per active employee. The employee submits a self-review; then the manager rates. |
| Rating scale | **Fixed 1–5.** 1 Needs improvement · 2 Partially meets · 3 Meets · 4 Exceeds · 5 Outstanding. There is no per-cycle scale. |
| HR screen | `/hrms/performance-cycles`: cycle list, progress, average rating, reviews of a cycle, reassign manager, close. |
| Manager screen | `/hrms/performance-reviews`: direct reports' reviews and the rating drawer. |
| Employee panel | "Reviews" tab on `/me`, served by a backend panel provider. |
| Permissions | The four `hrms.performance.*` actions seeded by `V193`. |

### Out of scope

- Goals and OKRs (`W-106.2`).
- 360-degree and peer feedback.
- Linking ratings to salary revision.
- A separate approval step on the manager's rating. There is none.

### Rules

**Cycle states**

| From | To | Who | Rule |
|---|---|---|---|
| `DRAFT` | `ACTIVE` | `hrms.performance.manage` | Creates the reviews. |
| `ACTIVE` | `CLOSED` | `hrms.performance.manage` | Allowed at any time. Reviews not yet `COMPLETED` stay as they are and become read-only. |
| `CLOSED` | — | — | Final. Nothing in a closed cycle can change. |

**Review states**

| State | Meaning | Who moves it on | Next |
|---|---|---|---|
| `PENDING_SELF_REVIEW` | Waiting for the employee | The employee, own review only | `PENDING_MANAGER_REVIEW` |
| `PENDING_MANAGER_REVIEW` | Waiting for the rater | The assigned manager, or HR (see below) | `COMPLETED` |
| `COMPLETED` | Rated | — | Final. It cannot be edited or re-rated by anyone. |

**Who rates, who sees**

| Rule | Detail |
|---|---|
| Rating needs a self-review first | `manager-submit` is refused with `409` unless the review is `PENDING_MANAGER_REVIEW`. |
| Nobody rates themselves | `manager-submit` is refused with `403` when the caller is the review's own employee, whatever actions they hold. |
| No manager | An employee with no primary reporting line gets a review with **no manager** (`manager_id` null). It is never set to the employee. |
| HR rates unassigned reviews | A holder of `hrms.performance.manage` may rate any review in the tenant that is not their own. This is how a review with no manager is completed. |
| HR reassigns | A holder of `hrms.performance.manage` sets or changes the manager of a review that is not `COMPLETED`. The new manager must be an active employee and not the review's employee. |
| Employee sees the rating | The employee sees `managerRating` and `managerComments` once the review is `COMPLETED`, and not before. |
| Manager sees the self-review | The manager sees `selfRating` and `selfComments` once the self-review is submitted. |

**Deadlines**

| Rule | Detail |
|---|---|
| Self-review | Refused with `409` and the message "The self-review deadline has passed" when today is after `self_review_deadline`. |
| Manager rating | Refused with `409` and the message "The manager review deadline has passed" when today is after `manager_review_deadline`. This applies to HR too. |
| Extending | HR edits either deadline while the cycle is `DRAFT` or `ACTIVE`. `self_review_deadline` must not be after `manager_review_deadline`. |
| Day used | The deadline day itself is still allowed. |

---

## 3. Flow

```
[HR] --> /hrms/performance-cycles --> POST /cycles, POST /cycles/{id}/activate
                                          --> one hrms.performance_review per active employee
[Employee] --> /me › Reviews --> PATCH /reviews/{id}/self-submit --> PENDING_MANAGER_REVIEW
[Manager, or HR when unassigned] --> /hrms/performance-reviews
                                 --> PATCH /reviews/{id}/manager-submit --> COMPLETED
[Employee] --> /me › Reviews --> reads manager rating and comments
[HR] --> POST /cycles/{id}/close --> CLOSED
```

---

## 4. Backend changes

All classes are in `code/backend/hrms/src/main/java/com/infinevo/hrms/`.

| Layer | File | Change |
|---|---|---|
| Entity | `performance/PerformanceCycle.java` | Exists. Add `updateDeadlines`. Stop using `ratingScaleMax`. |
| Entity | `performance/PerformanceReview.java` | Exists. `managerId` becomes nullable. `submitManagerReview` refuses any state except `PENDING_MANAGER_REVIEW`. `reassignManager` refuses `COMPLETED`. |
| Enum | `performance/PerformanceCycleStatus.java`, `PerformanceReviewStatus.java` | Exist. No change. |
| Repository | `performance/PerformanceCycleRepository.java`, `PerformanceReviewRepository.java` | Exist. Add a list of reviews by cycle, and a batch lookup used by activation. |
| Service | `performance/PerformanceReviewService.java` / `PerformanceReviewServiceImpl.java` | Exist. Enforce every rule in §2. Activation loads reporting lines and existing reviews in batches and saves with `saveAll` — **no query per employee**. |
| Controller | `performance/PerformanceCycleController.java` | Exists (`/api/v1/performance/cycles`). Add edit-deadlines and list-reviews. |
| Controller | `performance/PerformanceReviewController.java` | Exists (`/api/v1/performance/reviews`). Add reassign-manager. |
| DTO | `performance/CreateCycleRequest.java` | Remove `ratingScaleMax`. |
| DTO | `performance/UpdateCycleDeadlinesRequest.java`, `ReassignManagerRequest.java` | **New.** |
| DTO | `performance/PerformanceCycleResponse.java` | Remove `ratingScaleMax`. |
| Portal | `portal/ReviewsPanelProvider.java` | **New.** `PortalPanelProvider` with code `reviews`, module `HRMS`, title "Reviews", display order 10, endpoint `/api/v1/performance/reviews/my`, action `hrms.performance.read_own`. Without it the tab never shows: `PortalLayout.jsx` draws only the panels the server returns. |
| Navigation | `navigation/HrmsNavigation.java` | Exists: `PERFORMANCE_CYCLES`, `PERFORMANCE_REVIEWS`. No change. |

**API contract**

| Method | Path | Request | Response | Auth |
|---|---|---|---|---|
| `GET` | `/api/v1/performance/cycles` | — | `List<PerformanceCycleResponse>` | `hrms.performance.manage` |
| `POST` | `/api/v1/performance/cycles` | `CreateCycleRequest` (name, periodStart, periodEnd, selfReviewDeadline, managerReviewDeadline) | `201` `PerformanceCycleResponse` | `hrms.performance.manage` |
| `GET` | `/api/v1/performance/cycles/{id}` | — | `PerformanceCycleResponse` | `hrms.performance.manage` |
| `PATCH` | `/api/v1/performance/cycles/{id}` **new** | `UpdateCycleDeadlinesRequest` (selfReviewDeadline, managerReviewDeadline) | `PerformanceCycleResponse`; `409` when `CLOSED` | `hrms.performance.manage` |
| `POST` | `/api/v1/performance/cycles/{id}/activate` | — | `PerformanceCycleResponse` | `hrms.performance.manage` |
| `POST` | `/api/v1/performance/cycles/{id}/close` | — | `PerformanceCycleResponse` | `hrms.performance.manage` |
| `GET` | `/api/v1/performance/cycles/{id}/summary` | — | `CycleSummaryResponse` (total, completed, unassigned, average rating) | `hrms.performance.manage` |
| `GET` | `/api/v1/performance/cycles/{id}/reviews` **new** | — | `List<PerformanceReviewResponse>` | `hrms.performance.manage` |
| `GET` | `/api/v1/performance/reviews/my` | — | `List<PerformanceReviewResponse>` | `hrms.performance.read_own` |
| `PATCH` | `/api/v1/performance/reviews/{id}/self-submit` | `SelfReviewRequest` (selfRating 1–5, comments) | `PerformanceReviewResponse` | `hrms.performance.update_own`, own review only |
| `GET` | `/api/v1/performance/reviews/team` | — | `List<PerformanceReviewResponse>` | `hrms.performance.review_team` |
| `PATCH` | `/api/v1/performance/reviews/{id}/manager-submit` | `ManagerReviewRequest` (managerRating 1–5, comments) | `PerformanceReviewResponse` | `hrms.performance.review_team`; the assigned manager, or a holder of `hrms.performance.manage`; never the review's own employee |
| `PATCH` | `/api/v1/performance/reviews/{id}/manager` **new** | `ReassignManagerRequest` (managerId) | `PerformanceReviewResponse` | `hrms.performance.manage` |

Errors, as the controllers already map them: bad input `400`, not allowed `403`, wrong state or passed deadline `409`. A rating outside 1–5 is `400`, never `500`.

---

## 5. Frontend changes

| File | Change |
|---|---|
| `src/hrms/performance/performanceService.js` | Exists. Add edit-deadlines, list-reviews-of-cycle, reassign-manager. |
| `src/hrms/performance/PerformanceCyclesScreen.jsx` | Exists. Remove the rating-scale field and column. Add "Edit deadlines". The summary drawer lists the cycle's reviews, flags those with no manager, and offers "Assign manager" and "Rate". |
| `src/hrms/performance/TeamReviewsScreen.jsx` | Exists. "Evaluate" shows only on `PENDING_MANAGER_REVIEW`. `PENDING_SELF_REVIEW` shows "Waiting for self-review". `COMPLETED` shows a read-only view. |
| `src/shell/portal/panels/MyReviews.jsx` | Exists. Shows the manager's rating and comments only on `COMPLETED`. |
| `src/hrms/index.js` | Exists: `portalPanels` already maps `reviews` to `MyReviews`. No change. |
| `src/shell/portal/PortalLayout.jsx` | Exists: icon for `reviews`. No tab is added here; tabs come from the server. |
| `src/shell/navigation/navLabels.js` | Exists: both labels. No change. |

**Every list screen:** when loading fails it shows an error state with a Retry button, not an empty table.

**Routes added**

| Path | Component | Guard / layout |
|---|---|---|
| `/hrms/performance-cycles` | `PerformanceCyclesScreen` | HRMS feed item `hrms.performance_cycles` (`hrms.performance.manage`) |
| `/hrms/performance-reviews` | `TeamReviewsScreen` | HRMS feed item `hrms.performance_reviews` (`hrms.performance.review_team`) |
| `/me/reviews` | `MyReviews` | Portal panel `reviews` (`hrms.performance.read_own`) |

---

## 6. Database changes

> Flyway only. Never `ddl-auto`.

| Migration | Tables | Tenant-aware? | Reversible? |
|---|---|---|---|
| `hrms/V193__performance_review_cycles.sql` (exists — not edited) | `hrms.performance_cycle`, `hrms.performance_review`; four `hrms.performance.*` actions; role grants and the new-tenant trigger | yes, `tenant_id` + RLS on both | forward-only |
| `hrms/V<next>__performance_review_fixes.sql` — **new, next free Flyway version at build time** | See below | yes | forward-only |

The follow-up migration does three things:

| Change | Why |
|---|---|
| `UPDATE hrms.performance_cycle SET rating_scale_max = 5`; replace `chk_perf_cycle_scale` with `CHECK (rating_scale_max = 5)` | The scale is fixed at 5. The column is pinned, not dropped, so no step is destructive. |
| `ALTER TABLE hrms.performance_review ALTER COLUMN manager_id DROP NOT NULL` | A review may have no manager. |
| `UPDATE hrms.performance_review SET manager_id = NULL WHERE manager_id = employee_id` | Clears self-managed reviews created by the first build. |

- [x] `tenant_id` and an RLS policy on every table (`V193`).
- [x] `tenant_id` leads every index (`V193`).
- [x] Money rule: not applicable — ratings are integers.
- [x] No destructive step.

---

## 7. Tests

| Type | File | Covers |
|---|---|---|
| Unit | `hrms/src/test/.../performance/PerformanceReviewServiceImplTest.java` (exists, extend) | Activation; both transitions; **rating 0 and 6 are refused**; **manager rating before the self-review is refused**; **a `COMPLETED` review cannot be re-rated**; **an employee with no manager gets `managerId` null**; **both deadlines refuse a late submit**; deadlines can be extended; reassign rules; activation issues a fixed number of queries. |
| Unit | `hrms/src/test/.../performance/PerformanceSecurityGuardTest.java` (exists, extend) | Own self-review only; assigned manager only; HR may rate an unassigned review; **nobody rates their own review, including HR**; an employee does not see the manager's rating before `COMPLETED`. |
| Unit | `hrms/src/test/.../portal/ReviewsPanelProviderTest.java` (new) | Code, order, endpoint and action of the panel. |
| Integration | `hrms/src/test/.../performance/PerformanceRlsIT.java` (**new — required**) | Tenant A cannot read or write tenant B's cycles and reviews as `app_user`. |
| Integration | `app/src/test/.../portal/PortalPanelDiscoveryIT.java` (exists, update) | Provider count and code list include `reviews`. With `goals` from `W-106.2` the count is 12. |
| Component | `src/hrms/performance/PerformanceCyclesScreen.test.jsx` (exists, extend) | No scale field; edit deadlines; assign manager; load-failure error state. |
| Component | `src/hrms/performance/TeamReviewsScreen.test.jsx` (exists, extend) | "Evaluate" only on `PENDING_MANAGER_REVIEW`; load-failure error state. |
| Component | `src/shell/portal/panels/MyReviews.test.jsx` (exists, extend) | Self-review submit; manager rating shown only on `COMPLETED`; load-failure error state. |

---

## 8. Verification

```bash
cd code/backend
./mvnw -pl hrms -am verify      # unit tests and PerformanceRlsIT
./mvnw -pl app -am verify       # PortalPanelDiscoveryIT

cd ../frontend
npm test -- src/hrms/performance/ src/shell/portal/panels/MyReviews.test.jsx
npm run lint
```

| # | Check | Expected | Result |
|---|---|---|---|
| 1 | Activate a cycle | One review per active employee; an employee with no reporting line has `manager_id` null | `PerformanceReviewServiceImplTest.activationMakesReviews`, `PerformanceFlowIT.wholeCycle` |
| 2 | Open `/me` as an employee | A "Reviews" tab shows | `ReviewsPanelProviderTest`, `PortalPanelDiscoveryIT` (the tab shows once the employee has a review, §13 #4) |
| 3 | Employee submits self-rating 4 | `self_rating = 4`, status `PENDING_MANAGER_REVIEW` | `PerformanceFlowIT.wholeCycle` |
| 4 | Manager calls `manager-submit` while `PENDING_SELF_REVIEW` | `409` | `PerformanceFlowIT.wholeCycle`, `ratingBeforeSelfReview` |
| 5 | Manager submits rating 5 | `manager_rating = 5`, status `COMPLETED` | `PerformanceFlowIT.wholeCycle` |
| 6 | Manager calls `manager-submit` again | `409`; rating unchanged | `PerformanceFlowIT.wholeCycle`, `noReRating` |
| 7 | Rating 6 on either submit | `400` | `PerformanceFlowIT.wholeCycle`, `ratingOutOfRange` |
| 8 | A user with the manager role calls `manager-submit` on their own review | `403` | `PerformanceFlowIT.wholeCycle`, `nobodyRatesOwnReview` |
| 9 | HR rates a review that has no manager | `COMPLETED` | `PerformanceFlowIT.wholeCycle`, `hrRatesUnassigned` |
| 10 | HR assigns a manager to that kind of review | The review shows in that manager's team list | `PerformanceFlowIT.assignManager` |
| 11 | Self-submit the day after `self_review_deadline` | `409` "The self-review deadline has passed" | `PerformanceFlowIT.wholeCycle`, `selfDeadline` |
| 12 | HR moves the deadline forward, employee submits again | Accepted | `PerformanceFlowIT.wholeCycle`, `selfDeadline` |
| 13 | Employee reads own review before `COMPLETED` | No manager rating or comments in the response | `PerformanceFlowIT.wholeCycle`, `ratingHiddenUntilCompleted` |
| 14 | Any write in a `CLOSED` cycle | `409` | `PerformanceFlowIT.wholeCycle`, `closedCycleIsReadOnly` |
| 15 | Employee rates a peer | `403` | `PerformanceFlowIT.wholeCycle`, `ownSelfReviewOnly` |
| 16 | `PerformanceRlsIT` | Passes | `PerformanceRlsIT` passes |
| 17 | `PortalPanelDiscoveryIT` | Passes with `reviews` in the list | `PortalPanelDiscoveryIT` (13 providers on main: `goals` is not built yet) |
| 18 | Create-cycle form | No rating-scale field | `PerformanceCyclesScreen.test.jsx` |

---

## 9. Risks

| Risk | Likelihood | Mitigation |
|---|---|---|
| Many employees have no reporting line | Medium | The cycle summary counts unassigned reviews; HR assigns a manager or rates them. |
| The only HR user has no manager | Low | Their review needs a second holder of `hrms.performance.manage` to rate it, or an assigned manager. It stays pending otherwise. |
| A manager misses the deadline | Medium | HR extends the deadline, or reassigns the review. |
| Large tenant activation is slow | Medium | Batch reads and `saveAll`; the unit test fixes the query count. |

---

## 10. Rollback

| Step | Action |
|---|---|
| 1 | Hide the feature: delete the `hrms.performance.*` rows from `core.role_action` for the tenant. Grants live in that table, not in Keycloak. Menu items and the portal tab disappear with the grants. |
| 2 | Data stays. Migrations are forward-only; cycles can be closed. No payroll or attendance table is touched. |

---

## 11. Code gaps against this spec (2026-11-19)

Every gap below is closed in the 2026-12-02 build; the line numbers point at krushna’s branch.

| Gap | Where |
|---|---|
| No `reviews` panel provider, so the "Reviews" tab never shows | `code/backend/hrms/src/main/java/com/infinevo/hrms/portal/` (only goals and timesheet providers); `code/frontend/src/hrms/index.js:118` |
| An employee with no manager becomes their own manager | `PerformanceReviewServiceImpl.java:277-278` |
| A holder of the manager role or HR can rate their own review | `PerformanceReviewServiceImpl.java:238-243` |
| Manager submit does not check the review state: it can skip the self-review and overwrite `COMPLETED` | `PerformanceReviewServiceImpl.java:249-259`; `PerformanceReview.java:134-141` |
| "Evaluate" is offered in every state | `TeamReviewsScreen.jsx:152-157` |
| Scale up to 10 is accepted while the table caps ratings at 5, so 6–10 returns `500` | `PerformanceReviewServiceImpl.java:210,255,300`; `CreateCycleRequest.java`; `PerformanceCyclesScreen.jsx:160,288`; `V193__performance_review_cycles.sql:20,57-58` |
| Deadlines are stored and never checked; no endpoint edits them | `PerformanceReviewServiceImpl.java:184-262` |
| Activation runs queries and a save per employee | `PerformanceReviewServiceImpl.java:107-116,264-275` |
| `reassignManager` has no endpoint | `PerformanceReview.java:143-147` |
| `manager_id` is `NOT NULL` | `V193__performance_review_cycles.sql:44` |
| `PerformanceRlsIT` is missing; no tests for out-of-range rating, missing manager, manager-before-self | `code/backend/hrms/src/test/java/com/infinevo/hrms/performance/` |
| A failed list load shows a toast and an empty table | `PerformanceCyclesScreen.jsx:49-50`; `TeamReviewsScreen.jsx:39-40`; `MyReviews.jsx:40-41` |

---

## 12. AI helper

Founder rule 2026-11-27: every spec has an AI helper part. Four tools in `hrms/ai/PerformanceAiToolProvider.java` and one Confirm action.

| Tool | Who (action) | What it does |
|---|---|---|
| `hrms.performance_cycle_status` | `hrms.performance.manage` | Cycles newest first, up to 5: stage, period, deadlines, reviews rated, waiting for the self-review, waiting for the rater, without a manager, average rating. Its description carries the how-to of the screens |
| `hrms.my_reviews` | `hrms.performance.read_own` | The caller's own reviews and the next step; the manager's rating only once `COMPLETED` (the service hides it before) |
| `hrms.team_reviews` | `hrms.performance.review_team` | The reviews assigned to the caller to rate, and which are ready now |
| `hrms.propose_self_review` | `hrms.performance.update_own` | Proposes the caller's own self-review (rating 1-5 and comments, in the user's words). Nothing is sent until the user presses **Confirm** |

| Rule | How it is held |
|---|---|
| The helper never rates, assigns a manager, activates, closes or moves a deadline | No such tool or executor. `SelfReviewSubmitExecutor` takes only the narrow `SelfReviewSubmitter`; `NoPerformanceRatingActionTest` (app) fails if an executor takes the full service or a repository, or a second `hrms.performance.*` executor appears |
| Confirm runs every check of the screen | The executor calls the same `submitSelfReview` as `PATCH /reviews/{id}/self-submit`: own review, open cycle, deadline, state |
| The helper never picks a rating | The tool requires `rating`; its description says to ask the user and never choose one |
| No ids in answers | `AiToolResults.withoutIds` |

---

## 13. Build notes (2026-12-02)

Where the build differs from the text above, and why.

| # | As built | Why |
|---|---|---|
| 1 | One migration, `hrms/V292__performance_review_cycles.sql`, replaces krushna's `V202` and `V204` (the spec's `V193` and its follow-up) | Neither was on `main`, and both numbers were taken. The fixes of §6 are built into the create: no `rating_scale_max` column (the scale is fixed, not stored), `manager_id` nullable from the start |
| 2 | V292 adds `version` (optimistic locking; a stale write is `409`), `activated_at`, `closed_at`, `rated_by`, comments as `VARCHAR(4000)`, a `(tenant_id, cycle_id)` foreign key, and checks: no self-manager, a completed review has a rating, self deadline not after manager deadline | The platform's patterns (`W-103`), and the rules of §2 held in the database too |
| 3 | Grants follow `V289`: `hr` gets `manage` and `review_team`; `manager` gets `review_team`; `employee` gets `read_own` and `update_own`; the two admin roles get all four. krushna's grant of `read_own` and `update_own` to every role is dropped | People in those roles also hold the `employee` role, as for exits |
| 4 | The Reviews tab has display order 12, not 10, and shows only once the employee has a review | 10 is the Final settlement tab (`PortalPanelOrderTest` refuses a duplicate); a tenant that runs no cycle shows no empty tab |
| 5 | The employee panel is `src/hrms/performance/MyReviewsPanel.jsx`, not `src/shell/portal/panels/MyReviews.jsx` | Module panels live in their module and reach the portal through `hrms/index.js`, as `MyExitPanel` does |
| 6 | `HrmsNavigation` gains `PERFORMANCE_CYCLES` and `PERFORMANCE_REVIEWS` at the end of the HRMS group; `navLabels.js` gains both labels; `help/screens.json` names both screens | They were on krushna's branch only, not on `main` |
| 7 | Activation takes each employee's primary reporting manager on the tenant's today (`TenantClock`), and leaves the review without a manager when that manager is not an active employee | The rater must be someone who can sign in now. Three reads and one `saveAll` whatever the head count (`activationIsBatched`) |
| 8 | A review response carries `cycleStatus`, both deadlines, `canSelfReview` and `canRate`, and no `tenantId`; the summary adds `unassignedReviews`, `completionPercent` and `averageRating` as a 2-place decimal | The screens offer only what the server will accept ("Evaluate" only when `canRate`) |
| 9 | Another tenant's or an unknown id is `404`; bodies are checked in the service, so bad input is a `400` with field errors | As `W-103`. A rating outside 1-5 never reaches the database |
| 10 | A `DRAFT` cycle cannot be closed or deleted | §2 lists only `ACTIVE` to `CLOSED`. A draft can be left unused |
| 11 | No notifications are sent | The spec names none. See question 1 |
| 12 | `PortalPanelDiscoveryIT` counts 13 providers, not 12 | `goals` (`W-106.2`) is not on `main` |
| 13 | The role guides get one line each (HR, manager, employee); no help article is added | The AI tools carry the how-to |
| 14 | The e2e button sweep skips `activate`, `close cycle`, `evaluate` and `rate` | They change data |
| 15 | A rater must hold `hrms.performance.review_team`. At activation, a reporting manager without it is treated as no manager (the review waits for HR); assigning such a person is a `400` | Otherwise the review is stuck: that person gets `403` on submit |
| 16 | Both submits read the cycle with a shared row lock; a submit that loses to a close gets `409` | A review cannot complete inside a closed cycle |
| 17 | Only the second-activation unique index maps to "already activated" `409`; any other constraint is logged and returns a plain `409` | The message must match the cause |

### Open questions

| # | Question | Proposed default |
|---|---|---|
| 1 | Should the employee be told when a cycle starts, the manager when a self-review is in, and the employee when the rating is given? | Yes, as a follow-up: three in-app notifications, as `W-103` sends them. Not in this build |
| 2 | Should `payroll-officer` and `finance` users without the `employee` role see their own reviews? | No. Every person who works for the tenant holds the `employee` role |
