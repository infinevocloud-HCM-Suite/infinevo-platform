# Feature: Exit process

| Field | Value |
|---|---|
| **Feature ID** | `W-103` · `HRMS-EXIT` |
| **Owner** | Claude (`dev-claude-w103`); first drafted by krushna on `feature/w91-w103-w94-specs` |
| **Apps touched** | `code/backend/hrms`, `code/backend/core`, `code/backend/payroll`, `code/backend/migration`, `code/frontend` (`src/hrms/exit`, `src/payroll/settlement`, `src/core/approvals`) |
| **Needs** | `W-90` full and final settlement (on `main`, `c90e4dd7`); `W-91` gratuity (on `main`, `f56e5eb9`) |
| **Needed by** | `W-111` asset tracking (adds the asset warning to one clearance item) |
| **Status** | Ready |
| **Blocked by** | nothing |

This file replaces krushna's draft. That draft had `hrms` call `payroll` directly, which `maven-enforcer` refuses (`hrms/pom.xml:93-97`). It also used `V199`, which is taken, and sign-off roles (IT, Finance, Admin) that do not exist. It had no letters, no `TERMINATED` step, no AI part, and no tests, risks or rollback.

| Part | What it delivers |
|---|---|
| `W-103.1` | The exit and its approval: the employee resigns or HR records an exit; the manager agrees the last day; HR confirms |
| `W-103.2` | The clearance checklist and the exit settings screen |
| `W-103.3` | The leaving day: HR marks the employee `TERMINATED` from the day after the last working day |
| `W-103.4` | The link to the final settlement: payroll fills its start form from the exit, and HRMS learns when the settlement is paid |
| `W-103.5` | The experience letter and the relieving letter |
| `W-103.6` | The screens, the portal tab and the AI helper |

### Size cap

| Part | Backend modules | Migrations | Frontend area | One testable behaviour |
|---|---|---|---|---|
| `.1` | `core`, `hrms` | `hrms/V288`, `core/V289` | — | Resign, agree, confirm, withdraw and cancel through the API |
| `.2` | `core`, `hrms` | `hrms/V290`, `core/V291` | — | Clearance rows built at confirmation, ticked or waived, and a notice sent when all are done |
| `.3` | `core`, `hrms` | none | — | HR presses "Mark as left" on the exit page, from the day after the last working day; the exits list shows who is due |
| `.4` | `core`, `hrms`, `payroll` | none | `src/payroll/settlement` | Starting a settlement fills in from the exit; `hrms` sees the settlement's state |
| `.5` | `hrms` | none | `src/hrms/exit` (letter view) | Each letter opens only when its rule allows |
| `.6` | `core`, `hrms`, `payroll` | none | `src/hrms/exit`, `src/core/approvals` | Every screen opens from the sidebar; the AI tools answer and propose |

---

## 1. Problem

Nothing on `main` handles a person leaving. HR marks someone `TERMINATED` by hand from the employee page (`TerminateModal.jsx:11-15`), with no resignation, no agreed last day, no clearance and no letters. `W-90` left two jobs to this ticket: marking the leaver `TERMINATED`, and the relieving letter after the settlement is paid (`W-90` §2 decision 10).

## 2. Founder decisions (2026-12-01/02)

| # | Decision |
|---|---|
| 1 | An exit starts in two ways. The employee resigns online from `/me`. HR can record any exit: a resignation received on paper, termination, retirement, death or disablement. These are the five `W-90` reasons (`SettlementReason.java`) |
| 2 | Resignation approval: the reporting manager agrees the last working day first, then HR confirms. HR acts alone when there is no manager. The employee may withdraw before HR confirms |
| 3 | Clearance checklist: HR and the tenant admin tick every item. The reporting manager ticks the handover item. The company edits its own list of items on a settings screen. Any item can be waived with a reason. There are no new roles. `W-111` adds an asset warning later; this ticket leaves a hook only |
| 4 | Two letters: experience letter and relieving letter, in standard wording (§8). The signatory's name and title are a company setting (default: HR). The experience letter is available from the last working day. The relieving letter is available once the `W-90` settlement is `PAID`. HR can open either at any time after that, and the employee can download their own from the portal |
| 5 | The employee becomes `TERMINATED` when HR marks them as left, from the day after the last working day (founder 2026-12-02: HR marks it, no nightly job) |
| 6 | The final settlement starts from the exit, with the last working day, notice date, reason and notice days filled in. `hrms` must never reference `payroll` |
| 7 | AI helper: how-to answers, an exit status tool for HR, the employee's own status, and starting or recording an exit behind **Confirm**. It never confirms, approves or terminates on its own |
| 8 | Permissions use the action catalogue. HR and the tenant admin manage exits. A manager approves for their own reports. An employee handles their own |
| 9 | Flyway from `V288`. New tables carry `tenant_id` and the standard RLS policy |
| 10 | Notifications use the existing mechanism, with no new infrastructure |

**Rules proposed by this spec. Each needs a yes from the founder:**

| # | Rule | Why |
|---|---|---|
| P1 | The employee can withdraw only while the exit is `SUBMITTED` or `WAITING_HR`. After HR confirms, only HR can cancel it | Once confirmed, clearance and payroll have started |
| P2 | HR can confirm while the exit is still `SUBMITTED`. This overrides a manager who has not answered, and the manager's step is cancelled with "Confirmed by HR" | Stops an exit waiting forever on a manager |
| P3 | The manager cannot refuse a resignation. "Reject" in the inbox records "Manager does not agree" with the comment, and the exit moves on to HR, who decides | A resignation cannot lawfully be refused; only the date is in question |
| P4 | An exit HR records on the screen is confirmed straight away, with no manager step. An exit recorded through the AI helper waits in `WAITING_HR` for HR to confirm it on the screen | HR is the confirming party. The helper never confirms (decision 7) |
| P5 | Confirming stores the last working day on the exit. `core.employee.termination_date` is written when HR marks the employee as left, together with `TERMINATED` | `core` refuses a termination date unless the status is also `TERMINATED` (`EmployeeServiceImpl.java:619-621`) |
| P6 | The experience letter for reason `TERMINATION` leaves out the line that praises the employee | Indian practice. A letter praising someone dismissed for cause is a liability |
| P7 | No relieving letter is issued for reason `DEATH`. The experience letter can be given to the family; for `DEATH` it has neither the praise line nor the "We wish ... every success in the future" line (founder rule P7 extended by Claude: no wish line for `DEATH`; flag to founder) | A relieving letter is addressed to the person relieved; a wish for the future does not fit a letter about someone who has died |

## 3. How it works

```
Employee --> /me "Resignation": last working day (suggested), note --> SUBMITTED
         --> has a manager?  yes: an EXIT approval step to the manager (APPROVAL_PENDING)
                             no : WAITING_HR straight away (APPROVAL_PENDING to HR)
Manager  --> exit page or approvals inbox: agree, may change the last day, with a note --> WAITING_HR
HR       --> exit page: confirm the last day and notice days --> CONFIRMED
         --> clearance rows built from the company's list; employee told (APPROVAL_DECIDED)
HR, admin, manager (handover) --> tick or waive items --> all done: EXIT_CLEARED to HR, admin, payroll
HR, Mark as left (from the day after the last day) --> employee TERMINATED, termination date = last day --> LEFT
Payroll  --> Start settlement: fields filled from the exit (W-90 unchanged otherwise)
Letters  --> experience from the last day; relieving once the settlement is PAID
```

| Rule | Behaviour |
|---|---|
| Exit states | `SUBMITTED` (waiting for the manager) → `WAITING_HR` → `CONFIRMED` → `LEFT`. `WITHDRAWN` and `CANCELLED` are final. Clearance progress is a fact on the exit (`clearance_completed_at`), not a state |
| One live exit | At most one exit per employee whose state is not `WITHDRAWN` or `CANCELLED`. A partial unique index enforces it, and a second exit is `409` |
| Who sets a state | Always the server. No request carries a status, an approver or a "who" |
| Employee resigns | Reason is `RESIGNATION`. Notice date is today, in the tenant's date (`TenantClock.java:60`). The suggested last day is today plus `EmployeeEmployment.noticePeriodDays` (`EmployeeEmployment.java:90`); with none on record, the employee picks a date. The last day must be today or later. The note is optional, at most 2,000 characters. Only `ACTIVE` or `SUSPENDED` employees can resign |
| HR records | Any of the five reasons, for an `ACTIVE`, `SUSPENDED` or already `TERMINATED` employee. Notice date is required for `RESIGNATION` and `TERMINATION`, optional for `RETIREMENT`, and not asked for `DEATH` or `DISABLEMENT`. The exit is saved `CONFIRMED` (P4). For someone already `TERMINATED`, the last day must equal the termination date on record, and the exit is `LEFT` at once |
| Manager step | One `EXIT` approval with one `REPORTING_MANAGER` step, through the core approval engine (`ApprovalService.java:97-121`). It is the same engine and seeding that work-from-home uses (`V186__wfh_approval_two_stages.sql`). With no manager on the day (`ReportingLineService.chainAbove`, `ReportingLineService.java:119`), no approval is started |
| Manager agrees | On the exit page: "Agree", with an optional new last day and note. This decides the step through `ApprovalService.decide`. "Approve" in the inbox agrees with the date as it stands. "Reject" in the inbox records "does not agree" (P3). Both answers move the exit to `WAITING_HR` |
| HR confirms | From `WAITING_HR`, or from `SUBMITTED` (P2). HR sets the last day and may set notice days for this exit. The clearance rows are built, and the employee is told when the exit came from them. A last day before today opens "Mark as left" at once (§3, leaving); HR presses it, nothing runs on its own (decision 5) |
| Withdraw | Employee only, own resignation, while `SUBMITTED` or `WAITING_HR` (P1). The approval instance is cancelled (`ApprovalService.java:522`), so it leaves the manager's inbox |
| HR cancels | Any time before `LEFT`, with a reason. Refused with `409` while a final settlement that is not cancelled exists: "Cancel the final settlement first." The clearance rows stay as a read-only record |
| Last day changed after confirm | HR only, while `CONFIRMED`. When a live settlement exists, the exit page warns "The final settlement uses <date>". Payroll changes its own header (`W-90` §9) |
| Notice shortfall | Shown, never charged here: required notice days minus days from the notice date to the last day. The money is `W-90`'s notice line |
| Dates | Last day not before the joining date and not before the notice date. A notice date HR enters is not after today |

**Leaving (`W-103.3`).**

| Step | Rule |
|---|---|
| Who and when | HR or tenant admin (`hrms.exit.manage`) presses "Mark as left" on the exit page. The button is enabled only for a `CONFIRMED` exit whose last working day is before today in the tenant's date (the person works on their last day). No nightly job (founder 2026-12-02) |
| Reminder | The exits list has a "Due to be marked as left" filter (`GET /api/v1/hrms/exits?due=true`) and count; the exit page shows "Last working day was <date>. Mark as left" |
| Endpoint | `POST /api/v1/hrms/exits/{id}/mark-left` (`hrms.exit.manage`). Before the day after the last working day it is `409` "The employee works until <date>. Mark as left from <date>."; on an exit that is not `CONFIRMED` it is `409` |
| What | One transaction. An employee who is not `TERMINATED` goes through a new core method `EmployeeService.terminate(employeeId, date, reason, remarks, actor)`. It sets `TERMINATED`, `termination_date` = last working day, `termination_reason` = the exit reason, and remarks "Exit process". It publishes `EmployeeTerminatedEvent` as the update path does (`EmployeeServiceImpl.java:276-283`), so payroll's scheduled-earnings listener still fires. An employee already `TERMINATED` is not touched. The exit becomes `LEFT` |
| Twice | A second press on a `LEFT` exit returns 409 "Already marked as left"; optimistic locking stops two at once |
| Sign-in after leaving | `TERMINATED` does not disable the account today. Nothing in `core/user` or `core/authz` reads employment status, and only invitations filter on `ACTIVE` (`EmployeeInvitationRepository.java:45`). The leaver needs the portal for their settlement statement (`W-90` decision 9) and their letters, so the account stays. HR disables it in Users & access when ready (`UserController.java:64`). The "Access removed" item is about company systems, not this account |

## 4. Clearance (`W-103.2`)

| Rule | Behaviour |
|---|---|
| Company list | `hrms.exit_checklist_item`, edited on the Exit settings screen: title, description, "the manager may tick this", active, order. An item in use is switched off, never deleted |
| Default items | Seeded for every tenant, each with a fixed `code`: `ASSETS_RETURNED` "Company assets returned", `ID_CARD_RETURNED` "ID card returned", `ADVANCES_CLEARED` "Advances and loans cleared", `ACCESS_REMOVED` "System access removed", `HANDOVER_DONE` "Work handed over" (manager may tick), `EXIT_INTERVIEW` "Exit interview held" |
| Built when | At confirmation. The active items are copied into `hrms.exit_clearance`, as a snapshot. A later change to the list does not touch exits already confirmed |
| Who ticks | Holders of `hrms.exit.manage` (HR, tenant admin) tick, waive or reopen any item. The leaver's reporting manager on the day ticks only items marked "the manager may tick this" |
| States | `PENDING`, `DONE` or `WAIVED`. A waiver needs a reason. A reopen returns the item to `PENDING` and clears `clearance_completed_at` |
| Complete | When no item is `PENDING`, `clearance_completed_at` is set. A company with no active item has nothing to clear: the exit is clear at confirmation, with no notice. `EXIT_CLEARED` is sent once (`clearance_notified`) to HR, the tenant admin and the payroll officer |
| Not blocking | Clearance does not hold back `TERMINATED` (decision 5) or the settlement. The exit page and the settlement start screen show "Clearance pending: N items" |
| `W-111` hook | `W-111` is in `hrms` too. It reads the open assets and shows a warning on the item whose code is `ASSETS_RETURNED`. Nothing is built for it here |

## 5. Link to the final settlement (`W-103.4`)

`hrms` cannot see `payroll`, and `payroll` cannot see `hrms` (`hrms/pom.xml:93-97`, `payroll/pom.xml:87-91`). The two meet through ports in `core`. This is the established pattern: `core` declares a small interface, one module implements it, and the other reads it as an optional bean. `WorkingWeekSource` is declared at `core/lop/WorkingWeekSource.java:10-16`, implemented by `PayScheduleWorkingWeekSource.java:19`, and read through `@Autowired(required = false)` at `WorkingDayBasisCalculator.java:44-45`. `SettlementServiceImpl.java:158-161` reads its optional parts the same way.

| Port (new, `core/exit/`) | Implemented by | Read by | Answers |
|---|---|---|---|
| `ExitReason` (enum) | — | both | `RESIGNATION`, `RETIREMENT`, `TERMINATION`, `DEATH`, `DISABLEMENT`, the same names as `SettlementReason`. Payroll maps with `SettlementReason.valueOf(reason.name())` |
| `ExitFacts.confirmedExit(tenantId, employeeId)` | `hrms` `exit/HrmsExitFacts` | `payroll` | `Optional<ExitSummary>`: exit id, reason, notice date, last working day, required notice days, clearance pending count. Only `CONFIRMED` or `LEFT` exits |
| `FinalSettlementFacts.settlementOf(tenantId, employeeId)` | `payroll` `settlement/SettlementFinalFacts` | `hrms` | `Optional<FinalSettlement>`: status (`DRAFT`, `APPROVED`, `PAID`), the last working day it uses, and paid date, for the latest settlement that is not cancelled (`FnfSettlementRepository.java:22`, `FnfSettlement.java:97`) |

An event was not chosen. `EmployeeTerminatedEvent` already carries the one push this needs (`TERMINATED`). Prefill and the relieving-letter check are questions asked at the moment, which a port answers and an event cannot.

| Change | Where | Behaviour |
|---|---|---|
| Prefill endpoint | `payroll` `SettlementController` | `GET /api/v1/payroll/settlements/exit-facts?employeeId=` (`payroll.settlement.manage`) returns the `ExitSummary`, or `204` when there is none or `hrms` is absent |
| Start and preview | `SettlementServiceImpl.start` and `.preview` (`:164`, `:177`) | Fields the request leaves empty (`lastWorkingDay`, `noticeGivenOn`, `reason`, `requiredNoticeDays`) are filled from `ExitFacts`. A value the request sends wins. The statement notes "Filled from the exit confirmed on <date>" |
| Start screen | `SettlementStart.jsx` | When the employee is picked, or arrives with `?employeeId=`, it calls the prefill endpoint. Only empty fields are filled, with a note "Filled from the exit". It shows "Clearance pending: N items" when that is the case |
| AI start | `SettlementStartExecutor`, `SettlementAiToolProvider.HOW_TO` | The proposal fills the same fields from the exit when the user names none. The how-to text says so |
| Exit page | `hrms` | Shows the settlement's state from `FinalSettlementFacts`. Holders of `payroll.settlement.manage` see a "Start final settlement" link to `/payroll/settlements/new?employeeId=<id>`; everyone else sees "Payroll starts the final settlement" |
| HRMS-only tenant | — | `FinalSettlementFacts` answers empty when the tenant does not hold `PAYROLL` (`EntitlementService.holds`, `EntitlementService.java:46`). The relieving-letter rule then changes (§8) |

## 6. Database changes

| Migration | Part | Change |
|---|---|---|
| `hrms/V288__employee_exit.sql` | `.1` | `hrms.employee_exit` with `tenant_id` and RLS |
| `core/V289__exit_permissions.sql` | `.1` | The five actions and their grants (§7), and the `EXIT` approval definition (one `REPORTING_MANAGER` step) for every tenant. A function, a trigger for new tenants, and a backfill, as in `V284__fnf_permissions.sql` and `V186__wfh_approval_two_stages.sql` |
| `hrms/V290__exit_clearance.sql` | `.2` | `hrms.exit_setting` (one row per tenant: `signatory_name` NULL, `signatory_title` default `'HR'`), `hrms.exit_checklist_item`, and `hrms.exit_clearance`, all with `tenant_id` and RLS. The six default items are seeded by a function, a trigger for new tenants, and a backfill |
| `core/V291__exit_cleared_notification.sql` | `.2` | Adds `EXIT_CLEARED` to the notification event `CHECK`, and to `core.seed_notification_templates` with an in-app and an email template, and runs it for every tenant. Copied step by step from `V146__timesheet_escalation_notification.sql` |

`hrms.employee_exit`: employee, reason (`CHECK` on the five), source (`EMPLOYEE`, `HR`, `AI`), status (`CHECK` on the six), notice date (NULL allowed), requested last day, last working day, required notice days, employee note, manager id at submission, manager decision (`AGREED`, `DISAGREED`) with note and time, approval instance id, confirmed by and at, HR note, cancel reason, cancelled by and at, withdrawn at, left by and at, `clearance_completed_at`, `is_clearance_notified`, `experience_letter_issued_on`, `relieving_letter_issued_on`, audit columns, `version`. Partial unique index `(tenant_id, employee_id) WHERE status NOT IN ('WITHDRAWN','CANCELLED')`. Index `(tenant_id, status, last_working_day)` for the "Due to be marked as left" filter.

`hrms.exit_clearance`: exit id, checklist item id (`ON DELETE SET NULL`), code, title, manager may tick, order, status (`CHECK` on the three), note or waiver reason, done by and at. Index `(tenant_id, exit_id, sort_order)`.

Every table: `tenant_id UUID NOT NULL REFERENCES core.tenant(tenant_id)`, `ENABLE ROW LEVEL SECURITY`, and the `tenant_isolation` policy copied from `payroll/V283__fnf_settlement.sql:83-92`. No money columns. All steps add only, with nothing destructive. Krushna's `V199` is not used.

## 7. Permissions

| Action | Allows | Roles |
|---|---|---|
| `hrms.exit.read` | List and open every exit | platform-admin, tenant-admin, hr |
| `hrms.exit.manage` | Record, confirm, change the last day, cancel, tick and waive, open letters, edit exit settings | platform-admin, tenant-admin, hr |
| `hrms.exit.approve` | Agree to a direct report's exit, open it, tick items the manager may tick. Only for the leaver's own reporting manager on the day, or whoever the approval engine lets decide the exit's open step now (after the 3-day escalation, a reassignment, or as a delegate: `ApprovalService.callerMayDecide`); ticking stays with the reporting manager. The exit page shows Agree only when the server says so (`canAgree` on the exit, with `canConfirm`, `canChange`, `canCancel`) | manager (+ the two admin roles) |
| `hrms.exit.read_own` | The employee's own exit and own letters | employee (+ the two admin roles) |
| `hrms.exit.submit_own` | Resign and withdraw | employee (+ the two admin roles) |

The two admin roles hold every action of a tenant (`V284__fnf_permissions.sql`, comment on the admin rows). Payroll's start screen uses `payroll.settlement.manage`, unchanged.

## 8. Letters (`W-103.5`)

| Rule | Experience letter | Relieving letter |
|---|---|---|
| Available | From the last working day (today ≥ last day, exit `CONFIRMED` or `LEFT`) | Exit `LEFT` and the settlement `PAID`. With no `PAYROLL` module: exit `LEFT` and clearance complete. Never for `DEATH` (P7) |
| Who | `hrms.exit.manage` at any time after; the leaver through `/me` | Same |
| Date on the letter | The day it is first opened, stored on the exit, so every reprint matches | Same |
| Header | Company name from `core.tenant`, read as `SettlementCompanyReader` does. The address of the work location marked `is_filing_address` (`V013__work_location.sql:16`), if any | Same |
| Signatory | `hrms.exit_setting`: name (blank prints no name line) and title (default "HR") | Same |
| Before available | `409` with the reason, e.g. "The relieving letter is ready once the final settlement is paid." | Same |

**Rendering.** There is no PDF library in any backend `pom.xml` or in `frontend/package.json`. Printable documents today are React views printed by the browser: `window.print()` (`MySettlement.jsx:90`), with print-only CSS (`SettlementStatement.jsx:384-392`), and the payslip the same way (`PayslipPage.jsx:99`). The letters follow that pattern. The server returns the letter's facts and paragraphs as JSON, and `ExitLetter.jsx` lays them out with a "Print or save as PDF" button. "Download" means the browser's Save as PDF.

**Experience letter (standard text).** Square brackets mark the parts the server fills or leaves out.

> **EXPERIENCE CERTIFICATE**
>
> Date: [issue date]
>
> TO WHOM IT MAY CONCERN
>
> This is to certify that [full name] (Employee No. [number]) was employed with [company] from [date of joining] to [last working day].
>
> At the time of leaving, [first name] held the position of [designation] in the [department] department. *[Sentence left out when neither is on record; either half left out when that one is missing.]*
>
> During this period we found [first name] sincere and hard-working. *[Left out for `TERMINATION`, P6.]* We wish [first name] every success in the future. *[This whole paragraph is left out for `DEATH`, P7. `DISABLEMENT` keeps it.]*
>
> For [company]
>
> [signatory name]
> [signatory title]

**Relieving letter (standard text).**

> Date: [issue date]
>
> [full name]
> Employee No. [number]
>
> **Subject: Relieving letter**
>
> Dear [first name],
>
> *[`RESIGNATION`]* This is with reference to your resignation dated [notice date]. Your resignation has been accepted, and you are relieved of your duties as [designation] with [company] at the close of working hours on [last working day].
> *[`RETIREMENT`]* On your retirement, you are relieved of your duties as [designation] with [company] at the close of working hours on [last working day].
> *[`TERMINATION`]* Further to the notice dated [notice date] ending your employment, you are relieved of your duties as [designation] with [company] at the close of working hours on [last working day].
> *[`DISABLEMENT`]* You are relieved of your duties as [designation] with [company] at the close of working hours on [last working day].
>
> Your full and final settlement has been completed. *[Only when the company holds Payroll.]*
>
> We thank you for your contribution to [company] and wish you every success in the future. *[For `TERMINATION`: "We wish you every success in the future."]*
>
> For [company]
>
> [signatory name]
> [signatory title]

With no designation on record, "as [designation]" is left out.

## 9. API

Base `/api/v1/hrms/exits`. Every controller is `@RequiresModule(PlatformModule.HRMS)` and uses `@RequiresAction` (as `AttendancePreferenceController.java:33-49` does). Bad input is `400`, a wrong state is `409`, another tenant's id or someone else's report is `404`.

| Method | Path | Action |
|---|---|---|
| `GET` | `/` | `read` (every exit) or `approve` (own direct reports only). Filters: `status`, `open=true` (not yet left), `due=true` (due to be marked as left) |
| `GET` | `/{id}` | `read`, or `approve` for an own report |
| `POST` | `/` | `manage`: record an exit |
| `PUT` | `/{id}` | `manage`: last day, notice date, notice days, reason, note, before `LEFT` |
| `POST` | `/{id}/agree` | `approve`: the leaver's manager. Body: last day (optional) and note |
| `POST` | `/{id}/confirm` | `manage`. Body: last day, notice days (optional), note |
| `POST` | `/{id}/cancel` | `manage`. Body: reason |
| `POST` | `/{id}/mark-left` | `manage`: from the day after the last working day (§3, leaving) |
| `PUT` | `/{id}/clearance/{itemId}` | `manage`, or `approve` for manager-tickable items. Body: `DONE`, `WAIVED` or `PENDING`, and note |
| `GET` | `/{id}/letters/{kind}` | `manage`. `kind` is `experience` or `relieving` |
| `GET` `PUT` | `/api/v1/hrms/exit-settings` | `manage`: signatory |
| `GET` `POST` `PUT` | `/api/v1/hrms/exit-settings/items`, `/items/{id}` | `manage`: the checklist |
| `GET` | `/api/v1/me/exit` | `read_own`: own exit or none, plus the suggested last day |
| `POST` | `/api/v1/me/exit` | `submit_own`: resign. Body: last day, note |
| `POST` | `/api/v1/me/exit/withdraw` | `submit_own` |
| `GET` | `/api/v1/me/exit/letters/{kind}` | `read_own` |
| `GET` | `/api/v1/payroll/settlements/exit-facts?employeeId=` | `payroll.settlement.manage` (§5) |

## 10. Notifications

All go through `NotificationService.compose` (`NotificationService.java:48`), in-app and email, as `TimesheetNotifier.java:96-123` does. A failure is logged and never rolls back the change. HR recipients are every live employee linked to a user holding the role `hr` or `tenant-admin`. This uses the role-to-user-to-employee lookup of `CoreApproverResolver.java:86-101`, taking every member instead of the first.

| When | Event | To |
|---|---|---|
| Employee resigns | `APPROVAL_PENDING` (existing, `NotificationEvent.java:36`). Title "Resignation of <name>, last working day <date>" | The manager, or HR when there is none |
| Manager agrees or does not agree | `APPROVAL_PENDING`. Title "Confirm the exit of <name>, last working day <date>" | HR and the tenant admin |
| HR confirms a resignation | `APPROVAL_DECIDED` (existing, `:37`). Decision "confirmed, last working day <date>" | The employee |
| Clearance complete | `EXIT_CLEARED` (new, `V291`). Placeholders `employee_name`, `leaver_name`, `last_working_day` | HR, the tenant admin and the payroll officer |

## 11. Frontend (`W-103.6`, letter view in `.5`, start screen in `.4`)

| Screen | Content |
|---|---|
| `/hrms/exits` | `PageHeader` "Exits". Table: employee, reason, last day, stage (`StatusTag`), clearance "3 of 6", settlement state. Filter: open or all. "Record an exit" button for `manage`. A manager sees only their reports. `LoadError` on failure |
| `/hrms/exits/new` | `EmployeePicker` (`src/core/leave/EmployeePicker.jsx`), reason, notice date, last day, notice days, note. "Record exit" |
| `/hrms/exits/:id` | Header (name, number, joined, reason, notice date, last day, notice shortfall). Timeline (submitted, manager, confirmed, left). Actions by state and role: Agree, Confirm, Change last day, Cancel. Clearance list with tick, waive (reason) and reopen. Settlement card (§5). Letters card with open buttons or the reason they are not ready. Mounts with `/approvals` and `/hrms/exits` (as `RegularizationDetail`, `src/hrms/index.js:84`) |
| `/hrms/exits/:id/letters/:kind` | `ExitLetter.jsx`: the letter, and "Print or save as PDF" |
| `/hrms/exit-settings` | Checklist items (add, edit, switch off, order, "the manager may tick this"), signatory name and title |
| `/me` tab "Resignation" | `MyExitPanel`. No exit: suggested last day, note, "Submit resignation" with a confirm dialog. Open exit: stage, last day, pending items, "Withdraw resignation" while allowed. Letters once ready |
| Approvals inbox | `flowTypes.js` and `itemRoutes.js` gain `EXIT` ("Resignation", HRMS, links to `/hrms/exits/:id`) |
| Employee page | `TerminateModal.jsx` labels gain `DEATH` "Death" and `DISABLEMENT` "Disablement", so a reason "Mark as left" writes shows as words |
| Settlement start | §5 |

| Menu (`HrmsNavigation`) | Path | Endpoint | Action |
|---|---|---|---|
| `hrms.exits` | `/hrms/exits` | `GET /api/v1/hrms/exits` | `hrms.exit.read`, `.withAnyOf("hrms.exit.approve")` (as `DASHBOARD`, `HrmsNavigation.java:91`) |
| `hrms.exit_settings` | `/hrms/exit-settings` | `GET /api/v1/hrms/exit-settings` | `hrms.exit.manage` |

Portal panel `ExitPanelProvider` (`hrms`): code `exit`, label "Resignation", order 11 (after settlement 10, `SettlementPanelProvider.java:22`), endpoint `/api/v1/me/exit`, action `hrms.exit.read_own`. Icon in `PortalLayout.jsx`. Labels in `navLabels.js`.

Shared pieces only: `PageHeader`, `StatusTag`, `LoadError`, `EmployeePicker`, `useCan`, `format.js`. Notices use `msgHelper.js`.

**e2e.** The role suites walk every sidebar screen (`e2e/fixtures/roleSuite.js`). The button sweep skips labels matching `e2e/fixtures/helpers.js:403`. Add `resign|confirm|agree|waive|reopen` to that pattern, so no sweep resigns or confirms anyone. HR and tenant admin walk both new screens. The manager walks Exits. The employee portal test opens the Resignation tab.

## 12. AI helper (`W-103.6`)

`hrms/ai/ExitAiToolProvider`. `hrms.` names are licensed to HRMS by the registry (`HrmsAiToolProvider.java:57`). It follows `SettlementAiToolProvider`: a person is found only through the employee search, and answers carry no ids.

| Ask | Tool | Action | Helper does |
|---|---|---|---|
| "How do I start an exit for <name>?" | `hrms.exit_status` | `hrms.exit.read` or `approve` | Finds the employee. Gives the stage, last day, who acts next, pending clearance items, letters ready, and settlement state. When there is none, says so with the steps |
| "How do I do full and final for a terminated employee?" | `hrms.exit_status` (description) and `payroll.settlement_status` | — | The steps: Payroll, Final settlements, Start settlement. A settlement can be started for someone already `TERMINATED` (`W-90` decision 10), and the form fills from the exit |
| "Record an exit for <name>" | `hrms.propose_exit_record` | `hrms.exit.manage` | Asks reason, last day and notice date, then shows a **Confirm** card. `ExitRecordExecutor` saves it as `WAITING_HR` (P4). HR confirms on the screen |
| Employee: "Where is my resignation?" | `hrms.my_exit` | `hrms.exit.read_own` | Own stage, last day, pending items, letters ready |
| Employee: "I want to resign" | `hrms.propose_resignation` | `hrms.exit.submit_own` | Asks the last day (suggests one), then shows a **Confirm** card. `ResignationSubmitExecutor` submits it |

The helper never agrees, confirms, withdraws, cancels, ticks, waives, terminates or opens a letter, and no executor for any of these exists. `EXIT` stays out of `ApprovalItemReader.DECIDABLE` (`ApprovalItemReader.java:27`), so the inbox tool cannot decide it. The label switch in `ApprovalDecideExecutor.java:219-226` gains `EXIT -> "Resignation"`.

**Help files.** The article library is at its cap: 59 articles against `CATALOGUE_CAP = 60` (`HelpLibrary.java:64`), and `W-90` added none. So the how-to rides in the tool descriptions, as `SettlementAiToolProvider.HOW_TO` does. Add `hrms.exits` "Exits" and `hrms.exit_settings` "Exit settings" to `help/screens.json`. Add `/hrms/exits/new` and `/me/exit` to `help/sub-routes.json` (18 of 40 used). Add role-guide lines without articles: in `hr.md` and `tenant-admin.md`, "When someone leaves: record or confirm the exit, tick the clearance, open the letters"; in `manager.md`, "Agree the last day of a resignation in your team, tick the handover"; in `employee.md`, "Resign or see your exit on My portal, Resignation".

## 13. Tests

| Kind | Covers |
|---|---|
| Unit | State moves and every refused move; date rules; suggested last day; notice shortfall; letter availability for each reason, with and without Payroll; letter text variants (P6, P7, missing designation); clearance completion and reopen; manager-only items; port mapping `ExitReason` ↔ `SettlementReason` |
| Integration (real database) | Resign → agree → confirm → Mark as left → `LEFT` and `TERMINATED` (the event is published by core's `terminate`, unit-tested there); no manager goes straight to HR; inbox reject → `WAITING_HR` with "does not agree"; HR confirms over a pending manager step; withdraw cancels the approval; second live exit refused; cancel refused while a settlement exists; HR records an exit for an already `TERMINATED` employee and it is `LEFT` at once; a past last day opens Mark as left at once; Mark as left refused on the last day and before, by the tenant's date; already-`TERMINATED` employee untouched; a second press is `409`; tenant isolation and RLS on the four tables; defaults seeded for a new tenant; `EXIT_CLEARED` sent once; prefill of start and preview; relieving letter `409` until `PAID` |
| Frontend | List, record, exit page by role, clearance ticks, settings, letter view, portal panel, settlement start prefill, inbox `EXIT` route |

| Module | Class | Kind |
|---|---|---|
| `core` | `employee/EmployeeTerminateTest`; `notification/NotificationEventTest` (extended), `ExitClearedTemplateIT`; `exit/ExitReasonTest` with the mapping in `.4` | Unit and integration |
| `hrms` | `exit/ExitServiceImplTest` (refused moves, and the leaving step's order), `ExitRulesTest`, `ExitControllerGuardTest`; `ExitLetterBuilderTest` in `.5` | Unit |
| `hrms` | `exit/ExitProcessIT`, `ExitClearanceIT`, `ExitRlsIT`, `ExitLetterIT` (`.5`); `portal/ExitPanelProviderTest`; `navigation/HrmsNavigationTest` (extended); `ai/ExitAiToolProviderTest` | Integration and unit |
| `payroll` | `settlement/SettlementFinalFactsTest`, `SettlementExitPrefillIT` | Unit and integration |
| `hrms` | `exit/MarkAsLeftIT` | Integration |
| `app` | `portal/PortalPanelOrderTest`, `help/HelpArticlesMatchTheMenuTest`, `ai/NoExitDecisionActionTest` | Unit and integration |
| `frontend` | `hrms/exit/ExitList.test.jsx`, `ExitRecord.test.jsx`, `ExitPage.test.jsx`, `ExitSettings.test.jsx`, `ExitLetter.test.jsx`, `MyExitPanel.test.jsx`, `exitService.test.js`; `payroll/settlement/SettlementStart.test.jsx` (extended); `core/approvals/itemRoutes.test.js` (extended) | Vitest |

## 14. Verification

```bash
cd code/backend && ./mvnw -pl core,hrms,payroll,app -am verify
cd code/frontend && npx vitest run src/hrms/exit src/payroll/settlement src/core/approvals
```

| Check | Expected |
|---|---|
| `git ls-tree -r --name-only origin/main \| grep V28[89]\|V29[01]` before build | nothing; the four numbers are free |
| Employee resigns in the portal | Manager gets an in-app notice; the inbox shows "Resignation" |
| Day after the last day, HR presses Mark as left | Employee page shows Terminated with the last day as termination date |
| Payroll, Start settlement, pick the leaver | Last day, notice date, reason and notice days already filled |
| Relieving letter before payment | "Ready once the final settlement is paid" |

## 15. Risks

| Risk | Guard |
|---|---|
| Someone marked `TERMINATED` early or twice | The button works only on a `CONFIRMED` exit with the last day before today; optimistic locking; an already `TERMINATED` record is not touched; `MarkAsLeftIT` covers early, twice and already terminated |
| The tenant's date differs from UTC around midnight | Mark as left compares with `TenantClock.today()`, not the server date |
| `hrms` and `payroll` coupled by accident | Only the two `core` ports; `maven-enforcer` fails the build on a direct reference |
| An exit cancelled after payroll started | Cancel refused while a live settlement exists |
| The e2e sweep resigns or confirms someone | The unsafe-button pattern gains the new verbs; "Submit resignation" asks again |
| AI acts beyond a proposal | No executor for agree, confirm, cancel or tick; `EXIT` not decidable by the inbox tool; `NoExitDecisionActionTest` |
| Migrated company | Nothing here touches TDS or pay; old leavers have no exit and are unaffected |

### Known limits

| Limit | Why |
|---|---|
| A leaver keeps the employee role and can still sign in | Needed for the statement and letters. HR disables the account when ready |
| HR's "Terminate" button on the employee page still works beside the exit | Kept for corrections. When used before the last day, Mark as left later finds the employee already `TERMINATED` and only closes the exit |
| Reviving a `TERMINATED` employee does not reopen the exit | A return is a new employment (`EmploymentStatus.java`, class comment) |
| Letters are browser-printed, not server PDFs | No PDF library on the platform. Save as PDF gives the same page |
| `role hr` alone cannot start a settlement | `W-90` decision 8 keeps preparation with payroll (open question 1) |
| No exit interview form | The interview is a checklist item only |

## 16. Rollback

Each part can be switched off on its own. To undo `.3`, hide the Mark as left button; nothing runs on its own. To undo `.4`, remove the two port beans; payroll's start screen then works as before. For a full rollback, drop `hrms.employee_exit`, `hrms.exit_clearance`, `hrms.exit_checklist_item` and `hrms.exit_setting`, delete the `EXIT` approval definitions and the five `hrms.exit.*` actions with their grants, and leave `EXIT_CLEARED` in the `CHECK`, where it is unused. Employees already marked `TERMINATED` stay so: that is a true record of their leaving.

## 17. Open questions

| # | Question | Proposed default |
|---|---|---|
| 1 | Should the role `hr` also get `payroll.settlement.manage`, so HR can start the settlement from the exit page? | No. `W-90` decision 8 stands. The link shows to the tenant admin and the payroll officer, and HR sees the settlement's state |
| 2 | Should a leaver's sign-in be switched off automatically some time after leaving? | No. HR switches it off in Users & access when the statement and letters have been collected |

## 18. Build notes (`W-103.4` to `.6`)

Where the build differs from the text above, and why.

| # | Part | As built | Why |
|---|---|---|---|
| 1 | `.4` | `ExitReasonTest` is in `payroll` (`settlement/ExitReasonTest`), not `core` | `core` cannot see `SettlementReason`; only `payroll` holds both enums |
| 2 | `.4` | The prefill integration test is `SettlementIT.prefillFromTheExit`, not a separate `SettlementExitPrefillIT` | It reuses `SettlementIT`'s seeded leaver and pay schedule |
| 3 | `.4` | "Filled from the exit confirmed on <date>" is the first of the draft's notes; Recalculate redrafts the notes and drops it | No new column for a one-line note |
| 4 | `.4` | `payroll.propose_settlement_start` no longer requires the last working day and the reason; with a confirmed exit they come from it, and the notice date too when the user named neither | §5 "the proposal fills the same fields from the exit when the user names none" |
| 5 | `.4` | `FinalSettlementFacts` checks the Payroll licence only when the bound tenant is the tenant asked about | `EntitlementService.holds` reads the bound tenant |
| 6 | `.5` | An unknown letter kind is `400`; the experience letter also needs a `CONFIRMED` or `LEFT` exit | §8 "exit `CONFIRMED` or `LEFT`" |
| 7 | `.6` | The leaver's letters open inside the Resignation tab (no separate `/me` route) | The portal mounts one component per tab |
| 8 | `.6` | `EXIT` is never in a bulk decision: the inbox disables its checkbox, and core's bulk endpoint already refuses it | A last working day is agreed one resignation at a time (`W-120`) |
| 9 | `.6` | `TerminateModal.jsx` gains `TERMINATION_REASON_LABELS` for showing `DEATH` and `DISABLEMENT` in words; the modal's own choices are unchanged | The modal should not offer two reasons only the exit process writes |
| 10 | `.6` | The shared status table gains `WAITING_HR` "Waiting for HR", `CONFIRMED` "Confirmed", `LEFT` "Left" | `StatusTag` shows the stage in words |
| 11 | `.6` | `hr.md` also gets "Keep the exit checklist and the letters' signatory right" | The Exit settings screen needs a line in the HR guide |
