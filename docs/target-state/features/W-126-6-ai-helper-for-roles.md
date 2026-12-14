# Feature: AI helper for roles

| Field | Value |
|---|---|
| **Feature ID** | W-126.6 |
| **Owner** | krushna |
| **Apps touched** | core backend (`ai/action`, `ai/help`), frontend (`src/shell/assistant`) |
| **Status** | Ready |
| **Approved by** | Founder, in chat 2026-12-14 |
| **Depends on** | W-126.1 (clone, archive, escalation guard), W-114.8 (propose / Confirm) |
| **Build order** | New (founder 2026-12-14); after W-126.5 on `configurable-roles` |
| **Flyway** | none |
| **Size** | S |

## 1. Problem

W-126.1 to .5 made roles editable, but the AI helper can only explain the caller's own role. It cannot list the company's roles, and it cannot create, clone, change or archive a role. That breaks the founder's rule that every admin screen gets its AI part (2026-11-27).

| Today | Evidence |
|---|---|
| The only role tool is the caller's own role guide, with no action codes and no other roles' permissions | `code/backend/core/src/main/java/com/infinevo/core/ai/help/RoleGuideAiToolProvider.java:35-48` |
| Role changes exist only as REST endpoints, each gated by `core.role.manage` | `code/backend/core/src/main/java/com/infinevo/core/authz/RoleController.java:38-71` |
| The service already has create, clone, update, delete-or-archive and the escalation guard | `code/backend/core/src/main/java/com/infinevo/core/authz/RoleService.java:29-47`, `RoleServiceImpl.requireCallerHoldsActions` |
| The pattern to copy: a tool proposes, an executor runs at Confirm, and the payload holds codes, never ids | `core/ai/action/UserInviteToolProvider.java:36-45`, `core/ai/action/UserInviteExecutor.java:25-35` |

## 2. Scope

**In scope**

| Tool / action | Kind | Needs | Does |
|---|---|---|---|
| `core.list_roles` | read tool | `core.role.read` | Lists the company's active roles: name, whether it is locked, how many people hold it, and its permissions **as names** (`reference.action.name`). With `role` given, returns that one role's full permission list. `includeArchived` flag. |
| `core.propose_role_create` → executor `core.role.create` | Confirm | `core.role.manage` | New role from a name and permissions named in words. Optional `copyFrom`: a role named in words is cloned (`RoleService.clone`), then the listed permissions are added or removed in the same Confirm. |
| `core.propose_role_update` → executor `core.role.update` | Confirm | `core.role.manage` | Adds and/or removes named permissions on an editable role. Renaming is allowed. |
| `core.propose_role_archive` → executor `core.role.archive` | Confirm | `core.role.manage` | Calls `RoleService.delete`. The card says "deleted" when nobody holds the role, or "archived, N people keep it" when people do. |

**Rules, checked both at propose and again at Confirm**

- Roles are named by name or code. The locked roles `platform-admin`, `tenant-admin` and `employee` are refused for update and archive, with the message "This role is locked."
- Permission names are matched against the action catalogue. No match, or more than one match, returns the choices to the model; no guessing.
- A permission the caller does not hold is refused at propose with the list of what is missing. At Confirm, the service's `ActionNotHeldException` ends the action `FAILED` with the same list. Tenant admins pass, as in the service.
- Platform-only actions (`core.tenant.*` provisioning) are never offered.
- The payload holds role codes and action codes only, never ids. The role is looked up again at Confirm, so a role archived in between ends `FAILED`.
- The card shows every permission being added or removed by its name, plus the holder count ("12 people hold this role. They get the change at their next page load.").

**Out of scope**

- Assigning roles to people: the W-114.28 invite tool and the Users screen already cover it.
- Approval-step role queues (W-126.5): no AI action.
- Bulk changes across several roles in one Confirm.

## 3. Flow

```
admin: "make a Junior payroll role like Payroll officer but without pay amounts"
 --> core.propose_role_create {name, copyFrom: "payroll-officer", remove: ["View pay run amounts"]}
 --> Confirm card (name, copied from, each removed permission, 0 holders)
 --> Confirm --> RoleCreateExecutor --> RoleService.clone + RoleService.update (one transaction)
 --> link "Open roles" --> /roles
```

## 4. Backend changes

| Layer | File | Change |
|---|---|---|
| Read tool | `core/ai/action/RoleToolProvider.java` | new: `core.list_roles` and the three propose tools; the shared lookup of a role by name or code and of a permission by name |
| Executors | `core/ai/action/RoleCreateExecutor.java`, `RoleUpdateExecutor.java`, `RoleArchiveExecutor.java` | new; `requiredAction()` = `core.role.manage`; `requiresEmployeeProfile()` = false, as in `UserInviteExecutor` |
| Service | `core/authz/RoleService.java` | no change; executors call `create`, `clone`, `update`, `delete` |
| Help | `core/src/main/resources/help/articles/roles.md` | add an "Ask the AI helper" section with three example requests |
| Starters | `core/ai/starter/AiStarterRegistry.java` | one starter for `core.role.manage` holders: "Make a new role from an existing one" |
| Tests | `RoleToolProviderTest`, `RoleExecutorsTest`, `RoleAiActionIT` | see §9 |

No new endpoint: the tools run through the existing assistant and `AiActionController`.

## 5. Frontend changes

| File | Change |
|---|---|
| `src/shell/assistant/actionLinks.js` | `core.role.create`, `core.role.update`, `core.role.archive` → `/roles`, label "Open roles" |
| `src/shell/assistant/actionLinks.test.js` | the three rows |

## 6. Database changes

None. The action kinds live in code, like `core.user.invite` (`UserInviteExecutor.java:35`).

## 7. Standing rules

| Rule | Impact |
|---|---|
| `tenant_id` and RLS on new tables | Creates no table |
| Flyway | No schema change |
| Money | No money |
| Index on `tenant_id` | No new query beyond the existing `RoleRepository` and `RoleActionRepository` ones |
| Expand / contract | Nothing destructive. Archive is a soft delete (W-126.1) |
| Module boundaries | All in `core` |

## 8. Gaps overlapped

None in `GAP_INVENTORY.md`. It builds on W-126.1's escalation guard, which is not re-implemented here.

## 9. Verification

```
cd code/backend && mvn -pl core test -Dtest='RoleToolProviderTest,RoleExecutorsTest,RoleAiActionIT,AiStarterRegistryTest,HelpArticlesMatchTheMenuTest'
```
Expected: green, covering these cases:
- `core.list_roles` without `core.role.read` returns "not allowed"; with it, it returns names and holder counts and no UUID anywhere in the output.
- Propose-create with `copyFrom: "Payroll officer"`, removing "View pay run amounts": after Confirm, the new role has the officer's actions minus `payroll.run.view_amounts`, and the source role is unchanged.
- An HR caller given `core.role.manage` but not `payroll.salary.manage` proposes a role with "Manage salaries": refused at propose, listing it. The same case forced past propose ends `FAILED` at Confirm with `ActionNotHeldException`.
- Propose-update or propose-archive on `tenant-admin` is refused: "This role is locked."
- Archiving a role held by 2 people: the card says "archived, 2 people keep it"; after Confirm, `archived_at` is set and both still hold it.
- A role archived between propose and Confirm ends `FAILED` with "The role … is no longer there."
- A permission name that matches two actions returns both choices, and no proposal is made.

```
cd code/frontend && npm test -- actionLinks
```
Expected: green; the three new action codes link to `/roles`.

Hand check on Azure dev, as the tenant admin of "Infinevo Test Co": ask "make a Junior payroll role like Payroll officer but it can't see pay amounts". Confirm, then open `/roles`: the role is there without "View pay run amounts".

## 10. AI helper

This part **is** the AI helper for W-126: one read tool and three Confirm actions, each under the caller's own permission, plus the help article update. The W-114 rules hold: no id goes to the model, role names typed by the company are wrapped as other people's text, and nothing changes until Confirm.
