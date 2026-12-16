# Feature: An approved claim is paid in the first open pay run

| Field | Value |
|---|---|
| **Feature ID** | `W-114.33` |
| **Owner** | Claude (`dev-claude-w114`) |
| **Apps touched** | `code/backend/payroll` (`reimbursement`), `code/frontend/src/core/approvals` |
| **Related gaps** | none in `GAP_INVENTORY.md` |
| **Status** | Ready |
| **Blocked by** | nothing |

## Size cap

| Axis | This spec | Limit |
|---|---|---|
| Backend module | `payroll` | 1 |
| Flyway migration | none | 1 |
| Externally testable behaviour | A claim approved while its month's run is not yet approved is paid in that run, and the approve popup says so | 1 |
| Frontend area | `core/approvals` | 1 |

Size **S**.

## Decisions

| Date | Who | Decision |
|---|---|---|
| 2026-12-15 | founder | November 2026 took 15 pay runs (14 cancelled) in the migrated company; each problem was found only after computing. Build screen help that shows the problem before the run |
| 2026-12-15 | founder | Aman's Rs 1,000 claim (made 25 Nov, approved 15 Dec) should be paid in November; it was moved by hand in the database |
| this spec | Claude | Rule: the claim posts to the earliest month that is not approved, never before the claim's month and never after the approval month |

## Problem

| # | Today | Evidence |
|---|---|---|
| 1 | A claim posts to the month of approval | `code/backend/payroll/src/main/java/com/infinevo/payroll/reimbursement/ReimbursementClaimOutcomeHandler.java:96-103` (`YearMonth.now()`) |
| 2 | The approve popup says nothing about the pay run | `code/frontend/src/core/approvals/DecideModal.jsx:21` |
| 3 | The posting rule and its note already exist for deductions and loss of pay | `code/backend/core/src/main/java/com/infinevo/core/payinput/PayInputServiceImpl.java:322-333`, `code/frontend/src/shared/payInputs/PostingNote.jsx` |

## Behaviour

| Step | Rule |
|---|---|
| Start month | `max(claim created month, month after the last APPROVED or PAID regular run)`, capped at the approval month |
| Posting | The start month goes to `PayInputService.record`, which already moves a CLOSED month forward |
| Claim read | `GET /api/v1/payroll/reimbursement-claims/{id}` gains `will_post_to` and `will_post_state` for a claim not yet approved |
| Popup | For a REIMBURSEMENT, the approve popup shows "This claim will be paid in the November 2026 pay run." If that run is computed: "Recompute the run to include it." |

## Backend changes

| Layer | File | Change |
|---|---|---|
| Rule | `payroll/.../reimbursement/ClaimPostingPeriod.java` | **New**: the start month |
| Handler | `ReimbursementClaimOutcomeHandler.java` | Uses the rule in place of `YearMonth.now()` |
| DTO | claim response | `will_post_to`, `will_post_state` |

## Database changes

None. No table, no Flyway script. Amounts stay `Money`. Stays in `payroll`; reads `core` only.

## Frontend changes

| File | Change |
|---|---|
| `core/approvals/DecideModal.jsx` | The sentence, for REIMBURSEMENT approve only |

## Tests

| Type | File | Covers |
|---|---|---|
| Unit | `ClaimPostingPeriodTest` | Claim month open; claim month closed; no run ever; approval two months later with both months open |
| IT | `ReimbursementClaimOutcomeHandlerIT` (existing or new) | Claim of November approved in December with November not approved posts to November |
| Unit | `DecideModal.test.jsx` | Sentence shown for REIMBURSEMENT only |

## Verification

```bash
cd code/backend && ./mvnw -B -pl payroll,app -am verify
cd code/frontend && npm test -- DecideModal
```

| Check | Expected | Result |
|---|---|---|
| Both commands | Pass | not run |
| Approve a last-month claim while last month's run is DRAFT | Posted period is last month; popup said so | not run |

## AI helper

`help/articles/reimbursement-claims.md` gains the rule in plain words (it says only "paid in the pay run of its Posted period" today). No new tool, no action.

## Risks

| Risk | Likelihood | Mitigation |
|---|---|---|
| A month that was never run stays open and collects claims | Low | The start month is never before the month after the last approved run |

## Rollback

Revert the commit. Claims already posted keep their period.

## Implementer tasks

| # | Area | Task |
|---|---|---|
| 1 | `payroll` | Rule, handler, response fields, tests |
| 2 | frontend `core/approvals` | Sentence, test |
| 3 | `core` help content | Article text |
