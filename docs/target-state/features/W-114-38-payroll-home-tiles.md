# Feature: Payroll tiles on the helper's home view

| Field | Value |
|---|---|
| **Feature ID** | `W-114.38` |
| **Owner** | Claude (`dev-claude-w114`) |
| **Apps touched** | `code/backend/payroll` (`ai`) |
| **Related gaps** | none in `GAP_INVENTORY.md` |
| **Status** | Ready |
| **Blocked by** | `W-114.35` (checks), `W-114.37` (home view) |

## Size cap

| Axis | This spec | Limit |
|---|---|---|
| Backend module | `payroll` | 1 |
| Flyway migration | none | 1 |
| Externally testable behaviour | A payroll officer's home view shows the payroll tiles with live counts | 1 |
| Frontend area | none | 1 |

Size **S**.

## Decisions

| Date | Who | Decision |
|---|---|---|
| 2026-12-15 | founder | Most trouble is in the salary run and the TDS, PF and other money items; the role menu must lead with them |

## Problem

| # | Today | Evidence |
|---|---|---|
| 1 | Two admins did 1,977 of the 2,117 user changes since 1 Nov 2026, almost all pay run work | `core.audit_log`, read 15 Dec 2026 |
| 2 | `W-114.37` gives the home view; payroll has no tiles in it | `W-114-37-helper-opens-with-role-menu.md` |

## The tiles

One `AiHomeTileProvider` in `payroll`. Each tile is given only to a caller holding the action named.

| Tile | Count and hint | Action | Click |
|---|---|---|---|
| "Run <month> payroll" | The number of `W-114.35` checks found for the month after the last PAID run; hint "3 to check" or "Ready" | `payroll.run.read` | Opens that run, or the pay runs list when there is none |
| "Claims to approve" | Claims SUBMITTED and waiting on the caller | approver | Approvals inbox |
| "Someone is leaving" | Leavers with no settlement (the `LEAVER_NO_SETTLEMENT` check) | settlement read | Final settlement |
| "Revise a salary" | none | salary update | Asks the helper how, which links the Salary tab |
| "Why is someone's pay different?" | none | `payroll.run.read` | Sends the prompt (`payroll.pay_run_changes` when `W-114.36` is built, else the `W-114.21` summary) |

No TDS tile turns anything on: the migrated company keeps TDS off unless the founder says otherwise.

## Backend changes

| Layer | File | Change |
|---|---|---|
| Provider | `payroll/.../ai/PayrollHomeTileProvider.java` | **New** |

## Database changes

None. No table, no Flyway script. Counts only; no amount. `payroll` uses the `core` SPI only.

## Frontend changes

None.

## Tests

| Type | File | Covers |
|---|---|---|
| Unit | `PayrollHomeTileProviderTest` | Each tile with and without its action; counts; an employee gets none |

## Verification

```bash
cd code/backend && ./mvnw -B -pl payroll,app -am verify
```

| Check | Expected | Result |
|---|---|---|
| The command | Passes | not run |
| Payroll officer logs in with a draft run that has two checks | Helper opens; "Run <month> payroll, 2 to check" is first | not run |

## AI helper

This part is the helper's payroll tiles. No pay run step is taken: every tile opens a screen or asks a question (`W-114.21` rule).

## Risks

| Risk | Likelihood | Mitigation |
|---|---|---|
| Counting the checks on every login is slow | Low | Only for callers with `payroll.run.read`; one month |

## Rollback

Revert the commit.

## Implementer tasks

| # | Area | Task |
|---|---|---|
| 1 | `payroll` | Provider, tests |
