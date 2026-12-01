# Feature: AI helper explains why a user cannot see something

| Field | Value |
|---|---|
| **Feature ID** | `W-114.31` · `CORE-AI` |
| **Owner** | Claude (`dev-claude-w114`) |
| **Apps touched** | `code/backend/core` (`ai/help`, one help article) |
| **Related gaps** | none in `GAP_INVENTORY.md` |
| **Status** | Ready |
| **Blocked by** | nothing |

## Size cap

| Axis | This spec | Limit |
|---|---|---|
| Backend module | `core` | 1 |
| Flyway migration | none | 1 |
| Externally testable behaviour | A user asks "why can't I see my self-service?" and gets the real cause and who can fix it | 1 |
| Frontend area | none | 1 |

Size **S**.

## Decisions

| Date | Who | Decision |
|---|---|---|
| 2026-12-01 | founder | After Antoday Sinha (P001, migrated company) found My self-service empty: the helper should be able to say why |
| this spec | Claude | A named tool, not `W-114.30`: the causes are spread over the employee record, the roles and the licence, and no single screen shows them |
| this spec | Claude | The tool reads; it never turns the switch on. HR turns it on in the employee's Overview tab |

## Problem

| # | Today | Evidence |
|---|---|---|
| 1 | With the portal switch off, the portal answers an empty list with no message | `code/backend/core/src/main/java/com/infinevo/core/portal/PortalPanelService.java:56-59` |
| 2 | With no linked employee, the menu item is hidden, also with no message | `code/backend/core/src/main/java/com/infinevo/core/navigation/NavigationService.java:370` |
| 3 | No help article covers either case; the switch is only mentioned for a new employee | `code/backend/core/src/main/resources/help/articles/add-employee.md:16` |

## The tool

| Tool | Input | Returns | `requiredAction` |
|---|---|---|---|
| `core.my_access_check` | — | `{ employeeLinked, employeeNumber, employeeStatus, portalEnabled, portalPanels, roles, modules, whoCanFix, causes }` | `core.ai.use`; `needsEmployee` **false**, so it works for a login with no record |

| Field | Rule |
|---|---|
| `employeeLinked` | `EmployeeService.currentEmployee().isPresent()` (`EmployeeServiceImpl.java:345`) |
| `employeeStatus` | `ACTIVE`, `TERMINATED`, … from the record |
| `portalEnabled` | The record's switch (`EmployeeResponse.portalEnabled`) |
| `portalPanels` | Number of panels `PortalPanelService.getPanels()` gives the caller |
| `roles` | Role names, as `core.my_role_guide` gives them |
| `modules` | `HRMS`, `PAYROLL` held by the customer |
| `causes` | Closed list, in this order: `NO_EMPLOYEE_RECORD`, `EMPLOYEE_TERMINATED`, `PORTAL_SWITCH_OFF`, `MODULE_NOT_HELD`, `NO_PANELS_FOR_ROLES`, or `NONE` |
| `whoCanFix` | `YOU` when the caller holds `core.employee.update`; otherwise `HR` |
| No ids | No employee id, user id or tenant id |

**Help article** `help/articles/self-service-missing.md`: the causes above in plain words, and for HR the steps "Employees › the employee › Overview › Edit › Portal enabled". Checked by `HelpArticlesMatchTheMenuTest`.

**Prompt rule** in `AiSystemPrompt`: "When the user cannot see a screen or it is empty, call `core.my_access_check` and explain the causes it returns. Do not guess other causes."

**Starter** in `AiStarterRegistry`: "Why can't I see my self-service?", every role, kept only when the tool is offered.

## Backend changes

| Layer | File | Change |
|---|---|---|
| Tool | `core/.../ai/help/AccessCheckToolProvider.java` | **New** |
| Content | `core/src/main/resources/help/articles/self-service-missing.md` | **New** |
| Prompt | `core/.../ai/AiSystemPrompt.java` | One rule |
| Starter | `core/.../ai/starter/AiStarterRegistry.java` | One starter |

## Database changes

None. No table, no Flyway script, no money value. Stays in `core`.

## Frontend changes

None.

## Tests

| Type | File | Covers |
|---|---|---|
| Unit | `core/src/test/.../ai/help/AccessCheckToolProviderTest.java` | Each cause on its own; switch off gives `PORTAL_SWITCH_OFF`; no record gives `NO_EMPLOYEE_RECORD` and still answers; `whoCanFix` both ways; no id in the result |
| Test | `HelpArticlesMatchTheMenuTest` (existing) | The new article names real screens |

## Verification

```bash
cd code/backend && ./mvnw -B -pl core,app -am verify
```

| Check | Expected | Result |
|---|---|---|
| The command | Passes | not run |
| Login with portal switch off asks "why is my self-service empty?" | "Your record P001 has portal access turned off. You have the HR role, so you can turn it on: Employees › P001 › Overview › Edit › Portal enabled." | not run |
| Login with no employee record | "Your login is not linked to an employee record. HR links it on the employee's page." | not run |

## AI helper

This part is the AI helper: one read tool, one help article, one starter.

## Risks

| Risk | Likelihood | Mitigation |
|---|---|---|
| A new cause is added to the portal later and the tool does not know it | Medium | `portalPanels` is reported anyway; a zero with cause `NONE` makes the helper say "unknown, ask HR" |

## Rollback

Revert the commit.

## Implementer tasks

| # | Area | Task |
|---|---|---|
| 1 | `core` | Tool, article, prompt rule, starter, tests |
