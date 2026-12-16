# Feature: The helper opens at login with what it can do for your role

| Field | Value |
|---|---|
| **Feature ID** | `W-114.37` |
| **Owner** | Claude (`dev-claude-w114`) |
| **Apps touched** | `code/backend/core` (`ai/home`), `code/frontend/src/shell/assistant` |
| **Related gaps** | none in `GAP_INVENTORY.md` |
| **Status** | Ready |
| **Blocked by** | nothing |

## Size cap

| Axis | This spec | Limit |
|---|---|---|
| Backend module | `core` | 1 |
| Flyway migration | none | 1 |
| Externally testable behaviour | After login the helper shows "I can help you with" and up to six tiles for the user's role, some with a live count; a click starts that task | 1 |
| Frontend area | `shell/assistant` | 1 |

Size **M**.

## Decisions

| Date | Who | Decision |
|---|---|---|
| 2026-12-15 | founder | Nobody uses the chat and people call the founder. On login the helper should say, by role, what it can help with, and the user selects and starts |
| 2026-12-15 | founder | There must be a bubble on the helper button that gets noticed |
| this spec | Claude | It opens by itself at most once a day, and only when a tile has something waiting. Otherwise a small bubble on the button for 8 seconds |
| this spec | Claude | "Seen today" is kept in the browser, not in the database |

## Problem

| # | Today | Evidence |
|---|---|---|
| 1 | The helper is a plain button; nothing shows until it is clicked | `code/frontend/src/shell/assistant/AssistantLauncher.jsx` (the `FloatButton`) |
| 2 | Starter chips exist, by permission, but only inside the opened drawer | `code/frontend/src/shell/assistant/AssistantEmptyState.jsx:17-19`, `code/backend/core/src/main/java/com/infinevo/core/ai/starter/AiStarterService.java:39` |
| 3 | Live: 16 questions ever from 4 people, none after 1 Dec 2026, in a company of 37 logins | `core.ai_message`, read 15 Dec 2026 |

## Behaviour

`GET /api/v1/ai/home` (`core.ai.use`):

| Field | Rule |
|---|---|
| `tiles` | Up to six `{id, label, count, hint, kind, prompt, route}` |
| Source 1 | Tiles from `AiHomeTileProvider` beans (new SPI in `core`; modules add their own, as with tools). Each provider checks the caller's actions itself |
| Source 2 | The caller's starters from `AiStarterService`, to fill up to six |
| Order | Tiles with `count > 0` first, largest first; then the rest |
| `kind` | `OPEN_SCREEN` (go to `route`) or `ASK` (send `prompt`) |
| `attention` | Sum of the counts |

Core's own tiles in this part:

| Tile | Count | Who |
|---|---|---|
| "Approve requests" | Items waiting in the caller's approvals inbox | Anyone with an inbox item |
| "Why can't I see something?" | none | Everyone (`W-114.31`, when built) |

**Screen**

| Case | What the user sees |
|---|---|
| `attention > 0`, first load of the day | The drawer opens on a home view: "I can help you with" and the tiles. A red count sits on the button |
| `attention = 0`, first load of the day | A bubble by the button for 8 seconds: "I can help with leave, payslips and more", then just the button |
| Later the same day | Button only, with the red count if any |
| Phone | Bubble and count only; never opens by itself |
| A tile click | Goes to the screen, or sends the prompt as a normal message |

"First load of the day" is a `localStorage` key per user and date. A "Don't open by itself" link in the home view sets a second key.

## Backend changes

| Layer | File | Change |
|---|---|---|
| SPI | `core/.../ai/home/AiHomeTileProvider.java`, `AiHomeTile.java` | **New** |
| Service, controller | `core/.../ai/home/AiHomeService.java`, `AiHomeController.java` | **New** |
| Provider | `core/.../ai/home/ApprovalsHomeTileProvider.java` | **New** |

## Database changes

None. No table, no Flyway script, no money value. Stays in `core`.

## Frontend changes

| File | Change |
|---|---|
| `shell/assistant/AssistantHome.jsx` | **New**: the tiles |
| `shell/assistant/AssistantLauncher.jsx` | Count badge, bubble, open-once-a-day rule |
| `shell/assistant/AssistantDrawer.jsx` | Shows the home view for an empty chat |
| `shell/assistant/assistantService.js` | `getHome()` |

## Tests

| Type | File | Covers |
|---|---|---|
| Unit | `AiHomeServiceTest` | Order, cap of six, starters fill the rest, a provider that throws is skipped |
| Unit | `ApprovalsHomeTileProviderTest` | Count; no tile at zero |
| Unit | `AssistantLauncher.test.jsx` | Opens once a day when attention > 0; bubble at zero; never on phone; "don't open" respected |
| e2e | per-role suite (CI) | The home view does not cover the first click of each existing role test |

## Verification

```bash
cd code/backend && ./mvnw -B -pl core,app -am verify
cd code/frontend && npm test -- assistant
```

| Check | Expected | Result |
|---|---|---|
| Both commands | Pass | not run |
| Manager with two requests waiting logs in | Helper opens: "Approve requests (2)" first; click goes to the inbox | not run |
| Employee with nothing waiting logs in | Bubble for 8 seconds, then the button | not run |

## AI helper

This part is the helper's front door. No new tool or article. Every later spec with a count worth showing adds an `AiHomeTileProvider`.

## Risks

| Risk | Likelihood | Mitigation |
|---|---|---|
| It annoys people | Medium | Once a day, only with something waiting, and a "don't open" link |
| It breaks e2e tests by covering the page | Medium | The e2e login helper sets the "seen today" key |

## Rollback

Revert the commit.

## Implementer tasks

| # | Area | Task |
|---|---|---|
| 1 | `core` | SPI, service, controller, approvals tile, tests |
| 2 | frontend `shell/assistant` | Home view, badge, bubble, tests; e2e login helper |
