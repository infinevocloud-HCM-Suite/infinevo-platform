# Feature: AI helper reads any screen's data the user may open

| Field | Value |
|---|---|
| **Feature ID** | `W-114.30` · `CORE-AI` |
| **Owner** | Claude (`dev-claude-w114`) |
| **Apps touched** | `code/backend/shared` (one annotation), `code/backend/core` (`ai/read`), one test in `code/backend/app`, the `@AiRead` / `@AiHidden` marks on every GET controller method in `core`, `hrms`, `payroll`, `shared` |
| **Related gaps** | none in `GAP_INVENTORY.md` |
| **Status** | Ready |
| **Blocked by** | nothing. `W-114.24` (token counts) is better built first, so the extra rounds this part causes show in the cost |

## Size cap

| Axis | This spec | Limit |
|---|---|---|
| Backend module | `core` holds the tool. The other modules only gain a one-line annotation on their GET methods, no logic | 1 |
| Flyway migration | none | 1 |
| Externally testable behaviour | The helper answers from any list or "my" screen the user may open, with no hand-written tool for it | 1 |
| Frontend area | none | 1 |

Size **M**. The annotation sweep touches many files but is one line each and is forced by a test.

## Decisions

| Date | Who | Decision |
|---|---|---|
| 2026-12-01 | founder | Give the helper the application's own read APIs as tools, called as the signed-in user, so whatever is built later is covered. Not the database |
| this spec | Claude | **Opt-in, forced.** Every `@GetMapping` must carry `@AiRead("description")` or `@AiHidden("reason")`. A test fails the build on a GET with neither, so a new feature cannot be forgotten, and nothing is offered by accident |
| this spec | Claude | Called **in-process** on the controller bean, so `RequiresActionAspect` and `RequiresModuleAspect` run exactly as for the screen (`code/backend/shared/src/main/java/com/infinevo/shared/authz/RequiresActionAspect.java:34`, `.../entitlement/RequiresModuleAspect.java:37`). No HTTP loopback, no second token |
| this spec | Claude | **No path id in this part.** Only GETs without a `{variable}` in the path are eligible (about 145 of 223 GETs). The model never sees an id (`AiToolResults.withoutIds`, `code/backend/core/src/main/java/com/infinevo/core/ai/AiToolResults.java:29`), so it could not fill one. Id handles are a later part if wanted |
| this spec | Claude | springdoc is **not** in the build (no match in any `pom.xml`). The catalogue is read from Spring's own `RequestMappingHandlerMapping` and the two annotations; no new dependency |

## Problem

| # | Today | Evidence |
|---|---|---|
| 1 | Every helper answer needs a hand-written tool. Of 223 GET endpoints, the helper reaches about 40 | `@GetMapping` count over `code/backend/*/src/main`; tool providers under `core/ai`, `hrms/ai`, `payroll/ai` |
| 2 | Each new feature must add its own tool or the helper cannot answer about it | `/plan-feature` step 9a |
| 3 | Example: Antoday's empty self-service portal. No tool reads his own employee record | `core.my_*` tools in `CoreAiToolProvider.java:166-306` |

## The rules

| # | Rule |
|---|---|
| R1 | One tool, `core.read_screen_data`. Input: `{ endpoint, params }`. `endpoint` must be one of the names the caller was offered |
| R2 | Offered to a caller only the endpoints where they hold the method's `@RequiresAction` (or one of `anyOf`) and the module, checked as `AiToolRegistry.mayUse` does (`AiToolRegistry.java:130-140`). The list goes into the tool's description for that caller; at most 60, by the caller's menu order |
| R3 | Eligible: `@AiRead`, GET, no path variable, returns JSON (not `byte[]`, `Resource`, `StreamingResponseBody`, a CSV/XLSX/PDF/TXT type). Parameters are `@RequestParam` of text, number, boolean, date, enum, or `Pageable` |
| R4 | Never eligible, whatever the mark: platform-admin endpoints (`/api/v1/tenants`, `/api/v1/admin/**`, impersonation), audit, file and document downloads, bank files, statutory return files, Form 16 and Form 138 files, anything under `/api/v1/ai/**`. A fixed deny-list in `AiReadCatalogue`, tested |
| R5 | The call runs on the controller bean (the Spring proxy), in the same thread, so the tenant, user and act-as state are the request's own. Act-as never reaches here (`AiActAsGuard`, W-114.13b) |
| R6 | The result is serialised with the app's `ObjectMapper`, then `AiToolResults.withoutIds`, then `AiMaskingFilter.mask(JsonNode)` (`AiMaskingFilter.java:74`), then cut to 20 list rows and 8,000 characters with `"truncated": true` |
| R7 | Free text another person wrote (reasons, comments, notes) is wrapped by `AiUntrustedText`. The `@AiRead` mark names those fields: `@AiRead(value = "...", untrusted = {"reason", "comment"})` |
| R8 | A `403`, `404` or validation error answers a plain sentence, never the error body or an id |
| R9 | Read only. A GET that writes (for example `SetupChecklistService.getChecklist`, which adds rows: `W-114.16`) is marked `@AiHidden` unless the write is harmless and said so in its description |
| R10 | Hand-written tools stay. They win where they exist: the system prompt says "use a named tool when one fits; `core.read_screen_data` is the fallback" |

## Backend changes

| Layer | File | Change |
|---|---|---|
| Annotation | `shared/.../ai/AiRead.java`, `AiHidden.java` | **New.** `AiRead(String value, String[] untrusted)`; `AiHidden(String value)`. In `shared` so every module can mark its own controllers without naming `core` |
| Catalogue | `core/.../ai/read/AiReadCatalogue.java` | **New.** At startup walks `RequestMappingHandlerMapping`, keeps rules R3–R4, names each `module.path_words` (e.g. `core.me_employee`). Startup fails on two equal names |
| Tool | `core/.../ai/read/ReadScreenDataToolProvider.java` | **New.** `core.read_screen_data`, `requiredAction` `core.ai.use`. Builds its description per caller (R2); runs R5–R8 |
| Invoker | `core/.../ai/read/AiReadInvoker.java` | **New.** Converts `params` to the method's arguments with Spring's `ConversionService`; rejects unknown or missing required params; calls the bean method |
| Prompt | `core/.../ai/AiSystemPrompt.java` | Rule R10 |
| Marks | every `@GetMapping` method in `core`, `hrms`, `payroll`, `shared` | `@AiRead("…")` with one plain sentence, or `@AiHidden("…")` |

No new HTTP endpoint.

## Database changes

None. No table, no Flyway script, no money value. Stays in `core`; other modules depend only on two annotations in `shared`.

## Frontend changes

None. **Routes added:** none.

## Tests

| Type | File | Covers |
|---|---|---|
| Test | `app/src/test/.../ai/EveryGetIsMarkedTest.java` | Every `@GetMapping` in the running app has exactly one of `@AiRead` / `@AiHidden` with non-blank text. **This is the guard that keeps new features covered** |
| Test | `app/src/test/.../ai/AiReadDenyListTest.java` | No deny-listed path (R4) and no file-returning method is in the catalogue, even when marked `@AiRead` |
| Unit | `core/src/test/.../ai/read/AiReadCatalogueTest.java` | Path variables excluded; names unique and within 64 wire characters; parameters typed |
| Unit | `core/src/test/.../ai/read/ReadScreenDataToolProviderTest.java` | Offered list follows the caller's actions and modules; an endpoint not offered is refused before any call; result has no id and masked PAN; 20-row and 8,000-character caps; error bodies never returned |
| Integration | `app/src/test/.../ai/ReadScreenDataIT.java` | As an employee: own leave requests come back; the HR-only list is not offered and, when forced, answers "not permitted" from the aspect; tenant B's rows never appear; payroll endpoint refused for a customer without Payroll |

**Break the guard once:** add a GET with no mark and see `EveryGetIsMarkedTest` fail.

## Verification

```bash
cd code/backend && ./mvnw -B -pl shared,core,hrms,payroll,app -am verify
```

| Check | Expected | Result |
|---|---|---|
| The command | Passes | not run |
| Employee asks "show my WFH requests" with the named tool removed | Answer from `core.read_screen_data`, own rows only | not run |
| HR asks "which leave requests are pending?" | Answer from the HR list endpoint | not run |
| Employee asks the same | The endpoint is not offered; the helper says they cannot see it | not run |
| Log of that request | Endpoint name only; no params, no result | not run |

## AI helper

This part is the AI helper: it brings a read tool for every eligible screen, now and later. Writes stay behind Confirm cards; no pay run step.

## Risks

| Risk | Likelihood | Mitigation |
|---|---|---|
| A GET marked `@AiRead` returns more than its screen shows (another person's PAN, salary) | Medium | It is the same data the user already gets on screen; masking R6 still applies; the reviewer reads each `@AiRead` mark on a payroll endpoint |
| A prompt-injected question makes the model call many endpoints | Medium | Five rounds per question (W-114.4); per-user rate limit; read only |
| More tokens per answer | Certain | Caps in R6; shown by `W-114.24` |
| A GET that writes is marked readable | Low | R9; reviewer checks; the test can't detect it |

## Rollback

Revert the commit. The marks are inert without the tool.

## Implementer tasks

| # | Area | Task |
|---|---|---|
| 1 | `shared` | `@AiRead`, `@AiHidden` |
| 2 | `core` | Catalogue, invoker, tool, prompt rule, unit tests |
| 3 | `core`, `hrms`, `payroll`, `shared` | Mark every GET method |
| 4 | `app` | `EveryGetIsMarkedTest`, `AiReadDenyListTest`, `ReadScreenDataIT` |
