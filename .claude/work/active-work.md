# Active Work

> Live project state. **Read this before starting any task** (root `CLAUDE.md` rule 2).
> Last refreshed: **2026-10-08**, against `main` `861b56dc`.
> **Layer 0 of Core is done — all three.** `W-22.1`, `W-10`, `W-13.1`. **Layer 1:**
> `W-11.1`, `W-11.2`, `W-13.2`, `W-14.1` and now `W-13.3` are merged; `W-14.2` is in too.
> Tracked, not gitignored — it is how everyone sees where the project stands.

## 2026-12-29 — W-128 TDS recalculation fix on `main` (`175e1491`)

- Tax projection counts paid months as paid, bonus payouts and scheduled earnings in future months, off-cycle pay as extras (.1). New `TAXABLE_PAY_CHANGED` trigger from bonus edit, scheduled earning changes, off-cycle compute and approve; Flyway V321 (.2). Pay run checks card flags "TDS figure has a newer suggestion"; amounts masked for blind callers (.3).
- Why: Antoday and Nidhi got a bonus and TDS did not move; officer figures from June froze the number and no recalculation ran since migration.
- Open: a bonus edited while that month's regular run is COMPUTED is picked up only after approval (spec gap). Founder may raise the two annual tax figures by hand for December, already approved. Next free Flyway V322.

## 2026-12-22 — W-130 Earned Leave by continuous worked days on `main` (`9779c7f5`)

- From 2027 allocations: +1 EL per N continuous worked days (attendance, approved timesheet, or working days minus leave). Policy fields under Monthly Accrual; Flyway V320.
- Founder rules: any leave is not worked; draft timesheet is not worked; a day is judged once 7 days old; year closes before the Jan 1 reset; policy switch never pays twice.
- Open: streak starts from 0 each leave year (founder to confirm); manual accrue vs nightly job race (pre-existing). Next free Flyway V321.

## 2026-12-17 — W-128 platform admin changes a company's tenant admin on `main` (`27697c2c`)

- Tenants → company page → Administrators card: make an active user admin (optionally removing one old admin) or invite a new email as admin. Last-admin guard kept; audit row in the company. No migration.
- Open (low): F-1 race with a company admin disabling the same user; logins in several companies still get `TENANT_NOT_BOUND`. Test-helper fix waits on `dev-claude-test-role-action`.

## 2026-12-06 — W-125.3–.11 consultant and contractor TDS on `main` (`05ef9576`)

- Salary TDS floor of 20% without a valid PAN (.4); non-employees skipped by the pay run (.3).
- Payroll → Settings → TDS rates (.5), Payroll → Payees (.6), Payroll → Payee bills with TDS ledger (.7), bill from approved timesheet hours through the core `ApprovedTimesheetHours` port (.8, .9).
- Form 140 on the Quarterly TDS return screen, challans per form (.10); Payroll → Tax → Form 131 (.11). Flyway V305, V305.1, V306–V308.
- Open (low): PAN status read per row in TDS history; `decideReleased` skips the nature check; camelCase `noPanFloor`/`amountToDeduct`; "From timesheet" visible without HRMS.
- Next: `W-125.2` (leave by type), the last W-125 part. `.12`–`.15` not needed (founder 2026-12-06); Flyway V309–V311 freed.

## 2026-12-05 — W-125.1 Employment type master on `main` (`5768b923`)

- Organisation → Employment types: per-company list (six old codes + Fixed-term, Apprentice), one default (Permanent), nature employee / apprentice / non-employee / non-executive director (`core/org/EmploymentType*`, V304).
- New employees get the default type; `EmploymentNatureQuery` is the core read port W-125.3 uses to keep non-employees out of the pay run.
- W-125 specs `.1`–`.15` on `main` (`86c825a7`); founder answers 2026-12-05 applied (company sets consultant TDS rate with our suggestion; future-dated consultant→employee allowed; HR manages payees but not bills; no gratuity-by-type now).
- Next: `W-125.4` (20% no-PAN floor), then `.3`, `.2`, `.5` … Next free Flyway V305 (reserved V305–V311 for W-125).

## 2026-12-03 — W-124.5 AI helper for variable pay and letters on `main` (`ead647b8`)

- Explains a salary revision and the bonus months (paid, in a run, to pay); proposes one bonus month change behind Confirm (`payroll.bonus_payout.set`, no pay run touched).
- Lists letter fields; proposes issuing and emailing the salary revision letter (`core.letter.issue`, `core.letter.send`); both need salary read.
- W-124 is complete (.3 dropped).

## 2026-12-03 — W-124.4 letter templates on `main` (`eee0ca78`)

- Settings, Letter templates: editor with letterhead (PDF) or Word .docx upload; fields per letter type; default per type; retire, copy (`core/letter/`, V302, V303).
- Salary tab, Letter: issue the salary revision letter into the employee's documents; email a 7-day link.
- New libraries: openhtmltopdf 1.2.2 (LGPL, founder OK), jsoup 1.23.2; Noto Sans subset to Latin and ₹ to keep the image under 290 MB.
- Next: `W-124.5` AI helper.

## 2026-12-03 — W-124.2 variable pay paid vs to be paid on `main` (`31918181`)

- HR Salary tab: Variable pay card per payout month (planned, to pay, paid, status); HR changes one month without a new version; "Up to ₹X, based on performance" (V301).
- Founder: Revise gross and take-home count regular pay only; each bonus month shows its own gross and take-home.
- Follow-up `295a460e`: Revise locks bonus months already paid or in a pay run; a new total goes to the unpaid months.
- Tell HR: the bonus is paid by the salary structure; do not also enter it as a one-time payout.
- Next: `W-124.4` letter templates (branch `dev-claude-w124-4-letters-v2`), then `.5` AI helper.

## 2026-12-03 — W-106.1 Performance review cycles on `main` (`fa27d307`)

- HR creates, activates and closes review cycles; employee self-review; reporting manager rates 1-5; HR assigns or rates unassigned reviews (`code/backend/hrms/src/main/java/com/infinevo/hrms/performance/`, `hrms/V292`).
- Review cycles and Team reviews screens, My Reviews portal tab; AI helper reads reviews and submits a self-review behind Confirm, has no rating action.
- Open with defaults: notifications as a follow-up ticket; no change for payroll or finance users without the employee role.
- Next: `W-106.2` goals and anytime feedback, then `W-106.3` PIP.

## 2026-12-02 — W-103 Exit process on `main` (`51dc3119`)

- Employee resigns from the portal or HR records any exit; manager agrees, HR confirms; clearance checklist; "Mark as left" sets TERMINATED; experience and relieving letters; final settlement starts from the exit (`code/backend/hrms/src/main/java/com/infinevo/hrms/exit/`, V288 to V291).
- Exits and Exit settings screens, Resignation portal tab, EXIT in the approvals inbox, AI helper records an exit or a resignation behind Confirm.
- Flagged to founder: no "every success" line in the experience letter for a death; the 3-day escalation to the manager's manager is kept.
- Next: `W-106.1` review cycles, then `W-106.2`, then `W-106.3` PIP (new, founder 2026-12-02).

## 2026-12-03 — W-124.1 variable pay months on `main`

- A variable earning paid quarterly, half-yearly or yearly has its own months and an amount per month; per-employee In CTC switch, stored with the version; no waiting period (V300).
- Founder: the 13 doubled migrated bonus lines are fixed after deploy (Jul = paid, Jan = rest; P084 gets the full ₹1,00,000 in Jan). Fix SQL in `d:/tmp/aishwarya-salary/bonus_fix_*.sql`.
- Next: `W-124.2` paid vs to be paid (HR only), then `.3`; `.4` waits for the founder's sample letter.

## 2026-12-02 — W-119 to W-122 on `main` (`0d317576`)

- Multi-row leave apply, bulk approvals inbox (five non-money types, cap 50), payroll dashboard charts (recharts), HRMS dashboard charts and team-today buckets. Krushna's build; Claude fixed two inbox selection bugs and a double chart navigation at merge.
- Outstanding: §9 hand checks in all four specs; test gaps listed in the merge commit.
- `W-123` portal Home tab and phone section picker also on `main` (`4c9efb67`). Help catalogue cap raised 60 -> 100 (`813022ab`).

## 2026-12-02 — W-90 Full and final settlement on `main` (`c90e4dd7`)

- Settlement for a leaver: leave encashment, notice pay or recovery, gratuity, recoveries, final TDS; HR switches lines on or off; approval separate; paid through a final-settlement pay run (`code/backend/payroll/src/main/java/com/infinevo/payroll/settlement/`, V281 to V287).
- Leaver portal page, settlements screen and settings page; AI helper answers how-to and starts one behind Confirm.
- Known limits in the spec: approval racing a computing exit-month run; settlement approved after next month is locked. Letters and TERMINATED come with `W-103`.
- Open, outside W-90: dependency check fails on `react-router` CVE-2026-139998 (fix needs a major upgrade); main too.
- Next: `W-103` exit process.

## 2026-12-01 — W-91 Gratuity on `main` (`f56e5eb9`)

- Gratuity estimate, company wage-base setting and one record per leaver, backend only (`code/backend/payroll/src/main/java/com/infinevo/payroll/gratuity/`, V280).
- Founder 2026-12-01: 4 years 240 days qualifies; wage base is a company setting. Krushna's build, fixed by Claude.
- Order now (founder 2026-12-01): `W-90` → `W-103` → `W-106.1` → `W-106.2` → `W-111` → `W-110` → `W-85.1` → … → `D-155` last. Next: `W-90` from mohit's `feature/mohit-branch-3-w90-fnf`.

## 2026-12-01 — W-114.23 AI helper evaluation set (code done, not yet run against a real model)

- 106 cases in nine groups under `code/backend/core/src/test/resources/ai-eval/`; runner, seed ("Eval Co", invented data), nine checks and report in `code/backend/core/src/test/java/com/infinevo/core/ai/eval/`.
- Normal build runs `AiEvalChecksTest`, `AiEvalCaseFilesTest` and `AiEvalRunnerIT` (scripted model). The real run is `-Pai-eval` with `-Dai.eval.endpoint` and `-Dai.eval.deployment`; without an endpoint it skips itself.
- `.github/workflows/ai-eval.yml`: by hand or nightly; green and idle while the repository variable `AI_EVAL_ENDPOINT` is empty.
- **Open, founder:** where the suite runs (spec open question 1; recommended: an evaluation-only Azure OpenAI account). Until then no case has met a real model. Built by Claude. No migration.

## 2026-12-01 — W-114.25 AI helper answer feedback

- Thumbs up or down under each helper answer; after thumbs down an optional reason (wrong figure, did not answer, other). No typed comment. `code/frontend/src/shell/assistant/FeedbackButtons.jsx`.
- `PUT` and `DELETE /api/v1/ai/messages/{messageId}/feedback` (`core.ai.use`, the chat's owner only, else 404); the message list returns `feedback`. Works with the helper switched off or at its cap. `code/backend/core/src/main/java/com/infinevo/core/ai/AiFeedbackServiceImpl.java`.
- V232 adds `core.ai_message_feedback`, deleted with its message, and `core.ai_feedback_counts(uuid)`; the platform admin's tenant page shows counts only (`GET /api/v1/tenants/{id}/ai-feedback`).
- Built by Claude. Flyway V232.

## 2026-11-30 — W-114.24 AI helper usage and cost

- `AiUsageRecorder` (`code/backend/core/src/main/java/com/infinevo/core/ai/`) writes one `ai_request` line per message (logger `com.infinevo.core.ai.usage`) and five `infinevo.ai.*` metrics; no question, tool result or answer text.
- V231 adds input, output and cached token columns to `core.ai_usage`; the tenant page shows tokens and an estimated cost from `infinevo.ai.price.*`. Alert `ai_cap_80` in `infra/azure/modules/alerting.bicep`.
- Built by Claude. Flyway V231.

## 2026-11-30 — W-87 PF ECR file on `main` (`886e47fc`)

- Pay run → Statutory returns → PF ECR File: preview (EPFO accounts, warnings, one row per member), EPFO ECR 2.0 `.txt`, Excel and CSV (`code/backend/payroll/src/main/java/com/infinevo/payroll/statutory/ecr/`, `code/frontend/src/payroll/payrun/PfEcrDrawer.jsx`).
- The compute now stores EPF, EPS and EDLI wages on `payroll.employee_payrun` (V240); export needs `payroll.statutory_report.export` (V241).
- From sayeed's branch, fixed by Claude. Code done until a file uploads on the EPFO portal. Lane A next: W-85.1.

## 2026-11-27 — W-114.29 AI helper HR steps behind Confirm

- Tools `core.propose_leave_allocation`, `core.propose_wfh_allocation`, `core.propose_delegation`, `core.propose_onboarding_assign` (`code/backend/core/src/main/java/com/infinevo/core/ai/action/`). One employee per card; Confirm calls the screen's service.
- Bank file generation (step 5) dropped by the founder: screen only. Pay Run is not offered as a delegation flow type.
- Built by Claude. No migration.

## 2026-11-27 — W-114.28 AI helper admin set-up steps behind Confirm

- Tools `core.propose_department`, `core.propose_designation`, `core.propose_work_location`, `core.propose_holiday`, `core.propose_user_invite` (`code/backend/core/src/main/java/com/infinevo/core/ai/action/`) and `payroll.propose_bank_file_template` (`code/backend/payroll/src/main/java/com/infinevo/payroll/ai/`). Nothing is made until Confirm; Confirm calls the screen's service.
- `NoPayRunActionTest` allows one payroll action, the bank file template; pay run and money steps still fail the build. `PayrollTestApp` gained two stand-in beans (the `.27` TDS tool had stopped every payroll IT context from starting).
- Built by Claude. No migration.

## 2026-11-27 — W-114.26 and W-114.27 AI helper admin help and per-employee TDS

- Founder 2026-11-27: the helper is mainly for HR, payroll officer and tenant admin and covers all they do; every new spec has an AI helper section (`/plan-feature` step 9a). Pay run steps stay off the helper; money decisions stay on screen for now.
- `.26`: 28 new help articles in `code/backend/core/src/main/resources/help/articles/`, five new sub-routes, role guides updated. Found, not changed: managers have no menu entry for WFH requests, All overtime or All regularisations (permission seeds).
- `.27`: `payroll.employee_tds` (`payroll.tax_declaration.read`), the TDS card's figures. Next: `.28` and `.29`, admin and HR steps behind Confirm. Built by Claude. No migration.

## 2026-11-27 — W-114.21 AI helper pay run summary and next step

- Tools `payroll.payrun_summary` and `payroll.payrun_next_step` (`payroll.run.read`) in `code/backend/payroll/src/main/java/com/infinevo/payroll/ai/PayRunAiToolProvider.java`, with `PayRunSummary` and `PayRunNextStep`.
- Read-only by founder rule: only `list` and `employees` are called; `NoPayRunActionTest` (app) fails the build if a `payroll.` action or a third `payroll.payrun_` tool appears.
- Other employees' names, numbers and net pay go to the model for holders of `payroll.run.read`; lists capped at 20; no id, no error text. Built by Claude. No migration.
## 2026-11-27 — W-114.18 AI helper manager approvals

- Tools `core.my_pending_approvals` and `core.propose_approval_decision`; action `core.approval.decide` behind Confirm. `code/backend/core/src/main/java/com/infinevo/core/ai/action/ApprovalToolProvider.java`, `ApprovalDecideExecutor.java`, `ApprovalItemReader.java`.
- A row is named by position plus employee number and flow type; the query runs again and a mismatch is refused. Pay run, reimbursement and proof of investment: counted, never decided, refused in the tool and the executor.
- Injection rules T1-T7: the reason and summary go to the model wrapped by `AiUntrustedText`; the card reads the reason from the database; one proposal per message; the payload stores the expected step and request status, checked at confirm. `ApprovalInjectionIT` covers an obeying model.
- Open question (hrms reasons) built as option (a), the default; founder to choose. The card links to the request before Confirm through its own view (`AiActionDescription.link`), which the model never receives. A summary holding an id (timesheet) or none is shown as the kind of request.
- Built by Claude. No migration.


## 2026-11-27 — W-114.19 AI helper team answers

- Tools `core.team_on_leave`, `core.joiners`, `core.leavers`, `core.headcount` in `code/backend/core/src/main/java/com/infinevo/core/ai/TeamAiToolProvider.java`; three reads added to `EmployeeRepository` / `EmployeeQueryService`.
- Same scope as the screens: `core.leave.read` everyone, `core.leave.read_team` self and direct reports; joiners, leavers and headcount need `core.employee.read` and have no manager version. No leave type, reason, contact or id; labels one line of 100.
- **Fixed:** `LeaveRequestRepository.search` and `searchForEmployees` failed in PostgreSQL (`42P18`) whenever a date was given, so the Leave requests screen date filter and `core.my_leave_requests` with dates failed. A missing date is now an open end.
- Built by Claude. No migration.

## 2026-11-27 — W-114.20 AI helper adds an employee after HR confirms

- Tool `core.propose_employee_create`, action `core.employee.create` behind Confirm: `code/backend/core/src/main/java/com/infinevo/core/ai/action/EmployeeActionToolProvider.java`, `EmployeeCreateExecutor.java`.
- `EmployeeService.checkCreate` runs every check `create` runs before it writes (one shared private method), and writes nothing. The card links to `/employees/{id}` once confirmed.
- Never from chat: mobile, status, termination, portal login, salary, bank, statutory data, reporting manager. Built by Claude. No migration.

## 2026-11-26 — W-114.17 AI helper self-service actions

- Tools `core.my_open_requests` and `core.propose_wfh_request`, `_wfh_withdraw`, `_wfh_cancel`, `_leave_withdraw`, `_leave_cancel`; actions `core.wfh.apply`, `.withdraw`, `.cancel` and `core.leave.withdraw`, `.cancel`, each behind Confirm. `code/backend/core/src/main/java/com/infinevo/core/ai/action/SelfServiceToolProvider.java` and the five executors beside it.
- A request is named by its start date; only the caller's own are searched, and each executor checks ownership again at confirm (the WFH service never does). Wrong status or start date reached: refused in the service's own words, no intent.
- `WfhRequestService.validateApply` holds the checks moved unchanged out of `submitRequest`; the WFH screen is unchanged. The card links: leave to its request page, WFH to `/me/wfh`.
- **Found here, fixed in W-114.19:** `LeaveRequestRepository.search` fails in PostgreSQL (`42P18`, "could not determine data type of parameter") whenever a date is passed to its `fromDate`/`toDate` filter, so the Leave screen's date filter and `core.my_leave_requests` with dates likely fail. The new tool searches without dates.
- Built by Claude. No migration.

## 2026-11-26 — W-114.22 AI helper starters

- `GET /api/v1/ai/starters` (`core.ai.use`; `403 AI_DISABLED` when off; no model call, not counted) returns up to six `{ id, label, prompt, kind }`. `code/backend/core/src/main/java/com/infinevo/core/ai/starter/`.
- 28 starters in `AiStarterRegistry`, five roles. One is kept only when its tool is in `AiToolRegistry.toolsFor(caller)` and its menu key, when set, is in the caller's menu - so starters for `.17`-`.21` appear by themselves when those tools ship. Own-role first, roles in turn, at most six.
- The drawer's empty chat shows them as chips, questions first, tasks under "Do it for me"; a click sends the prompt like a typed question. `code/frontend/src/shell/assistant/AssistantEmptyState.jsx`.
- Founder 2026-11-26: own roles only - a chip written for a role the user does not hold never shows, even if that leaves fewer than six.
- One independent read (2 Medium, 4 Low): own-role rule built; `forCaller` tested against the chat's caller and an empty registry; chip groups named for screen readers; starters asked again on a tenant change. "What is left to set up?" shows once `W-114.16` is on `main`.
- Built by Claude. No migration.

## 2026-11-26 — W-114.16 AI helper setup guide

- Tool `core.setup_status` (needs `core.tenant.read`) reads `SetupChecklistService.getChecklist`, the call the Setup screen makes, and lists each step as `DONE`, `REVIEW` (country template, never saved), `SKIPPED` or `NOT_DONE`. `code/backend/core/src/main/java/com/infinevo/core/ai/help/SetupAiToolProvider.java`.
- `SetupStepScreens` maps each step to its menu item and path (the frontend's `stepLinks.js` pairs). A screen is given only when the caller's menu holds that item; four `/payroll/settings/...` pages joined `help/sub-routes.json`. A test fails when a step has no entry.
- Read only: skipping stays on the Setup screen. Built by Claude. No migration.
- One independent read (1 Medium, 2 Low): a step skipped and finished later now reads DONE, as the screen shows; the menu test now proves a deeper step page is on the sub-route list. Left: a step new since setup was last touched reads NOT_DONE (the screen says "New").

## 2026-11-26 — W-114.14 AI helper explains my payslip and my TDS

- `payroll.explain_payslip` compares one of the caller's paid payslips with the newest earlier regular one (never an off-cycle): each line's amount, last month's, the difference and a reason code from a closed list (`LOSS_OF_PAY`, `MONTH_ONLY_ENTRY`, `NEW_COMPONENT`, `ENDED_COMPONENT`, `SALARY_REVISED`, `PAID_DAYS_CHANGED`, `JOINED_THIS_MONTH`, `FOLLOWS_EARNINGS`, `TAX_SEE_TDS`, `FIRST_PAYSLIP`, `NOT_KNOWN`). `code/backend/payroll/src/main/java/com/infinevo/payroll/ai/PayslipComparison.java`.
- `payroll.explain_tds` gives both months' TDS, the year's tax record (deducted so far, remaining) and each stored recalculation between the two payslips with its cause and the annual tax before and after. `TdsExplanation.java`.
- Nothing is worked out again: every figure is a stored one. A salary revision is only "the two rows' versions differ"; no version id leaves. Amounts as two-decimal text. Both descriptions say the helper gives no tax advice.
- Founder 2026-11-26: "deducted so far" counts paid payslips only (the TDS screen's figure also counts approved runs); the year's tax record is today's, labelled so.
- One independent read (2 High, 4 Medium, 2 Low) all fixed: days and joining move only the loss-of-pay line, never a salary line; a loss-of-pay refund has its own reason; same-day recalculations keep their order; an off-cycle payslip is never compared; `explain_tds` also needs `payroll.payslip.read_own`.
- Built by Claude. No migration.

## 2026-11-26 — W-114.13b AI helper off in act-as

- Found while reading `.13`: during act-as the permission check takes the target user's actions, so `core.ai.use` passed and staff could chat, read the target's history and confirm actions in their name.
- `AiActAsGuard` (`code/backend/core/src/main/java/com/infinevo/core/ai/`) answers every `/api/v1/ai/**` request `403 AI_DISABLED` while `ActingAs` is bound, before any controller, so nothing is stored or counted. `AiAccessGateImpl` says off and refuses too. `AppShell.jsx` does not mount the launcher in a session.
- Built by Claude at the founder's word (2026-11-26, "own small part now"). No migration.

## 2026-11-26 — W-114.15 AI helper explains my leave balance

- Tool `core.explain_leave_balance` (needs `core.leave.read_own`): the caller's own balance per leave type, the same read as `GET /api/v1/me/leave-balances`, with the year's start and end and a `howItAddsUp` sentence built from the service's figures. `code/backend/core/src/main/java/com/infinevo/core/ai/LeaveBalanceAiToolProvider.java`, `LeaveBalanceExplanation.java`.
- The response's `expired` is about the leave type, so the tool calls it `leaveTypeEnded` and adds `carryForwardExpired` (the day after the expiry date). Spec updated to match.
- No opening balance and no days-lapsed figure: the data holds neither, and the tool description says so.
- Built by Claude. No migration.

## 2026-11-26 — W-114.13 AI helper screen awareness and links on `main`

- The chat drawer sends the route path with each question; the server matches it against the caller's own menu and adds `The user is on the screen "<name>" (<path>).` and its help article to the prompt. The client's text itself never reaches the prompt, a stored message or a log. `code/backend/core/src/main/java/com/infinevo/core/ai/AiScreenResolver.java`.
- New tool `core.find_screen` (up to five of the caller's own screens). New `GET /api/v1/ai/link-targets`: the fixed sub-routes (`help/sub-routes.json`, now checked at startup: no id segment, under its parent, at most 40) whose parent is in the caller's menu.
- Answers show `[label](app:/path)` as a link only for the caller's own menu paths and those sub-routes; anything else stays text. `code/frontend/src/shell/assistant/answerLinks.js`.
- No migration. Built by Claude.
- **Next:** `W-114.14`.

## 2026-11-26 — W-114.12 AI helper role guide on `main`

- New tool `core.my_role_guide`: the caller's roles, every screen of their menu (plain name and path), and the duty guide of each role. `code/backend/core/src/main/java/com/infinevo/core/ai/help/RoleGuideAiToolProvider.java`.
- Six guides ship in `code/backend/core/src/main/resources/help/roles/` (employee, manager, hr, payroll-officer, tenant-admin, finance); `help/screens.json` names every menu screen. A duty whose screen is not in the caller's menu is dropped, so a role the customer changed answers what it really holds.
- `HelpArticlesMatchTheMenuTest` (in `app`) now also fails when a guide names a screen the menu lacks or a menu screen has no name.
- No migration. Built by Claude. The founder reviews the guide wording; a correction is a file edit.
- **Next:** `W-114.13`.

## 2026-11-26 — W-114.11 AI helper help library on `main`

- 30 how-to articles ship in the `core` jar, `code/backend/core/src/main/resources/help/articles/*.md`, plus `help/sub-routes.json` (six deeper pages). A broken article stops the app at startup (`HelpLibrary`).
- Each message's system prompt lists the articles the caller may see (id, title, summary only), worked out from their navigation feed; `core.read_help_article` reads one by id, `core.search_help` is the keyword fallback. A hidden article answers "not found", the same as an unknown id. `code/backend/core/src/main/java/com/infinevo/core/ai/help/`.
- `HelpArticlesMatchTheMenuTest` (in `app`) fails when an article names a screen that is not in the full menu or an action nothing declares.
- No migration. Built by Claude. The founder reviews the article wording; a correction is a file edit.
- **Next:** `W-114.12`.

## 2026-11-26 — W-102 employee onboarding tasks on `main` (`8af9d9fc`)

| Ticket | What | Where |
|---|---|---|
| `W-102` | Settings › **Onboarding templates**; a checklist made when an employee is created; **Onboarding** tab on the employee page; **My Onboarding** panel in the portal (upload, mark done) | `code/backend/core/src/main/java/com/infinevo/core/onboarding/`, `code/frontend/src/core/onboarding/`, `code/frontend/src/shell/portal/panels/MyOnboarding.jsx`; V201, V206 |

- Carved from krushna's `feature/krushna-specs`; one independent read (1 High, 3 Medium, 2 Low) all fixed; CI caught the portal panel reading outside a transaction.
- Existing employees and bulk-imported ones get no checklist; HR can assign the default one by hand.
- **Next:** `W-106.1` from krushna's branch.

## 2026-11-26 — W-89 quarterly TDS return on `main` (`e36f75c3`)

| Ticket | What | Where |
|---|---|---|
| `W-89` | Payroll › **Quarterly TDS return**: record challans (whole rupees), allocate each to employees' TDS on paid runs of its quarter (capped by the TDS and by the challan), see what is not covered and every reason the portal file is blocked, download the statement CSV and the **Form 138** `.txt` (Q1–Q3, FVU 1.2 layout), mark the quarter filed with its 15-digit token (locks it; reopen for corrections). Q4: the year's salary statement CSV. Payroll › Settings › **TDS deductor**: TAN, PAN, signatory and the file's contact details | `payroll/challan/`, `payroll/compliance/form24q/` (`Form138File`, `Form138DeductorResolver`, `Form138States`), `V225`–`V227`, `form24q/Form24QPage.jsx`, `form24q/ChallanAllocationDrawer.jsx`, `settings/TdsDeductorSettings.jsx` |

- Rebuilt from mohit's `feature/mohit-branch-2-w89-specs` after review; his 24Q FVU formatter was replaced, not fixed (founder: Form 138 now).
- A pay run belongs to the quarter of the day it was paid (Form 138 refuses a payment date outside the quarter); Annexure II stays on salary months, like Form 16.
- **Left:** the Form 138 Q4 file (layout unpublished); correction and nil statements; government book-entry deductors; run the `.txt` through Protean's FVU before the first upload.

## 2026-11-25 — W-114.10 AI helper 30-day chat deletion on `main`

- A nightly worker job (`0 30 2 * * *`, ShedLock `ai_chat_retention_sweep`) deletes AI chat data older than 30 days: messages by their own age, action intents by age whatever their status, sessions by last activity. `code/backend/worker/src/main/java/com/infinevo/worker/retention/AiChatRetention*.java`.
- Runs as `retention_user` with each customer bound, in batches of 500, same pattern as the audit sweep; every run is logged as a retention run. `WORKER_AI_RETENTION_DRY_RUN=true` counts without deleting.
- `V230` grants `retention_user` SELECT and DELETE (no UPDATE) on the three chat tables and adds two `(tenant_id, created_at)` indexes. No new table.
- Deleting an old message under a recent intent clears the intent's `message_id` (the existing `ON DELETE SET NULL`); an IT proves it as `retention_user`.
- Built by Claude; one independent read (one Medium fixed by that IT; one Low accepted: the sweep does not restore a tenant bound before it ran, as the job never has one).
- **Next:** `W-114.11`–`.16` and `.22`, one after another (they share the chat code).

## 2026-11-25 — W-88.2 bank file templates on `main` (`237fbec2`)

| Ticket | What | Where |
|---|---|---|
| `W-88.2` | Payroll › Settings › Bank files: templates of named columns (a catalogue field, fixed text or serial), date/amount formats, CSV or Excel, header switch; built-in "Generic bulk NEFT" (W-88's layout) can be copied. Pay run page: **Bank file…** drawer — template, everyone or ticked employees, preview with who is left out and why, make the file; a **Bank files** card lists every file made and downloads it again | `payroll/payrun/bankfile/` (`BankFileTemplate*`, `BankFileExport*`, `BankFileValues`, `BankFileField`), `V224__bank_file_templates.sql`, `settings/BankFileTemplates.jsx`, `settings/BankFileTemplateEditor.jsx`, `payrun/BankFileDrawer.jsx`, `payrun/BankFileHistory.jsx` |

- Built by Claude to the founder's 2026-11-25 design. W-88's omission rules are shared (`BankFileService.run`), so the one-click file and the templates agree on who is paid.
- Files are tenant `EXPORT` documents; a storage failure fails the request, so every file the bank gets is in the history.
- **Left:** fixed-width text layouts; PAN and custom fields are not in the catalogue; department filter in the picker is a search box; if the history row fails to save after the file is stored, the stored blob is left unreferenced.

## 2026-11-25 — W-114.7 AI helper Payroll tools on `main`

- Four read-only tools on the caller's own data: paid payslips list, one payslip by month, tax declaration, tax summary. No employee or run id taken; the login must be the context's employee. `code/backend/payroll/src/main/java/com/infinevo/payroll/ai/`.
- Amounts are `BigDecimal` written as two-decimal text with `"currency": "INR"`; no `double` or `float`. Results carry no database id.
- A month with a REGULAR and an OFF_CYCLE run answers the REGULAR payslip and lists the others under `otherPayslipsThisMonth`.
- The tax tools look the declaration up first and answer a plain sentence when there is none, so a question never creates a draft.
- Built by Claude; one independent read (one High fixed: off-cycle months; one Low recorded below).
- **Known, left:** the mapper drops the payslip's employee block (PAN, UAN, bank) instead of leaving it for the `W-114.4` mask, as rule 6 said. Safer, and matches rule 5's field list. The licence gate and the IT follow the `.6` pattern (registry by `payroll.` prefix; IT in `payroll`). `PayrollTestApp` gained a `TenantClock` bean.
- **Next:** `W-114.8` apply leave with confirm.
## 2026-11-25 — W-114.9 AI helper Confirm and Cancel cards on `main`

- `ActionCard` under a helper message that carries `proposedAction.intentId`: Confirm, Cancel, a countdown, and every end state (Done with link, Cancelled, Expired, Failed with reason, permission gone, helper off, action gone). `code/frontend/src/shell/assistant/`.
- The card takes `intentId` only and draws title, fields, status and expiry from `GET /api/v1/ai/actions/{intentId}`; no model text reaches it. Confirm and Cancel send no body. Nothing cuts text.
- `actionLinks.js` holds the one "done" link, `core.leave.apply` → `/me/leave/requests/{id}`; later actions add a line each.
- Built by Claude; one independent read (three fixed: countdown out of the live region, re-ask after a failed 0:00 check, 404 is an end state). 58 Vitest tests, lint 0, build green.
- Uses the `W-114.8` endpoints, merged just before it. **Next:** `W-114.7`, then `W-114.10`.
## 2026-11-25 — W-114.8 AI helper applies leave after Confirm on `main`

- Tool `core.propose_leave_request` checks the request with the leave service and stores a 15-minute intent; nothing reaches `core.leave_request` until Confirm. `code/backend/core/src/main/java/com/infinevo/core/ai/action/`.
- `POST /api/v1/ai/actions/{id}/confirm` and `/cancel`, `GET /api/v1/ai/actions/{id}`. Confirm takes no body, holds the row lock, re-checks helper switch, permission, module and employee profile, runs the stored payload once, and answers the first result again on a repeat.
- The card's summary and fields are built from the stored payload on every read (rules C1, C2). On the next turn the model is told the outcome as a fixed line (C9).
- `LeaveRequestServiceImpl.validateApply` holds the checks moved unchanged out of `createRequest`; the Leave screen is unchanged.
- Built by Claude; one independent read, approve (two Lows fixed: ids stripped from the refusal line the model reads, a failed card link is logged).
- **Known, left:** the card's "Days" is the count at proposal time; the leave service counts again at Confirm. Cancelling a confirmed intent answers `409 AI_ACTION_CONFIRMED`. The model's tool result carries no intent id; the browser gets it in `proposedAction`.
- **Next:** `W-114.9` cards (built, waiting on this), then `W-114.10`.
## 2026-11-25 — W-88 bank salary file on `main` (`6600fed2`): mohit's build, rebased and reviewed

| Ticket | What | Where |
|---|---|---|
| `W-88` | Generic bulk-NEFT CSV for an approved or paid pay run; `GET /api/v1/payroll/payruns/{id}/bank-file` under `payroll.bank_file.export`; `X-BankFile-*` headers carry the totals and the omitted employee numbers; a confirm dialog names who is left out before the file saves | `payroll/payrun/bankfile/`, `PayRunController`, `RunPage.jsx`, `payrunService.js` |

- Built by mohit on `dev-mohit` (2026-11-14 to 11-19), rebased onto `main` by Claude (three "keep both" conflicts with `W-95` in `RunPage.jsx` and its tests). No migration.
- One independent read: approve with findings. Fixed on the branch: the omitted list named every employee (Claude's own find), the omitted numbers now reach the client (`X-BankFile-Omitted-Employee-Numbers`), the dialog names all omission reasons and lists the numbers, a success message when nothing is omitted, one pass over the run instead of two, the WARN log carries the net pay not in the file, the spec describes the confirm-before-save flow.
- **Left:** `BankFileExportEndpointIT` boots without the permission aspect, so it does not exercise the guard (`PayRunGuardIT` does); no unit test for CSV escaping (`CsvWriter` does it); a 409 or 403 on the blob download shows a generic error, same as the existing export.
- **Plan changes (founder 2026-11-25):** `W-107`, `W-108` out; `D-155` moves to the end; no CA wait for `W-87`, `W-89`, `W-90`, `W-91`, `W-92` — built to the public formats, the CA checks the first real file; `W-87` and `W-89` stay code done until a portal upload succeeds.
- **Next (`W-88.2`):** the founder's template builder — named columns from a field catalogue or fixed values, saved templates per bank, pick all/filtered/ticked employees, file stored on the run. `V224`–`V226`.

## 2026-11-25 — D-22 and D-30 on `main` (`d13e4062`): invitations can be deleted; terminated list shows the last working day

| Defect | What |
|---|---|
| `D-22` | A revoked, declined or expired invitation has a Delete action (user and employee kinds); pending or accepted rows keep their record. `DELETE /api/v1/user-invitations/{id}`, `DELETE /api/v1/employee-invitations/{id}` |
| `D-30` | Employee directory, filter Terminated: a "Last working day" column; the list summary now carries `terminationDate` |

- Built by Claude. No migration. Tracker also closes `D-17`, `D-19`, `D-21`, `D-26` as stale, marks `D-134`/`D-136`/`D-137` fixed on main (`c353960e`, `b7fc8b3b`), and opens `D-155` (security: guard test for `hrms`/`payroll`/`app`, Front Door origin check, RLS policy shape — the unbuilt remainder of `W-57.1`, `W-57.2`, `W-58`, closed in INFRA-TRACKER).
- **Founder 2026-11-25:** standing approval extended to every open ticket and defect; developer side branches (`dev-mohit`, `feature/mohit-branch-2-w89-specs`, `feature/mohit-branch-3-w90-fnf`, `feature/krushna-specs`) are reviewed and merged, not rebuilt. Order: `W-88` → `D-155` → `W-89`, `W-87`, `W-92` → `W-90`, `W-91`, `W-103` → krushna's `W-85`, `W-86`, `W-104`, `W-102`, `W-106` → `W-116`, `W-101`, `W-100` → `W-107`, `W-108`, `W-112`, `W-110`, `W-111`, `W-109`, `W-115`. `W-114.7+` continues alongside. Out: `W-98`, payslip PDF, `W-99`, `W-64`, `W-66`, `W-118`, `W-94`, migration.
- **Left (reviewer F-2):** deleting an `EXPIRED` tenant-admin invitation drops that tenant from the platform's waiting-admin list (`V168`); only the tenant's own `core.user.manage` holder can do it.
- One independent read: approve, two Low; F-1 (a time-expired `PENDING` row could not be deleted without a revoke) fixed on the branch.

## 2026-11-24 — W-114.6 AI helper HRMS tools on `main`

- Five read-only tools on the caller's own data: today's clock status, clock sessions, regularizations, one timesheet week, timesheets. 93-day cap; no employee id taken; the login must be the context's employee. `code/backend/hrms/src/main/java/com/infinevo/hrms/ai/`.
- Shared input, id-stripping and quoted-text helpers moved to `core/ai` (`AiToolInputs`, `AiToolResults`, `AiUntrustedText`); Core tools unchanged in behaviour.
- Built by Claude; one independent read (one Low fixed: a permission refusal no longer says "no employee record").
- **Known, left:** the HRMS licence gate is in `AiToolRegistry` (by the `hrms.` name), not in the provider; the integration test is in `hrms` against the registry, not in `app` with the stub model.
- **Next:** `W-114.7` Payroll read-only tools.
## 2026-11-24 — D-49 and D-51 on `main` (`b2642fc5`): leave import; Sayeed's October defect rows settled

| Defect | What |
|---|---|
| `D-49` | Leave import: the Leave Year box is a dropdown built from the company's leave year start month; an April company sends `2026-27`, a January one `2026` |
| `D-51` | Leave import: a "Download error report" button opens the stored report |
| `D-54`, `D-57` | Rows corrected: both were fixed on `50ea654d` (2026-10-14) |
| `D-43`–`D-48` | Cancelled by the founder 2026-11-24: by design in the specs, or small improvements |

- Built by Claude on `dev-claude-d49-d51`. Frontend only, `core/leave/LeaveImport.jsx`.
- **Left:** the on-screen table of failed rows (`W-46.2`) needs the import reply to carry the rows; not checked that an HR login may fetch the error report's document link.
- **Sayeed has no open defect.** His queue is `W-112`, `W-110`, `W-111`, then `W-87` and `W-92` after the CA review.

## 2026-11-24 — W-95 and W-93 on `main` (`6833cd7b`): ESI and PT reports, guided statutory setup

| Ticket | What | Where |
|---|---|---|
| `W-95` | ESI and PT return files (XLSX, CSV) for a computed, approved or paid regular run; Statutory Returns menu on the pay run page; off-cycle runs refused | `statutory/report/`, `RunPage.jsx` |
| `W-93` | Guided setup wizard for EPF, ESI and PT at Payroll › Settings; a PT registration number is stored without copying slabs, and the pay run uses the reference slabs when an override has none | `statutory/guided/`, `ProfessionalTaxServiceImpl`, `GuidedStatutorySetup.jsx` |

- Built by Sayeed on `dev-sayeed`; one independent read per ticket, findings fixed by Sayeed and then by Claude on `dev-claude-sayeed`; CI green on `246f0809` (same files). No migration.
- **Founder decisions 2026-11-24:** PT number stored without a slab copy; `W-87` stores EPF, EPS and EDLI wages on the pay run; `W-92` LWF rules live in a dated reference table with no customer override.
- **Specs on `main`, not built:** `W-87`, `W-92` (both wait on the CA), `W-110`, `W-111`, `W-112`. `W-110` proposes a minimum group of 5 for anonymous results: founder to confirm.
- **Left:** the ESI wage column is rebuilt at report time, not stored (`W-87` fixes it); ESI stops the month wages cross the ceiling, with no contribution-period carry-on (CA to confirm).
- **Branches:** `dev-claude-sayeed` can be deleted; `dev-sayeed` resets to `main`. `dev-sayeed-statutory-epf-pt` and `W-69-document-migration` hold nothing unmerged and can be deleted.

## 2026-11-24 — D-153, D-154 on `main`: tax workings keep their amounts; background recalculation no longer refused

| Ticket | What | Commit |
|---|---|---|
| D-153 | `Money` writes as its amount in JSON: tax workings and the history and recalculate APIs keep their numbers | `a1461088` |
| D-154 | Background tax recalculation reads the date of birth through a tenant-scoped system read, not the caller's `core.employee.read` | `7f1b7850` |

- Built by Claude; one independent read each; CI green on the branch.
- **Left:** recalculations that failed before D-154 stay on the failures screen until retried.
- **Left:** workings stored before D-153 keep no amounts until that employee's year is recalculated.
- **Branches:** `dev-claude-d153`, `dev-claude-d154` reset to `main`.

## 2026-11-24 — D-150 to D-152 on `main`: Form 16, officer TDS, proof screens

| Ticket | What | Commit |
|---|---|---|
| D-150 | Form 16: true salary when old-regime income is floored; an "Approved, not yet paid" line; a nil statement when there is no TDS record | `86a71006` |
| D-151 | Officer TDS figure sticks (recalculation leaves a suggestion); tax recalculation failures screen; cancelling an approved run reopens its month. `V223` | `deba472a` |
| D-152 | Proof-of-investment screens: employee receipts tab, officer verification queue and review drawer, chase list with the POI reminder; inbox link. Closes D-95 | `985b1ec2` |

- Built by Claude; one independent read each, defects fixed on the branch, CI green.
- ~~**Left:** the stored tax working holds no amounts (`Money` has no JSON serializer).~~ Fixed by D-153 (`a1461088`).
- **Left (D-151):** ~~a background recalculation can fail on `core.employee.read`~~ (fixed by D-154, `7f1b7850`); no isolated test of the lock DELETE policy.
- **Branches:** `dev-claude-d150` to `dev-claude-d152` reset to `main`.
- **Left (D-152):** payroll officers see proofs read-only (verifying needs `payroll.proof.review`); no screen for proof item comments.

## 2026-11-24 — D-149 Form 16 fixes on `main`

| Ticket | What | Commit |
|---|---|---|
| D-149 | Form 16: tenant name as deductor, designation by name, full PAN, a Part B working that adds up under both regimes, a separate NO_COMPUTATION note, employee names on the Part A list, an error on a failed download, dashes when there is no statement | `dfbd5a75` |

- Built by Claude; one independent read, no blocking defect; CI green on `a1b2bdb7`.
- **Since fixed:** F-2 by D-150 (`86a71006`); the PAID-only rule and the 404 were changed by D-150 at the founder's word. Was: F-2: under the old regime, a house-property loss that floors gross total income at 0 overstates the printed gross salary (`Form16Assembler.java:194`). By spec, not changed: only PAID runs count; no TDS record gives 404. The founder was asked whether to change either.
- **Branch:** `dev-claude-d149` reset to `main`.

## 2026-11-24 — D-144 to D-148 on `main`: ledger pickup month, TDS screens, tax declaration fixes

| Ticket | What | Commit |
|---|---|---|
| D-144 | A pay input for a locked month stays in that month until the run is approved; an approved month refuses hand entries (409); cancel releases the lock; approve is refused when inputs arrived after compute. Closes D-138. `V220`, `V221` | `d58fc4e2` |
| D-145 | Employee TDS box disabled with a note while company TDS is off; TDS card and officer edit drawer on the Salary tab; `TdsSpread` shared by the pay run and the card | `9aaea36d` |
| D-146 | A deduction can be entered for any future month; grid cap and server rule both removed | `68938a69` |
| D-147 | Failed tax recalculations are recorded (`payroll.tax_recalc_failure`, `V222`) and retryable; a new TDS record starts at the earliest open month; the officer's read never creates a declaration | `93759220` |
| D-148 | New-regime tax counts declared other income and net let-out income | `4606884a` |

- Built by Claude, one branch per ticket, one independent read each, CI green on every branch. D-145 and D-147 met in `EmployeeTdsServiceImpl`; resolved at merge and retested.
- **Left:** no screen lists tax recalculation failures (API only); a compute that stalls and resumes can miss an entry written in between; a run cancelled after approval keeps its month closed; an officer's manual TDS figure is replaced by a later declaration, proof verification or salary revision.
- **For the migrated company:** company TDS stays off; Antoday's TDS is to be settled from the new officer TDS card at the founder's word.
- **Branches:** `dev-claude-d144` to `dev-claude-d148` reset to `main`; they can be deleted.

## 2026-11-24 — W-114.5 AI helper chat drawer on `main`

- Ask button (only when the customer's helper is on) and a slide-over drawer: ask, read, New chat, Past chats, delete; full width on a phone; answers rendered as plain text only. `code/frontend/src/shell/assistant/`, one mount in `AppShell.jsx`.
- Built by Claude; one independent read (one Medium fixed: a late-loading past chat no longer overwrites the open chat), CI green on `0ab0c679`.
- **Known, left:** the button's status is read once per shell mount, so it does not refresh when a platform admin starts or ends impersonation.
- **Next:** `W-114.6` HRMS read-only tools.

## 2026-11-23 — W-114.4 AI helper answers questions on `main`

| What | Where |
|---|---|
| `POST /api/v1/ai/sessions/{id}/messages`: masking (PAN, Aadhaar, bank, IFSC, UAN, ESI, tokens) before storing and sending; tool loop (5 rounds), last 20 messages; Azure OpenAI client on `/openai/v1` with managed identity; stub model when `INFINEVO_AI_ENDPOINT` is blank; seven own-data Core tools with ids stripped; per-user limit 10/min and 200/day (`AI_RATE_LIMITED`) | `core/ai/`, `app/application.yml` `infinevo.ai.*` |
| Azure model capacity raised to 100K tokens a minute (live and in Bicep) | `infra/azure/` |
| Specs hardened after the research review; new parts `W-114.23`–`.25` | `docs/target-state/features/W-114-*` |

- Built by Claude; one independent read (one High fixed: identity client id now falls back to `AZURE_CLIENT_ID`), CI green on `deef0e00`.
- **The live app still runs the stub model**: setting `INFINEVO_AI_ENDPOINT` and `INFINEVO_AI_DEPLOYMENT` on the app is a live change, founder's go needed.
- **Next:** `W-114.5` chat drawer.

## 2026-11-23 — W-114.3 AI chat sessions and tool registry on `main`; W-114.2 AI resources deployed

| What | Where |
|---|---|
| `core.ai_session`, `ai_message`, `ai_action_intent` with RLS; `core.ai.use` granted to every system role (backfill + trigger for new customers). Own-chat API: `POST/GET /api/v1/ai/sessions`, `GET …/{id}/messages`, `DELETE …/{id}` — another user's chat is 404 | `V200`, `core/ai/AiSession*` |
| `AiToolProvider`/`AiTool`/`AiToolRegistry`: a tool's name prefix (`core`/`hrms`/`payroll`) is its module licence; hidden and refused without the action or the licence; registry hands out descriptors only | `core/ai/AiTool*` |
| Azure OpenAI `oai-infinevo-dev` (South India, `gpt-4.1-mini` Standard, private endpoint only, keys off, ₹5,000 budget) deployed through `infra/azure/ai-only.bicep` | `infra/azure/` |

- Built by Claude, one independent read each, CI green. **Do not run the full `deploy.sh` on the live environment** until the hand-made Front Door custom domain, WAF link and storage lockdown are in Bicep.
- **Next:** `W-114.4` model gateway with masking.

## 2026-11-23 — W-114.1 AI helper switch and monthly cap on `main` (`47c316c4`)

| What | Where |
|---|---|
| Platform admin sets an AI helper switch and a monthly request cap per customer on the tenant page; off for every customer by default. `core.ai_usage` counts requests per tenant and UTC month; `AiAccessGate` refuses when off (403) or at the cap (429); `GET /api/v1/ai/status` | `core/subscription/`, `core/ai/`, `core/admin/TenantDetail.jsx`, `V192` |

- Built by Claude on `dev-claude-w114`, one independent read (no defects, two low notes), CI green on `368383d2`. No AI model is called yet.
- **`W-114` is 22 parts, built by Claude** (taken over from karma 2026-11-23). Specs `.1`–`.10` are on `main`; `.11`–`.22` are not written. Model: a GPT model on Azure OpenAI (`D-61`).
- **Also on `main` 2026-11-23:** backend image limit 290 MB and the runtime base image pinned by digest (`65dfd30f`); mohit's fix for two order-dependent tests (`EmployeeSelfServiceIT`, `JobStatusTenantIT`) came in with this commit.
- **Left:** the helper is not to be switched on for a real customer until `W-114.10` (30-day chat deletion) is on `main`.
- **Newly unblocked:** `W-114.3`.

## 2026-11-23 — D-143 statutory flags editable from the Salary tab on `main` (`75216f54`)

- The statutory card on an employee's Salary tab has an Edit action that saves PF, ESI, PT, LWF, EPS, director and TDS applicable alone; no salary version is touched. Frontend only, `payroll/salary/`.
- Built by Claude on `dev-claude-d143`, CI green on `22a6752f`.
- **Also on `main` since 2026-11-19 (`954fcba3`):** krushna's 13 specs, corrected and approved; `W-85` split into `W-85.1` and `W-85.2`. Code for them is on `feature/krushna-specs`, not merged.
- **Branches:** `dev-claude-d143` reset to `main`; it can be deleted.

## 2026-11-13 — D-142 locked-month loss of pay on `main` (`d281593f`)

- A loss of pay entry for a locked month is stored under the next open month. The screen now says so in a dialog and shows that month. Frontend only, `hrms/lossofpay/`.
- **Open question for the founder:** refuse a locked month outright instead of posting forward. The ledger treats every input kind this way, so it would be a core change.
- **Branches:** `dev-claude-d142` reset to `main`.

## 2026-11-13 — D-140 manual loss of pay and D-141 TDS switches on `main` (`30b8fbaf`)

| What | Where |
|---|---|
| HR enters loss of pay days by hand on HRMS › Loss of pay; rows post to the pay input ledger as LOP_DAYS and the next regular run deducts them; reversible. The ledger gains a `note` column (V191); hr gets `core.pay_input.read/write` (V189) | `hrms/lossofpay/`, `HrmsNavigation.java`, `core/payinput/` |
| TDS company switch (`payroll.tds_setting`, V190) at Payroll › Settings › TDS; per-employee "TDS applicable" on the statutory profile; the pay run writes no TDS line when either is off | `statutory/settings/`, `salary/EmployeeStatutoryProfile*`, `tds/TaxLineContributor.java`, `payroll/settings/TdsScreen.jsx` |

- Built by Claude on `dev-claude-d140-d141`, one independent read (three defects fixed), CI green on `6bda8a6a`.
- **Left:** unpaid leave type that writes LOP on approval; the Loss of pay screen does not show a month's locked state (a locked month posts to the next open month with a warning); manual LOP is not shown separately from leave LOP on the slip; the run row has no `payable_days`.
- **For the migrated company:** switch company TDS off at Settings › TDS and recompute October to remove the TDS catch-up.
- **Branches:** `dev-claude-d140-d141` reset to `main`.

## 2026-11-13 — D-139 employee list keeps its place on `main` (`bbe2bdf8`)

| What | Where |
|---|---|
| The employee list's page, size, search, status and deleted filters live in the URL; a row click hands that URL to the employee page, whose back arrow returns to the same page with the row highlighted. The search box suggests matching employees after two letters and picking one opens that employee | `EmployeeList.jsx`, `EmployeePage.jsx`, `core-ui.css` |

- Built by Claude on `dev-claude-d139`, one independent read (one minor defect fixed), CI green on `77a45b09`. Frontend only.
- **Left:** list → employee → Leave → back to the employee loses the list URL, so the back arrow then goes to plain `/employees`; delete returns to the plain list.
- **Note:** Sayeed's commit `0eeb390e` on `main` also uses the numbers D-138 and D-139 for leave balance work that has no tracker row; those need their own numbers.
- **Branches:** `dev-claude-d139` reset to `main`; it can be deleted.

## 2026-11-13 — W-117 component type on the salary screens on `main` (`1f7b703c`)

| What | Where |
|---|---|
| Components list, the employee's Salary tab and the salary setup dropdown show a component's type — Fixed, Variable with its frequency, Scheduled, One-time, FBP — in place of its code; the code stays in the row's drawer | `componentType.js`, `ComponentsScreen.jsx`, `SalaryTab.jsx`, `SalarySetupDrawer.jsx` |

- Built by Claude on `dev-claude-w117`, one independent read (no defects, three low notes), CI green on `c59170af`. Frontend only.
- **Left:** a deactivated component still on a structure shows a dash like a deleted one, because the catalogue returns active components only.
- **Newly unblocked:** nothing — no ticket waited on `W-117`.
- **Branches:** `dev-claude-w117` reset to `main`; it can be deleted.


## 2026-11-10 — W-73.6 follow-up on `main` (`1ebaf508`): arrear into a still-open month

| What | Where |
|---|---|
| A scheduled earning may start in a past month unless its inputs are locked or its regular run is APPROVED or PAID | `ScheduledEarningServiceImpl.create`, `isClosed` |
| "Refresh scheduled earnings" on a regular DRAFT run writes the month's due schedules to the ledger; `POST …/payruns/{id}/refresh-scheduled-earnings`; 409 past DRAFT | `PayRunServiceImpl.refreshScheduledEarnings`, `RunPage.jsx` |

- Built by Claude on `dev-claude-w73-6`, one independent read (one defect fixed: refresh after Lock would have redirected the row to the next month), CI green on `9fcd84bd`. Spec §4 and §7 amended.
- **Migrated company, data fix 2026-11-10 (rows tagged `claim-fix-2026-11-10`):** the five legacy-approved reimbursement claims had no ledger row, so no target run could pick them up; one `REIMBURSEMENT` pay input each was posted to `2026-09` and the claims linked. The Sept 2026 run is still DRAFT: lock and compute to include them.
- **Why the arrear route:** legacy had no arrear handling either, and the target has no ARREAR ledger kind. For the one September joiner-arrear the officer ticks Scheduled on the Arrear component, schedules it for `2026-09` on the Salary tab, presses the new button on the Sept run, then locks and computes.
- **Left:** no lower bound on a past month (a month with no run and no lock passes; the instalment lands in a later run as overdue); payslip prints "One-time payout" for a scheduled instalment; nine consultants carry a different name in legacy payroll (the payee) than in HRMS, and only the HRMS name was migrated — a payee-name field is its own ticket.
- **Branches:** `dev-claude-w73-6` and `dev-claude-w84` can be deleted.

## 2026-11-05 — W-84.1 + W-84.2 plans and employee limit on `main` (`27ec17ae`)

| Ticket | What |
|---|---|
| `W-84.1` | Plan (Starter/Growth/Enterprise), support plan (Standard/Priority) and employee limit per tenant; platform admin sets them on the tenant page's Plan card; `NULL` limit = unlimited, what every tenant starts with; tenant list shows employees / limit. `V188` |
| `W-84.2` | Add, CSV import and reactivate from Terminated refused with `409 EMPLOYEE_LIMIT_REACHED` once the live count (not deleted, not Terminated) would pass the limit; `GET /api/v1/employees/limit`; "N of M employees" badge with a warning at the limit |

- Built by Claude on `dev-claude-w84`, one independent read (7 findings: 2 fixed, 5 deferred as cosmetic or out of scope), CI green on the rebased head.
- **Decisions 2026-11-05 (founder):** the admin types any limit, the plan is a billing label only; `PAST_DUE` keeps blocking nothing; prices stay in `W-94`.
- **Newly unblocked:** `W-115` (support tickets read the support plan), `W-94` (billing, still waits on prices). `W-116` company locale logged, Priority 1, not specced.
- **Left:** import room count can over-refuse one row when an earlier row fails in create for another reason; at-limit badge is a warning line, not red text; Reactivate refusal is a dialog. A plan change's audit row sits under the platform tenant.
- **Branches:** `dev-claude-w84` and `dev-claude-w84-rebased` can be deleted.

## 2026-11-05 — W-83.6, W-81.1, W-82.1 on `main` (`8a34141a`): krushna's screens on the new look

| Ticket | What landed |
|---|---|
| `W-83.6` | Core lists: one strong text per row, ids and codes secondary, section headings plain |
| `W-81.1` | HRMS screens on `PageHeader` and tokens; timesheet weekends grey, red only for a real problem; hex lint covers `src/hrms` |
| `W-82.1` | Payroll screens on `PageHeader`; amounts right-aligned via `MoneyText`; hex lint covers `src/payroll` |

- **Dropped at merge:** krushna's own `W-83.5` commit, a duplicate of `02a94f5e`; main's shell and theme (`W-83.5`, `W-83.7`) kept.
- **Left (cosmetic, krushna):** duplicate back links on six HRMS screens; heading repeated on two payroll screens; pay-run tiles, Form 16 and tax summary amounts not yet `MoneyText`; `breadcrumbs` prop passed to `PageHeader` which ignores it; no alignment test for `W-82.1`.
- **Next:** krushna resets `feature/ui-professional-specs` to `main`. UI redesign queue (`W-80`–`W-83`) is empty.

## 2026-11-05 — W-83.5 (`02a94f5e`) and W-83.7 (`e92d7878`) new look on `main`

| Ticket | What |
|---|---|
| `W-83.5` | 44 px table rows, 40 px menu rows, content capped at 1440 px, top bar down to logo, company and user (tagline and roles in the user menu), tighter `PageHeader`, one-line impersonation banner. `shared/theme.test.js` pins the density values |
| fixes `61827acf`, `743db4b7`, `c9c73272` | Employee list after W-83.2 on Azure: Name column wrapped letter by letter, then overflowed; now fixed widths (1,100 px), scrolls inside its card, "Joined" header, email and name ellipsis |
| `W-83.7` | White side menu with icons, collapsible to 64 px (choice lasts the page: W-45 §5b forbids browser storage), Inter bundled from `@fontsource-variable/inter`, borders not shadows, `shared/ui/StatusDot`, employee list header sticky below the top bar. Founder approved from screenshots; one read, five findings fixed |

- Built by Claude on `dev-claude-w83` (founder reassigned from krushna 2026-11-05 so the look lands while krushna restyles HRMS and Payroll). One independent read; two missing spec tests added before the squash.
- **Decisions 2026-11-05 (founder):** tables, not card grids, for admin lists; W-83.5 look approved from screenshots; `RowActions` deferred to `W-83.6` since `/employees` has no Actions column.
- **Left:** collapse choice not remembered across a reload (needs a server-side preference, own ticket if wanted); `RowActions` and sticky headers on other lists ride with `W-83.6`, `W-81.1`, `W-82.1`.
- **Next:** Krushna: `W-81.1` → `W-82.1` → `W-83.6`, each from a fresh `main`. `dev-claude-w83` reset to `main`.

## 2026-11-05 — W-83.1–.4 new look on `main` (`25c1ac5f`)

| Ticket | What |
|---|---|
| `W-83.1` | Theme values (royal blue, sky blue, slate), `shared/ui/PageHeader`, `shared/ui/MoneyText`, lint rule against hex colours in `shared`, `core`, `shell` |
| `W-83.2` | First 22 Core screen files on `PageHeader` and tokens; "N employees" badge replaces the wrong "Active Staff" count; headers wrap on a phone |
| `W-83.3` | Remaining Core screens; 0 hex colours in `src/core` |
| `W-83.4` | `/me` panels and payslip page; `MoneyText` on amounts |

- Built by Krushna on `feature/ui-professional-specs` (four commits, CI green on each), one read before the squash. Visual only: no backend, route, permission or element id changes. Specs for the six tickets written 2026-11-04 (`87dcdcda`); the branch's W-80/81/82 drafts dropped.
- **Decisions 2026-11-04 (founder):** timesheet weekends turn grey in `W-81.1` (reverses the `D-137` look); description stays inline and mandatory; Approve and Pay stay two steps; no payslip Download or proof review.
- **Left:** nine inline `borderRadius` styles (`EmployeeImport`, `MasterTable`, `ApplyWfh`); `EmployeePage` and `MyRequests` keep their own headers; jargon subtitles on `LeaveRequests`, `LeaveTypes`; payroll keeps old blues until `W-82.1`. Not checked in a browser.
- **Next for krushna:** `W-81.1`, then `W-82.1`, both Ready. **Branches:** `feature/ui-professional-specs` and `dev-claude-w80` can be deleted; krushna resets `dev-krushna` to `main`.

## 2026-11-03 — W-80.1 phone-friendly shell on `main` (`7feeca1d`)

| Ticket | What |
|---|---|
| `W-80.1` | Below 768 px: side menu in a drawer behind a menu button, compact header, tables scroll sideways, side drawers full width, inputs capped at screen width, tighter padding (`shell/phone.css`). Nothing changes at 768 px and wider |

- Built by Claude on `dev-claude-w80`, one independent read (5 findings, all fixed: long tenant name now ellipsed, drawer closes on re-pick, 767.98px breakpoint, two test fixes), CI green.
- Test `matchMedia` stub now answers width queries against `innerWidth` (1024 in jsdom), so suites render at desktop width.
- **Left:** fixed pixel widths inside screens (44 files) — `W-80.2` core, `W-80.3` hrms, `W-80.4` payroll, not written. Not yet checked by eye at phone width.
- **Branches:** `dev-claude-w80` can be deleted.

## 2026-11-02 — W-77 leave expiry on `main` (`663934d1`); migrated company leave fixed in data

| Ticket | What |
|---|---|
| `W-77.1` | A balance on a switched-off or ended leave type comes back `expired`; Allocations shows only current types as columns and tags expired balances |
| `W-77.2` | My Leave tags expired balance cards and lists them last |

- Migrated company leave, data fixes 2026-11-02 (rows marked `leave-fix-2026-11-02`, `leave-merge-2026-11-02`, `emp-merge-2026-11-02`): missing allocations added, request leave types set from legacy `leave_manual_days`, used days linked to requests; leave types merged to one per kind (CL, SL, EL, CO, PRL), old ones switched off; P068-H35 merged into P068 (same person), P068-H35 and P073-H98 suspended.
- 13 pending requests dated 2025 stay pending (founder): approving one books it to an empty 2025 allocation — reject only.
- **Left for HR:** reset / carry-forward on the new policies; 2027 allocations by import in January; Comp Off given per person.
- **Left:** Allocations column filter uses the browser date, the server UTC; the Allocate modal still offers ended types.

## 2026-11-01 — W-76 salary statutory switches on `main` (`aaf53c21`)

| Ticket | What |
|---|---|
| `W-76.2` | Salary screen: pre-fill only "in salary structure" earnings; EDLI / admin shown only when their switch is on; zero rows hidden; Salary-tab statutory card read only, LWF and Director in the drawer |
| `W-76.3` | Pay run applies PF / EPS / EDLI / admin / ESI from the current company switches and employee ticks every month; EPS only for ticked staff under the EPS age; employer PF / ESI structure switches display only (as legacy) |
| `W-76.4` | EPF / ESI settings: switch notes; EDLI / admin "in CTC" locked while out of the structure |

- `W-76.1` dropped: removing saved rows would have stopped employer PF being paid.
- Migrated company: ESI employer in CTC turned on (2026-11-01, matches legacy). EDLI / admin structure switches are off, as legacy, so EDLI / admin are no longer paid there.
- `caj-data-migration-dev` and its `data-migration` image deleted from Azure 2026-11-01 (migration done); its Bicep module, Docker files, CI job and `code/migration/` removed 2026-11-03 (git history keeps them).
- **Verification 2026-11-03 (sayeed):** Live verified on Azure Dev with `sahmad@infinevocloud.com` (TC-01 to TC-07 PASS: read-only statutory details card, unified drawer editor with LWF/Director, EDLI/admin structure omission, zero-rupee EPS elimination, ESI ceiling guard >21k, and Medical Allowance balancing fallback). Test execution log recorded in `.claude/outputs/2026-10-30-design-statutory-epf-pt-salary-structure.md` and `docs/qa/Infinevo_Manual_QA_Test_Plan.md`.
- **Left:** LWF not calculated; DOB lookup costs 2 queries per PF+EPS employee per run.
- **Branches:** `dev-claude-w76` can be deleted.

## 2026-10-30 — W-75 salary setup on `main` (`589f6a07`)

| Ticket | What |
|---|---|
| `W-75.1` | Balancing earning: the server sets it so the in-CTC total equals the CTC (employer EPF/ESI included, ESI against its ceiling); `POST …/salary/preview` with statutory lines and take-home, no write; statutory profile length checks (was `D-132`) |
| `W-75.2` | "Set up salary" drawer replaces `SalaryVersionForm`: rows from company defaults (was `D-127`), balancing Special else Fixed Allowance, statutory section with checks, live summary, Statutory Contributions table (from `D-130`) |

- Built by Claude on `dev-claude-w75`, one independent read (one defect fixed: Save now waits for the statutory profile), CI green.
- `D-126` (salary deductions), `D-128`, `D-129`–`D-131` dropped 2026-10-30; Sayeed's statutory design doc removed, its useful parts are in W-75.
- Migrated company (tenant `a0000000-…-0001`) data fixed the same day: EPF employer in CTC on, HRA % of Basic, Arrear type `arrear`. Nidhi Kumari still has no salary (founder: leave it).
- **Left:** the `DataIntegrityViolation`→400 handler has only a controller test; preview's PT code is `PT`, the pay run's is `PROFESSIONAL_TAX`.
- **Branches:** `dev-claude-w75` can be deleted.

## 2026-10-23 — D-105: Timesheet weekly entry inline description box and mandatory validation (sayeed)

| Fix | What |
|---|---|
| `D-105` | Timesheet weekly entry: replaced 240px comment note popover (`NoteCell` with `MessageOutlined`) with legacy-parity inline `Input.TextArea` (`placeholder="Description"`, rows=2, max 500) stacked under hours `InputNumber` in each day cell; enforced in `weekGrid.validate()` that description is strictly mandatory whenever `hours > 0`, and allowed to remain empty only when hours are 0 or blank |

- Built by Sayeed on `dev-sayeed`; verified with unit and component tests (`weekGrid.test.js`, `TimesheetWeek.test.jsx`, `npm run lint`).

## 2026-10-13 — Phase 4 of the screen audit on `main` (`D-84`–`D-87`); the `e2e` job is blocking

| Fix | What |
|---|---|
| `D-84` | Attendance settings: a failed load shows the error with Retry and no form, so Save cannot overwrite; "My days" loads the current month on its own |
| `D-85` | Tenant detail: NotFound only for a 404, other errors show the message with Retry; tenant list has an error state (`shared/ui/LoadError.jsx`) |
| `D-86` | Leave types offer Days only; DRAFT reads "Draft"; employee leave history mounts at `/employees/:id/leave`, linked from the employee page |
| `D-87` | Portal tabs ordered 1–7, Claims has an icon; tests guard both |
| CI | `e2e` job blocking since its first green run (`6a303fb5`): a screen that stops opening cannot reach `main` |

- Built by Claude on `dev-claude-p4`, one independent read, CI green.
- **The screen audit (`D-64`–`D-93`) is closed.** Open defects: `D-25` (proof-of-investment screens, needs `W-47`), `D-95`, Sayeed's `D-43`–`D-58` not yet fixed, Krushna's §9.4 items. Left from Phases 3–4 are listed in their tracker rows.
- **Branches:** `dev-claude-p3` and `dev-claude-p4` can be deleted; every `dev-<name>` resets to `main`.

## 2026-10-13 — Phase 3 of the screen audit on `main` (`D-78`–`D-83`, `D-53`, `D-56`, `D-58`)

| Fix | What |
|---|---|
| `D-78` | `shared/ui/format.js` + `StatusTag.jsx`: dates "1 Apr 2026", money "₹ 1,234.00", months "Apr 2026", status in words, applied across core, hrms and payroll; "Actions" on every untitled column |
| `D-79`/`D-80` | Every reply with a person id carries the name, one batch per page (`EmployeeService.displayNames`, new `ActorNameService` for Keycloak logins on pay runs); `EmployeePicker` searches as you type; Allocations and My Leave paged |
| `D-81` | Project errors show the server message |
| `D-82` | Finance sees names in pay runs (`employee_name` on run rows — finance has no `core.employee.read`, so the client lookup answered 403); off-cycle create gated on `payroll.run.execute`; claims filter hidden without employee read |
| `D-83` | FAILED pay run shows `failure_reason`; only a 404 reads "not found", other errors show the message with Retry |
| `D-53`/`D-56`/`D-58` | antd `Space` has no `orientation` prop — it was silently ignored, so profile groups rendered side by side one letter per line and the edit panel fell outside the card. `direction` everywhere; `MyProfile` on a Row/Col grid; double tab gap removed; balance cards equal height with a meter |

- Built by Claude on `dev-claude-p3`, one independent read, CI green. The e2e suite gained `checkSqueezedText` (text in a box under 48 px wide or wrapped past four lines fails the walk).
- **Left for later:** raw reference ids on `ClaimDetail`/`InstanceDetail`; off-cycle compute reply without names; `DeductionList`/`DeductionGrid` employee picker still reads `/v1/employees`; documents looked up per row in leave lists; `MyRequests` on `/me` reads the default page only.
- **Open:** `D-84`–`D-87` (Phase 4), `D-25`, Sayeed's `D-43`–`D-58` except `D-52`/`D-53`/`D-55`/`D-56`/`D-58`, Krushna's §9.4 items. Make the `e2e` job blocking once a run is green.
- **Branches:** `dev-claude-p3` can be deleted.

## 2026-10-13 — Devashish's `D-14` and `D-24` on `main`; proof-of-investment screens held back

| Fix | What |
|---|---|
| `D-14` | `V174` grants finance `core.approval.decide`, so a finance login sees Approvals. His `V149` re-created `core.seed_system_roles` from a pre-`V158` snapshot and would have been refused by Flyway as out of order; replaced in the `V170`–`V172` trigger pattern |
| `D-24` | `/payroll/settings/tax-declaration/:year` mounts under the Settings prefix and normalises the year |

- Built by Devashish on `dev-devashish` (2026-10-07, 32 commits behind); merged with `main` by Claude on `dev-claude-devashish`, one independent read, CI green.
- **Held back, `D-25` stays open:** `ProofReviewQueue`, `ProofUploadSection`, `proofService` and the proof tab (about 1,100 lines). No spec covers them (W-34 defers screens to W-47); the review route was never mounted; receipt links carried no bearer token; item statuses did not match the backend's. The founder writes the `W-47` proof-screens spec; the code is on `origin/dev-devashish` to start from.
- Dropped at merge: a second `/roles` screen (`RoleMatrixScreen`) — `main` already has `D-73`'s.
- Tracker §11 holds his QA rows with their branch numbers; the founder renumbers once.
- **Branches:** `dev-claude-devashish` can be deleted; `dev-devashish` resets to `main` (the proof screens stay in its history).

## 2026-10-13 — Playwright per-role e2e suite on `main`; its findings `D-89`–`D-93` fixed

| What | Where |
|---|---|
| Suite | `code/frontend/e2e/` — one project per seeded role (platform admin, tenant admin, HR, manager, payroll officer, finance, employee): landing page, every sidebar screen opens with a heading and clean tables (no ISO dates, no raw codes, no empty headers), every safe button on each list works; plus the leave request flow end to end (HR creates type and policy → allocates → employee applies → manager approves → HR approves → employee sees Approved) |
| Run | `npm run e2e` in `code/frontend` against the compose stack (`infra/docker`, seeded); CI job `e2e` on every push, **non-blocking** (`continue-on-error`) until the role walks are green; report uploaded as `e2e-report` |
| Seed | A login per role in `infra/docker/keycloak/dev-realm.json` and `infra/docker/seed/` (02/03/06/07), password `Local_dev_pw1!` |
| Stack | `D-89`: the dev server proxies `/api` (`vite.config.js`), so a browser works against the local stack |

- First CI run of the suite: 31 passed, 6 failed, 1 flaky. The failures were real: `D-90` (Valid From optional on the form), `D-91` (misleading "requires action" for a login with no employee record, 14 sites), `D-92` (manager's View Item answered 400: direct reports read outside a transaction), `D-93` (allocation sends a January window to an April-cycle tenant) — all fixed in this squash — and `D-78` (ISO dates on Employees, an empty header on Deductions), which stays with Phase 3.
- **Known suite gaps:** the Deductions and Employees walks fail until `D-78`; the suite treats "No employee record is linked to your account" as designed behaviour; local Testcontainers and Docker Desktop hung on the founder's machine on 2026-10-13, so CI is where the suite runs.
- **Open:** `D-78`–`D-87` (Phases 3–4), `D-25` (proof-of-investment screens need a spec), Sayeed's `D-43`–`D-58` except `D-52`/`D-55`, Krushna's §9.4 items. Make the `e2e` job blocking once a run is green.
- **Branches:** `dev-claude-e2e` can be deleted.

## 2026-10-13 — Krushna's Day 4 employee fixes on `main` (`BUG-D4-13`–`BUG-D4-22`)

| Fix | What |
|---|---|
| Duplicates | Work email, PAN and Aadhaar refused when another employee in the tenant has them (400, field error); PAN and Aadhaar mandatory on the Identification tab |
| HR sets managers | `V172` grants `core.reporting_line.manage` to `hr` |
| Exit and return | Terminate asks for a reason and remarks and stores them (`V173`); a terminated employee can be reactivated |
| Names | Lower-case names and masters are capitalised on save; anything with a capital is kept as typed |
| Employee page | Send / Resend invitation for an employee without access; document delete dialog closes |

- Built by Krushna on `krushna-bug-fix`; one independent read before the squash. Two findings fixed in the merge (`BUG-D4-17` rewrote cased names; `BUG-D4-20` stored nothing). Four items left open — tracker §9.4, founder to number.
- **Numbering:** the branch used `BUG-D4-nn`, Devashish's and Sayeed's branches both use `D-15`–`D-18` for different defects. The founder renumbers once on `main` (tracker row `D-15 – D-32`).
- **Merge order agreed 2026-10-13:** Krushna → Sayeed (after tests) → `D-88` (`dev-claude`) → e2e suite (`dev-claude-e2e`) → Devashish after a rebase (his branch rebuilds `/roles`, which `D-73` already delivered).
- **Branches:** `dev-claude-krushna` and `krushna-bug-fix` can be deleted.

## 2026-10-13 — `D-88` on `main`: the invitation link sets the password

| What | Detail |
|---|---|
| Accept page | Asks for a password and its confirmation (realm rules as a hint) and sends it with the token. One email, no second "set your password" mail |
| Server | Creates the Keycloak user, sets the password, clears `UPDATE_PASSWORD`; a password the realm policy refuses is a 400 shown beside the field, the half-created user is deleted and the invitation stays PENDING. An existing account keeps its password and is pointed at "Forgot password?" |
| Realm check | `check-realm.mjs --live <keycloak> --app <root>` fails without the reset-credentials link; `verify-live.sh` runs it as check 11 |

- Built by Claude on `dev-claude` (`c777b419`, `8eb38e5b`); gates 5/5, CI green, one independent read, its findings fixed on the branch. Founder's tester mail (`.claude/outputs/2026-10-09-dev-validation-logins.md`) describes this flow.
- **Outstanding:** set `resetPasswordAllowed` on the live dev realm, then check 11 passes; "Send set-password link" on Users & Access dropped on purpose.
- **Branches:** `dev-claude` can be reset to `main`.

## 2026-10-13 — Sayeed's leave fixes on `main` (`D-15`, `D-16`, `D-55`) and QA rows `D-43`–`D-58`

| Fix | What |
|---|---|
| `D-15`, `D-55` | A leave policy saved without an effective date starts on the first day of the tenant's current leave year; a date before it is refused with the reason. The drawer sends no default |
| `D-16` | The first holiday calendar is the default; once one exists the switch is off and disabled, so the 409 cannot happen from the screen |

- Built by Sayeed on `dev-sayeed`; one independent read before the squash. The branch's own fix did not work end to end — the validator still refused an empty date and the drawer defaulted to 1 January, which an April-cycle tenant refuses — fixed in the merge with tests (`LeavePolicyEffectiveFromTest`, `PolicyForm.test.jsx`, `Calendars.test.jsx`).
- `D-52` (employee sees no Leave menu) was already fixed on `main` as `D-74`/`D-75`; its row says so now.
- **Open from Sayeed's QA:** `D-43`–`D-51`, `D-53`, `D-54`, `D-56`–`D-58` — leave import, approvals history, timesheet recall, attendance history, `/me` layout, holiday view. `D-53`, `D-56`, `D-58` overlap the screen audit's Phase 3 (`D-78`).
- **Numbering:** `D-15`–`D-18` here are Sayeed's; Devashish's branch uses the same numbers for other defects — founder renumbers once on `main`.
- **Branches:** `dev-claude-sayeed` can be deleted; `dev-sayeed` resets to `main`.

## 2026-10-10 — Screen audit Phase 2: `D-74`–`D-77` fixed on `main`

| Defect | What |
|---|---|
| `D-74` | My Payslips lists real payslips (period, paid on, net pay) and `/me/payslips/:payrunId` shows one; `shared/ui/format.js` seeds the shared formatters |
| `D-75` | "My self-service" first in the menu and "My profile" in the header for any login linked to an employee record; `V171` grants `core.employee.read_own` to hr, manager, payroll-officer, finance |
| `D-76` | Menu items may name several actions (`ItemDefinition.anyOf`); HRMS dashboard shows for managers and HR and serves team cards without an employee record; home: HR → `/hrms/dashboard`, manager → `/approvals` |
| `D-77` | My Profile shows org names, "Active", "Male", "1 Apr 2026", grouped Personal / Job / Contact |

- Built by Claude on `dev-claude-p2`; gates 5/5, CI green, one independent read — its three findings fixed before merge (the enforcement IT now reads each endpoint's `anyOf` from the handler mapping).
- **Founder decisions 2026-10-09/10:** self-service for anyone with an employee record, not the employee role alone; no payslip Download yet (the signed-in reply carries no link) — a later ticket.
- **Known local flake:** `LeaveRequestServiceImplTest.cancelOnOrAfterStartDateRefused` fails between 00:00 and 05:30 IST (local date vs UTC); CI is UTC and green.
- **Open:** `D-78`–`D-87` (Phases 3–4); e2e per-role suite (Playwright) once these are on `main`.
- **Branches:** `dev-claude-p2` can be deleted; `dev-claude` holds another session's uncommitted `D-88` work — do not reset it.

## 2026-10-09 — Screen audit Phase 1: `D-64`–`D-73` fixed on `main`

| Defect | What |
|---|---|
| `D-64`, `D-65` | Payroll settings and salary components in the menu; setup checklist opens every payroll step |
| `D-66` | Salary, statutory profile, scheduled earnings and FBP tabs on the employee page (shell composes module tabs) |
| `D-67`, `D-68`, `D-69`, `D-70` | FBP, loss-of-pay, PT history and leave policy screens use the server's field names; `V170` grants `core.lop_policy.*` to `payroll-officer` |
| `D-71` | Approval trail shows step, decision, approver name; approvers (`core.approval.decide`) read the history |
| `D-72` | Leave, regularization, overtime detail open from `/approvals` and from HR's new "All" lists (`mountWith` takes several paths) |
| `D-73` | Roles and Audit log screens |

- Found by the 2026-10-09 role-by-role screen audit ("Screen Audit by Role" doc). Built by Claude on `dev-claude`; gates 5/5, CI green, one independent read — its four findings fixed before merge.
- **Not proven in a browser.** Unit tests use sample replies; no end-to-end tests exist. Founder 2026-10-09: add a Playwright per-role suite once these fixes are on `main`.
- **Open:** `D-74`–`D-87` (Phases 2–4). PT history "changed by" still shows a user id (`D-79`). An employee still sees no approval trail on their own request (no `read_own` on history).
- **Branches:** `dev-claude` can be reset to `main`.

## 2026-10-09 — `W-73` complete: all nine children merged

| Ticket | Commit | What |
|---|---|---|
| `W-73.1` | `8af6192a` | Header shows company name, logo (initials fallback), tagline, user name and role chips; Company profile under Settings (`V160`) |
| `W-73.3` | `9dfce81b` | "Give portal access" on Add Employee with extra roles; one save creates and invites (`V163`); granting roles needs `core.role.assign` |
| `W-73.5` | `087b5e92` | Documents tab on the employee page and `/me`; label in `core.document.label` (`V166`) |
| `W-73.6` | `04e1964c` | Scheduled earnings paid in monthly instalments by the pay run (`V161`) |
| `W-73.2` | `0c165413` | `/admin` platform dashboard; waiting admin invitations with Resend (`V168`) |
| `W-73.7` | `7fa1b73a` | Bulk invite from CSV on the worker; "Invite all without access"; same `core.role.assign` rule |
| `W-73.8` | `03f22628` | Welcome page per role at first sign-in (`V165`) |
| `W-73.4` | `db7b0d8e` | One `/users` screen: roles, disable/enable, both invitation kinds (`V164`; disable is tenant-safe in Keycloak) |
| `W-73.9` | `861b56dc` | Create Tenant seeds India defaults: holidays, leave types, payroll catalogue (`V162`, `V169`) |

- Built by Claude in parallel worktrees (`dev-claude-W-73-n`), one squash each. Gates 5/5, CI green, one independent read each.
- `CVE-2026-47890` (Spring SSE fragment rendering, fix only in 7.0.9) ignored in `.trivyignore` on `f1de6c7d`, founder-approved: no SSE or server views in the platform. Remove on the Spring 7 upgrade.
- **Outstanding:** `W-73.6` payslip shows a generic always-taxed "One-time payout" line and has no Refresh button; nothing sweeps a job left RUNNING after a worker crash (W-52 debt); V159 tenant functions have no platform check of their own; last sign-in not shown (`W-73.4`); **the 2027 central holiday list must ship before 1 Jan 2027** (`W-73.9`).
- CI green on `main` through `db7b0d8e`. **Branches:** the nine `dev-claude-W-73-n` branches and worktrees can be deleted.

## 2026-10-07 — `D-33`–`D-42` fixed on `main` (`f996cd1c`, `a6b3dca3`; CI green at `a63ce18e`)

| Defect | What |
|---|---|
| `D-33` | `V158`: platform tenant's roles hold `core.tenant.*`, `core.audit.read`, `core.user.manage` only; refusing trigger; Setup and User invitations hidden from its menu |
| `D-34` | Menu grouped: People · Organisation · Approvals · Leave · Settings · Tenants · Payroll · HRMS |
| `D-35` | Navigation feed returns `homePath` by role; the shell uses it at `/` |
| `D-36` | Strong password policy and brute-force lockout in both realms; seeded dev password now `Local_dev_pw1!` |
| `D-37`, `D-38` | Named earning types, Variable checkbox, Statutory & tax group in the component drawer |
| `D-39` | `V153` splits EDLI and admin switches; statutory settings screens now load (key casing fix) |
| `D-40`, `D-41` | `V154`: employment type, probation end, notice period; IANA zone select, `HH:mm` shift pickers |
| `D-42` | `V159`; `admin_email` on Create Tenant invites the tenant admin; list shows invited / accepted |

- Built on `dev-claude` by Claude, two commits (fix + merge-review fixes), pushed to `main` by the founder with `b6a798f1`. Backend verify 3,159 tests green locally; frontend 821, lint clean. CI on `b6a798f1` failed on a pre-existing race in `ReminderSingleRunIT` (it locked the live scheduler's ShedLock name); fixed in `a63ce18e`, CI green, fast-forwarded to `main`. Gates 5/5.
- **Founder steps:** apply the password policy and brute-force settings to the Azure dev realm by hand; `docker compose down -v` once on any local stack started before the password change; five specs under `docs/` still show `local_dev_pw` in curl examples.
- **Deferred:** `include_*_in_structure` switches are stored but nothing calculates from them (pre-existing); EMI type and tax-exempt section are free text; `get_tenant_overview` filters `list_tenants()` after the fact (F-7). Nothing carries the tenant's time zone to the frontend, so the Employment zone starts blank.
- **Newly unblocked:** `W-73.2` (needs `D-33`, `D-35`, `D-42`), `W-73.3` (`D-40`), `W-73.6` (`D-37`, `D-38`), `W-73.9` (`D-42`), `W-73.8` (`D-35`, still needs `W-73.1`).
- **Branches:** `dev-claude` reset to `main`. `D-9` remains open with sayeed.

## 2026-10-04 — `W-68` merged (`42939851`)

| Ticket | What |
|---|---|
| `W-68` | `core.overtime.read` seeded to `hr` and `payroll-officer` (`V148`, backfilled); `employee_name` on `GET /api/v1/overtime`; `/hrms/overtime-requests/all` HR screen |

- Built on `dev-claude` by Claude, one squash. Gates 5/5, CI green, one independent read. Frontend 757 tests.
- Fixed along the way: `V147` was taken by `reference/V147` (`W-33.3`) — Flyway versions are global across schema folders, so a new script checks every folder, not just its own.
- **Outstanding:** `core.overtime.manage` ungranted (cancel-from-screen is its own ticket); menu labels render their keys.
- **Branches:** `dev-claude` reset to `main`.

## 2026-10-04 — `W-48.5`, `W-48.6` merged (`789b69a0`) — `W-48` complete

| Ticket | What |
|---|---|
| `W-48.5` | Regularization and overtime request screens, forms, details, HR regularization log; `GET /{id}` for both, readable by owner, HR or an assigned approver; inbox "View Item" opens the request |
| `W-48.6` | HRMS dashboard screen: seven cards from `W-44`'s one reply; `hrms.dashboard` menu item |

- Built on `dev-claude` by Claude, one squash. Gates 5/5 for both, CI green (backend job re-run after a superseded push), one independent read per ticket. Backend 2,780 tests, frontend 753.
- Core gained `OvertimeService.get(id)` and `ApprovalService.findInstanceBySubject` — hrms holds no overtime entity.
- Fixed at review: the inbox navigated with no state, so the detail's "Back to approvals" never showed.
- **Deferred:** the request forms' "not after today" check (browser date; the server refuses a future date).
- **Outstanding:** HR's overtime list — no seeded role holds `core.overtime.read`; needs a `core` seed ticket. Menu labels still render their keys.
- **Branches:** `dev-claude` reset to `main`.

## 2026-10-04 — `W-44`, `W-48.1`–`W-48.4` merged (`722d1689`)

| Ticket | What |
|---|---|
| `W-44` | HRMS dashboard endpoint — one `GET`, blocks by action, figures plus at most five rows |
| `W-48.1` | Project and task screens; names on replies; assignable-employee picker; `hrms.projects`, `hrms.my_work` |
| `W-48.2` | Timesheet entry screens; the `/me` timesheet panel replaces the placeholder |
| `W-48.3` | Timesheet review screens; names on timesheet replies; `TIMESHEET` inbox route; `hrms.timesheet_review` |
| `W-48.4` | Attendance screens; `employeeName` on the HR log; three `hrms.attendance*` menu items |

- Built on `dev-claude` by Claude (founder 2026-10-04), one squash. Gates 5/5 for all five, CI green, one independent read per ticket. Backend 2,562 tests, frontend 728.
- Fixed at review: `hrms` and `payroll` both had a `DashboardQueryRepository` bean, so the app could not boot (`hrmsDashboardQueryRepository`); the HR attendance log sent a browser-derived default week — it now sends nothing until HR picks a range.
- **Deferred:** `W-48.4` §5 "default this week" on the HR log (no HR-callable date endpoint). Menu labels render their keys, as every item does today — a label bundle is its own ticket.
- **Newly Ready:** `W-48.6` HRMS dashboard screen (spec written); `W-48.5` regularization and overtime screens (spec written). HR's overtime list waits on a `core` seed grant of `core.overtime.read` — no ticket yet.
- **Branches:** `dev-claude` reset to `main`.

## 2026-10-04 — nine tickets from `batch-2026-10-03` merged (`6e19dd89`)

| Ticket | What |
|---|---|
| `W-34.2` rest | `ProofVerifiedEvent` published; end-to-end `tax_computation` test |
| `W-38.2` | Imported TDS counts as already deducted |
| `W-36.5` | Form 16 Part A ZIP upload (`V108` core, `V109`) |
| `W-37` | Payroll dashboard endpoint |
| `W-40.4`, `W-40.6` | Regularization (`V124`) and overtime request workflows — `W-40` complete |
| `W-47.4`, `W-47.5` | Claims and deductions screens; payroll dashboard screen |
| `W-65.3` | Admin console screens |

- Built on one branch by Claude for five lanes (founder 2026-10-03), one squash. Gates 5/5 for all nine, CI green, one independent read per ticket. Backend 3,930 tests, frontend 656.
- Fixed at review: `TaxRecalculationServiceImpl` passed unrounded figures to `employee_tds.record`, which rolled back the `tax_computation` write (found by `W-34.2`'s new test); ambiguous PAN skipped (`W-36.5`); racing duplicate regularization `409` (`W-40.4`); admin pages `403` during an act-as session (`W-65.3`); `W-34.1`'s race test read the proof the wrong way when reopen won.
- **Founder decisions 2026-10-03:** `W-36.5` size-cap exception approved; `W-47.4` ships without receipt upload; `AppShell` keeps `/admin` routes mounted during an act-as session.
- **Behaviour:** Spring multipart limit is 51 MB (was 11) so a 50 MB Part A ZIP reaches its endpoint; each endpoint still enforces its own cap.
- **Outstanding:** receipt upload for claims needs a `core` grant ticket; the engine's "no active definition" refusal is matched on message text in `hrms` — a typed exception in `core` would fix that; an admin-cancelled `PENDING` overtime request makes the outcome handler retry forever (`W-40.5`/engine); Proof ITs cannot run alone (schema order); core `LeaveRequestServiceImplTest.cancelOnOrAfterStartDateRefused` fails locally between 00:00 and 05:30 IST (local date vs UTC).
- **Newly unblocked:** `W-48.5` regularization and overtime screens (no spec yet). Stream D has no open ticket.
- **Branches:** every developer resets to `main` (`dev-mohit`, `dev-krushna`/`krushna-tickets`, `dev-devashish`, `dev-biren4s`, `dev-karma`). `batch-2026-10-03` can be deleted.

## 2026-10-03 — `W-33.3`, `W-36.4` merged (`8b7705c3`)

- Tax recalculation with TDS history (`V104`), the FY 2026-27 tax rules (`reference/V147`), and Form 16 Part B for officer and employee.
- `Dev-Mohit` was 139 commits behind with its own copies of `W-33.1`, `W-33.2`, `W-47.3`, `W-36.1` and `W-36.3`: 42 files conflicted. Replayed mohit's five `W-33.3`/`W-36.4` commits onto `main` as `Dev-Mohit-fresh`, fast-forwarded. Local 2,908 tests green; CI on `main` green, backend 15 min.
- Fixed at merge: `Form16Controller` had no `@RequiresModule` (CI red) and used `@PreAuthorize`; the FY 2026-27 seed and the marginal-relief removal (`W-33.3` § 2) were missing; the branch's own deductor and `V107` dropped for `W-36.3`'s. No independent read.
- **Behaviour:** surcharge now has no marginal relief, as legacy — at taxable 50,10,000 the annual tax is 12,38,952, not 11,33,600. The `V999` annual-update fixture moved to the synthetic FY 2099-2100.
- **Before the first real pay run:** the tax-rule owner checks the FY 2026-27 values, carried forward unchanged.
- **Newly Ready:** `W-36.5` (mohit), `W-38.2` (krushna), `W-34.2`'s `ProofVerifiedEvent` (devashis).
- **Branches:** mohit resets `Dev-Mohit` to `main`; `Dev-Mohit-fresh` and `dev-mohit-fixes` can be deleted.

## 2026-10-03 — 19 tickets from five lanes merged (`2780d098`)

| Developer | Branch | Tickets |
|---|---|---|
| sayeed | `dev-sayeed` | `W-36.3`, `W-31.4`, `W-47.1a`, `W-47.1b` |
| karma | `dev-karma` | `W-40.1`, `W-40.2`, `W-40.5`, `W-40.3` |
| biren | `dev-biren4s` | `W-46.2`, `W-46.5` |
| krushna | `krushna-tickets` | `W-38.1`, `W-38.3`, `W-47.6` |
| devashis | `dev-devashish` | `W-42.1`–`W-42.4`, `W-43.1`, `W-43.2` |

- Merged together on `integration-2026-10-03` and fast-forwarded to `main`, not squashed per ticket: `main` carries the developers' commits and five merge commits.
- Gates 5/5 for all 19. Local on the merged tree: backend 2,871 tests, frontend 532, lint and build green. CI on `main` green, backend 15 min.
- Fixed at merge: six conflicts in test schemas, test apps and menu files, both sides kept; `W-47.1b`'s shell route test now expects the officer route under `/employees` (`4be5bccb`, pushed to `dev-sayeed`). No independent read.
- **Build:** the CI backend job limit is now 30 minutes; at 15 the combined suite was cancelled with no test failing.
- **Founder decisions 2026-10-03:** sayeed's `V107` stands, and mohit moves `W-36.4`'s changes to a new script; `W-40.3` merged with the rest; karma's `V139` kept outside the reserved block.
- **Newly Ready:** `W-40.4`, `W-40.6` (karma). `W-47.3`'s tax screens are now reachable. `W-36.4` waits on `W-33.3` only; `W-38.2` on `W-36.4`.
- **Not merged:** `Dev-Mohit` (`W-33.3`, `W-36.4`): CI red, conflicts with `main`. mohit merges `main` in, resolves `payroll/taxcalc`, replaces his `V107` with a new script on top of `W-36.3`'s.
- **Branches:** the five developers reset to `main`. `krushna-tickts` and `dev-devashis` deleted 2026-10-03; `krushna-tickts`'s worktree edits are in `stash@{0}`.

## 2026-10-02 — `W-36.1` merged (`9263c30`)

- Employee TDS record (`payroll.employee_tds`, `V102`) and the pay run's monthly TDS line.
- One squash of `dev-karma` at `6819dad`. Gates 5/5, CI green there, one independent read.
- Fixed at merge: off-cycle runs took a full month's TDS; no-record went unreported (now `employee_payrun.computation_note`); 500s on a missing figure and a concurrent save; UTC default month; no HTTP tests; TDS tests depended on test order.
- **Outstanding:** tax on off-cycle payments is undecided; `PayRunTaxLineIT` contributor count goes back to 5 when `W-31.4` lands.
- **Branches:** karma resets `dev-karma` to `main` before `W-40.1`.
- **Newly Ready:** `W-33.3` (mohit). `W-36.4` now waits on `W-33.3`, `W-36.3`; `W-38.2` on `W-38.1`, `W-36.4`; `W-34.2`'s event on `W-33.3`.

## 2026-10-02 — `W-47.2` merged (`36c02d1`)

- Pay run screens: list, run page with lock, compute, approve, pay and cancel, employees and lines, off-cycle create. Pay date is checked on the tenant's day.
- One squash of `krushna-tickets` at `6a7ff117`. Gates 5/5, CI green there, one independent read. Nothing fixed at merge.
- **Fixed after merge (`c01b5ee`):** the off-cycle grid showed an employee from an earlier search as a raw id (F-1).
- **Outstanding, the one that matters next:** run-page names page the whole employee directory (F-2). Full list in the merge commit.
- **Branches:** krushna resets to `main` before `W-38.1`.
- **Newly Ready:** nothing. `W-47.6` still waits on `W-38.1`.

## 2026-10-02 — `W-41`, `W-65.1`, `W-65.2`, `W-34.1`, `W-34.3`, part of `W-34.2` merged (`5fa04b1`)

- One squash of `dev-devashish` at `426b852`. Gates 5/5 for all six, CI backend job green there, one independent read.
- Fixed at merge: the branch's own W-36.2 dropped for main's; `V125` → `V135` rebuilt from `V100`; submit/reopen race (W-34.1); reminders before the window opened (W-34.3); approved amounts into `TaxInputAssembler` (W-34.2); `/api/v1/me` 500 while impersonating (W-65.2).
- **`W-34.2` is not Done:** `ProofVerifiedEvent` waits on `W-33.3` (mohit), which waits on `W-36.1` (karma).
- **check-done gate 5 tightened:** a green run whose backend or frontend job was skipped no longer counts for a branch that changes that code.
- **Branches:** devashis resets `dev-devashish` to `main`. `dev-devashis` (no h) is stale and can be deleted.
- **Newly Ready:** `W-65.3` admin console screens (unassigned).

## 2026-10-02 — `W-10.1` merged (`889b09b`)

- The production realm `infinevo` is baked into the Keycloak image and imported on first start; Brevo SMTP is wired through Key Vault; CI checks the realm file.
- One squash of `W-10-1-production-realm` at `075a29f`. Gates 5/5, CI green there, one independent read. Fixed at merge: SendGrid-style `apikey` SMTP login, missing start-up guard, a weakened CI 8c, no placeholder check on the SMTP fields, PKCE not enforced on the server.
- Verified locally on Keycloak 25.0.6: placeholders resolve, reset mail reaches mailpit, a second start skips the import.
- **Live dev:** a hand-made `infinevo` realm already exists, so the import is skipped and the merge changes nothing visible. It has no password reset and no SMTP.
- **Founder steps:** store `brevo-smtp-key`; set `brevoSmtpLogin` in the param files; turn on reset and SMTP on the dev realm in the console. `deploy.sh` was not run: it needs Key Vault data access.
- **Newly Ready:** nothing. Stream C has no open ticket.

## 2026-10-02 — `W-30.2`, `W-35.2`, `W-36.2` merged (`9d5c0a0`)

- Off-cycle pay runs (`V061`), ad-hoc salary deductions (`V100`–`V101`) and approve, pay and payslips with a 7-day signed link (`V103`) are on `main`. A run can now go all the way to `PAID`.
- One squash of `krushna-tickets-fixes-2` at `210d0bc`. Gates 5/5 for all three, CI green there, one independent read per ticket on krushna's `e273470`.
- Fixed at merge: one input reference for two employees left the second unpaid; the deduction `400` did not name the line; the real `/me/payslips` clashed with `W-25`'s placeholder; a test-order fault in `TaxDeclarationActionSeedIT`. Tested, not re-read.
- **Decided by the founder 2026-10-02, specs amended the same day (`W-36.2` § 7, § 10, § 13 decisions 9–10; `W-30.2` § 3, § 13 decisions 7–8; `W-18.2` § 13 decision 5; `W-47.2` § 1, § 5):** a `PAID` run is never cancelled; an off-cycle row needs no loss-of-pay policy or work location and carries no stamp; the `payroll.runs` menu item ships now, through a new `NavigationContributor` so a module adds its own items; the payslip link base is the required `PAYSLIP_LINK_BASE_URL`.
- **Before the automatic deploy:** run the Bicep and make sure `PAYSLIP_LINK_BASE_URL` reaches `app` and `worker`, or neither starts.
- **Not merged:** `W-47.2` pay run screens. Two blockers: the screens never unwrap the `{status, message, data}` reply, and the inputs grid offers a `BONUS` kind the server refuses. Back to krushna; the menu item it needs is already on `main`.
- **Outstanding, the ones that matter next:** the emailed payslip link opens a page no screen serves yet; no payslip test goes through the real security chain. Full list in the merge commit.
- **Newly Ready:** `W-37` (unassigned). `W-47.4` is unblocked but has no screen spec.
- **Branches:** krushna resets to `main` and redoes `W-47.2` on top. `krushna-tickets-fixes-2` can be deleted once he has.

## 2026-10-02 — `W-33.1`, `W-33.2`, `W-47.3` merged (`7907a6c`)

- The tax calculator is on `main` for both regimes: the shared engine (salary projection across CTC versions, slab tax, 87A rebate, surcharge with marginal relief, age category), `GET …/tax` as a pure preview and `POST …/tax/compute` filling both summary rows. No table. The tax declaration screens are on `main` too: window settings, the employee declaration in four sections, the officer header view.
- One squash of `dev-mohit-fixes` at `0edccd0`. Gates 5/5 for all three, CI green there, one independent read per ticket on mohit's `0744ba4`.
- Fixed before merge: a mid-month joiner lost HRA, EPF and PT for the joining month on the old regime; the old-regime working never reached the API; the screens were built on the pre-`W-45` shell and would not load; the rent PAN threshold was a constant in the screen; saves dropped repeated 6A rows, a second previous employer and the let-out lender. Tested, not re-read.
- **Added at merge, not in the specs yet:** the declaration header returns `pan_required_for_rent_over_threshold` and `rent_pan_threshold`; the tax response carries the old-regime working. Founder to amend `W-32.1`, `W-33.2` § 4 and `W-47.3`.
- **Decided by the founder 2026-10-02, specs amended the same day:**
  - FY 2026-27 tax rules are seeded by carrying FY 2025-26 forward unchanged, in `W-33.3` (§ 2, § 6). Until it merges, a compute for the current year fails on both regimes.
  - Marginal relief behaves as legacy, which has none. The 87A rebate already matches. Surcharge relief was built and merged; `W-33.3` removes it (`W-33.1` § 3 step 6 and § 13 decision 4).
  - Taxable income stays rounded half-up (`W-33.1` § 3 step 3 corrected).
  - Making the tax screens reachable goes into `W-47.1b` (§ 5a): settings menu entry, `/me` panel provider and portal slot, officer route moved under `/employees`. That answers `W-47.3` § 14 decision 1.
- **No tax screen is reachable yet.** The `W-25` portal mounts only its own panels and payroll has no panel provider for the declaration (`W-47.3` § 14 decision 1, still open); the settings screen waits on `W-47.1b`; the officer route sits under no menu path. Nobody has opened these screens in a browser.
- **Outstanding:** forms are Ant Design forms, not Formik and Yup. Full list in the merge commit.
- **Newly Ready:** nothing. `W-33.3` now waits on `W-36.1` only.
- **Branches:** mohit resets `Dev-Mohit` to `main` before `W-33.3`. `dev-mohit-fixes` can be deleted.

## 2026-10-02 — `W-16.1`, `W-16.2`, `W-16.3`, `W-16.4a`, `W-16.4b`, `W-25` merged (`a53e311`)

- The leave engine and the employee portal are on `main`: leave types, policy and eligibility (`V126`–`V128`), allocation, accrual and reset with the worker's `LeaveAccrualJob` (`V129`), requests through the approval engine (`V130`–`V131`), consumption and loss of pay into the pay input ledger (`V132`–`V133`), bulk import (`V134`); `/me` with panels from `core`, `payroll` and `hrms`. All tables with `tenant_id` and RLS.
- One squash of `dev-karma-fixes` at `b8e4ee1`. Gates 5/5 for all six, CI green there, one independent read per ticket on karma's `a267ca6`.
- Fixed at merge: a mid-year switch between accrual and fixed counted leave twice; an import could stay `PENDING` after rows had committed; no seed linked the employee logins to an employee; `/me/employee` and `/me/documents` gave 500 for a login with no employee; the leave and documents panels read fields the server does not send; seven leave ITs would have failed from 2027-01-01. Tested, not re-read.
- **Decided by the founder 2026-10-01, specs not amended yet (`W-16.1`, `W-16.2`, `W-16.4a`, `W-25`):** fixed to accrual mid-year keeps the year's grant and accrues from the next leave year; the loss-of-pay month split stays on calendar days; `is_paid` stays a label and pay is cut only through `markAsLOP`; next year's allocations stay manual; the portal switch hides the panels only.
- **Before the automatic deploy:** run the Bicep so `btree_gist` is allowed on the Postgres server, or `V129` stops the migration job.
- **Local:** run `seed.sh` again; `06-employees.sql` gives `employee.acme` and `employee.globex` an employee record. It was checked against the table, not run.
- **Outstanding, the ones that matter next:** two half-days on one date are refused as an overlap; a leaver's last month accrues in full; carried-forward days do not expire after a mid-year reset; nothing links to `/me` from the navigation feed; nobody has opened the portal in a browser. Full list in the merge commit.
- **Newly Ready:** `W-46.2`, `W-46.5` (biren), `W-47.3` (mohit), `W-40.1`, `W-40.2`, `W-40.5` (sayeed). karma's next is `W-10.1`.
- **Branches:** karma resets `dev-karma` to `main`. `dev-karma-fixes` can be deleted. devashis's `core/V125__hrms_project_seed_roles.sql` now renumbers above `V134`.

## 2026-10-01 — `W-46.3b`, `W-46.6`, `W-46.7` merged (`24bb261`)

- Three more core screens are on `main`: holiday calendars with the "holidays between" lookup, the setup checklist at `/setup`, and the user and employee invitation lists with the public accept / decline page. Four menu items added: `core.holiday`, `core.setup`, two `core.invitations.*`.
- One squash of `dev-biren4s-fixes-2` at `9cf335a`. Gates 5/5 for all three, CI green there, one independent read per ticket on biren's `9adf029`.
- Fixed at merge: the calendar list offered a Delete button for an endpoint `W-17` does not have. Removed. Tested, not re-read.
- **The accept page boots before Keycloak.** `main.jsx` renders a path in `core`'s `publicRoutes` without `initAuth`, the store or the shell. Any later public page goes through that list.
- **Build:** `ci.yml` installs semgrep with `pipx`, not `pip`. It rode in on this branch and is in no spec.
- **Outstanding, the ones that matter next:** nobody has run these screens in a browser, so § 8 is unproven for all three. The should-fix items from the reads are open: missing § 7 tests, swallowed load errors, a UTC year filter on holidays, no `Suspense` on the accept page. Full list in the merge commit.
- **Newly Ready:** nothing; no ticket waited on these three. biren's remaining `W-46.2` waits on `W-16`, `W-46.5` on `W-25` and `W-16.3`.
- **Branches:** biren resets `dev-biren4s` to `main`. `dev-biren4s-fixes-2` can be deleted.

## 2026-10-01 — `W-18.2` merged (`b580d8b`)

- Every pay figure is stamped: five columns on `payroll.employee_payrun` (`V125`) record the policy, basis, divisor, payable days and rounding. No policy means no figure; that employee fails alone. `GET /api/v1/payroll/payruns/{id}/employees/{id}/explain` returns the stamp.
- One squash of `krushna-w18-2-fixes` at `0fcdca2`. Gates 5/5, CI green there, one independent read of krushna's `faf6eb8`, no blockers. Both blockers from the earlier send-back are closed. The joiner and leaver underpayment carried from `W-29.3` is closed.
- Fixed at merge: on a fixed basis the days outside employment were rounded before the money, so a 42,500 joiner was charged 5.48 too much. Tested, not re-read.
- **Build:** `jackson-bom` moved to 2.21.7 for CVE-2026-91776 and CVE-2026-91777, published 2026-10-01, which turn the dependency scan red on every branch. Every other branch needs `main` merged in, or the same bump.
- **`V125` is taken.** `dev-karma` (`core/V125__leave_type.sql`) and `dev-devashis` (`core/V125__hrms_project_seed_roles.sql`) renumber above it before they merge.
- **Decided by the founder at merge, specs amended the same day (`W-29.3` § 3 and § 13, `W-18.2` § 4 and § 13):** on `FIXED_30` and `ORG_DAYS(n)` a joiner or leaver loses the gap's share of the month, which replaces `W-29.3` § 13 decision 2; an employee with no work location fails the run alone when holidays are unpaid, and `core`'s basis endpoint refuses them too; the explain path carries `/payroll/`, unlike `W-18.2` § 4.
- **Outstanding:** the row keeps days at 2 decimals, so on a fixed basis the explain days do not reproduce a joiner's amount to the paisa. No test for explain 404/409 or a fixed-basis joiner end to end. An employee can explain their own figure on an unapproved run — `W-36` decides. Full list in the merge commit.
- **Newly Ready:** nothing; no ticket waited on `W-18.2`. krushna's next is `W-30.2`.
- **krushna's branches:** `krushna-w18-2` and `krushna-w18-2-fixes` have nothing left to merge. He starts `W-30.2` from `main`.

## 2026-09-30 — `W-45`, `W-46.1`, `W-46.3a`, `W-46.4` merged (`11ec157`)

- The frontend has started. One squash of `dev-biren4s-fixes` at `cb75bbe` puts the shell on `main` (API client, `createService`, runtime config, tokens, error screens, module-boundary lint rules) with the employee screens, the organisation setup screens and the approval screens.
- Gates 5/5 for all four, CI green on `cb75bbe`, one independent read per ticket on biren's `29d916f`. Fixed before merge: Reactivate was offered on a terminated employee, which the server never allows; saving an approval definition reset its step ordering and comment scope; the Payroll-only rule read menu keys the feed never returns; a cold load flashed "no modules" then "not found". The fix commit was tested, not re-read.
- **Backend added at merge, not in the specs yet:** the navigation feed returns the tenant's `modules`; the pending-approvals list names the subject employee (`EmployeeService.displayNames`, no `core.employee.read` needed); a delegation carries `revocable`; deleting the filing-address work location is a `409`. Founder to confirm and amend `W-46.4` § 4 and `W-46.3a` § 2.
- **For every screen ticket after this:** a module imports from the shell only through `@shell/screens`, which exports the error screens, `useCan` and `useHasModule` and nothing else. A route beneath a menu path (`/employees/new` under `/employees`) mounts on the parent's permission, so a child screen that needs another action checks it with `useCan`.
- **Outstanding, the ones that matter next:** nobody has run these screens in a browser, so § 8 is unproven for all four. A manager without `core.employee.read` cannot search employees to pick a delegate. No seed grants `core.approval.*` to manager, hr or employee. Full list in the merge commit.
- **Newly Ready:** `W-46.3b`, `W-46.6`, `W-46.7` (biren), `W-47.1b` (sayeed), `W-47.1a` (unassigned). `W-47.2` now waits on `W-30.2` only; `W-47.3` on `W-25`; `W-65.3` on `W-65.1` and `W-65.2`; `W-46.2` on `W-16`; `W-46.5` on `W-25` and `W-16.3`.
- **Branches:** biren resets `dev-biren` (or `dev-biren4s`) to `main` before `W-46.3b`. `dev-biren4s-fixes` can be deleted.
- **Harness:** `check-done.mjs` now accepts a lettered ticket (`W-46.3a`, `W-47.1b`); it refused them before.

## 2026-09-30 — `W-29.1`, `W-29.2`, `W-29.3`, `W-29.4` merged (`7dfd74e`)

- The pay run is on `main` in one squash of `krushna-w29-fixes` at `342b649`: creation, inclusion and locking (`V055`–`V056`), computation with the `STRUCTURE` contributor (`V057`), loss of pay and pay inputs (`V058`), async compute on the worker with resume (`V059`). All with `tenant_id` and RLS.
- Gates 5/5 for all four, CI green on `342b649`, one independent read per ticket and one of the first fix commit. Fixed before merge: a loss-of-pay reversal posted to a later period was lost; the payroll officer could not read the job status; an overtaken worker could keep writing and undo a resume. The second fix commit was tested, not re-read. Local: 8 modules, 1716 tests green.
- **Added at merge, not in the spec yet:** a late loss-of-pay reversal is paid back as `LOP_REVERSAL`, at the current period's salary and divisor. Founder to confirm the rate rule and amend `W-29.3` § 3.
- **`V059` grants `core.job.read` to `payroll-officer`** by a function and trigger of its own, the `V037` pattern. It does not rewrite `core.seed_system_roles`.
- **Outstanding, the one that matters next:** joiners and leavers are underpaid when the policy counts working days only (`W-29.3` § 13 decision 2 divides calendar days by a working-day divisor). Exact under the default policy. Goes with `W-18.2`. Full list in the merge commit.
- **For `W-31.4`:** the run context carries no earned wage per component; derive it from the day figures and the basis, and leave out `LOP`-source and `_REVERSAL` lines.
- **Not merged:** `W-18.2` (`d8c4b60` on `krushna-w29`). Two blockers from its read: its own § 8 divisor check fails, and the `ORG_DAYS` no-location test was replaced. krushna rebases it onto `main`.
- **Newly Ready:** `W-31.4`, `W-36.1` (sayeed), `W-36.2` (devashis), `W-30.2` (unassigned), `W-18.2` (krushna). `W-37` now waits on `W-36.2` only; `W-47.2` on `W-45` and `W-30.2`.
- **krushna's branches:** `krushna-w29-fixes` has nothing left to merge. `krushna-w29` holds only `W-18.2` beyond `main`.

## 2026-09-30 — `W-24.1`, `W-17`, `W-18.1`, `W-24.2`, `W-28` merged (`288f9fa`)

- Five krushna tickets are on `main` in one squash of `krushna-tickets-fixes` at `346e1de`: setup checklist (`V035`), holiday calendar (`V036`), loss-of-pay policy (`V116`, `V119`), invitations (`V117`–`V118`), pay schedule (`V054`). All with `tenant_id` and RLS.
- Gates 5/5 for all five, CI green on `346e1de`, one independent read per ticket on `e60bb97`. Seven blockers fixed before merge: an expired invitation hung the accept call; acceptance replaced the user's roles; the raw token was kept in `core.notification`; Keycloak admin access was wired nowhere; new users could not set a password; approval escalation ignored holidays; a missing pay schedule was a 500. The fix commits were tested, not re-read. Local: 8 modules, 1587 tests green.
- **New required app settings:** `KEYCLOAK_ADMIN_PASSWORD` and `INVITATION_LINK_BASE_URL`. The app does not start without them. Compose, Bicep and `deploy.yml` carry them; run the Bicep before the next automatic deploy so the app container gets `keycloak-admin-pw`.
- **Build:** `brace-expansion` bumped to 1.1.21 in the frontend lock file for two alerts published 2026-09-30 that turned the dependency scan red on every branch. Every other branch needs `main` merged in, or the same bump.
- **Accepted by the founder:** the invitation token stays in the queued notification row until the mail is sent; prior payroll and organisation tax are out of the setup catalogue until `W-38` and `W-36.3`; `W-17` has one script, not three; `W-28` returns bare DTOs. Full list in the merge commit.
- **Migration numbers:** krushna's lane used `V116`–`V119`. `W-40.1`–`.4` moved to `V121`–`V124` in their specs; `W-40.5` keeps `V120`.
- **New tickets, specs written:** `W-46.6` setup checklist screen and `W-46.7` invitation screens with the public accept page (biren, after `W-45`); `W-10.1` production Keycloak realm and mail (karma). Until `W-10.1`, invited users in Azure get no set-password mail.
- **Newly Ready:** `W-29.1` (krushna). `W-46.3b`, `W-46.6`, `W-46.7` now wait on `W-45` only; `W-47.1b` on `W-45`; `W-18.2` on `W-29`.
- **krushna's branches:** `W-29.1` and `W-29.2` sit on `krushna-tickets`, built before the review fixes. He rebases them onto `main`; each takes its own `/merge`. `krushna-tickts` and `dev-krushna` are stale.

## 2026-09-29 — `W-31.3` merged (`ed180b1`)

- Employee EPF and ESI lines are on `main`: `payroll.ctc_epf_component` (`V068`) and `ctc_esi_component` (`V069`) with RLS, derived server-side on every salary version at scale 4. EPS stops at 58; no personal row or no date of birth means EPS applies.
- Gates 5/5 on `edb9fdb`, CI green there. The review of `a8632c5` found the salary-save rollback; sayeed's fix `edb9fdb` adds `EmployeeDetailService.find()` returning `Optional`. Cherry-picked `a8632c5` + `edb9fdb`; the shared `PayrollTestSchema` conflicted again, both sides kept. Local on the merged tree: core unit, payroll, migration and app suites green.
- **Accepted as outstanding by the founder:** the "no personal row" IT runs against a stand-in service, so it would also pass on the old code; nothing proves the rollback path end to end. Full list in the merge commit.
- **Unblocking:** `W-31.4` now waits on `W-29.3` only. Nothing newly Ready.
- `W-39-1-attendance-capture` has nothing left to merge. sayeed resets to `main` (or starts `dev-sayeed` from `main`) before `W-31.4`.

## 2026-09-29 — `W-35.1` merged (`840bf2e`)

- Reimbursement claims are on `main`: `payroll.employee_reimbursement_request` (`V098`) with RLS, action codes and grants (`V097` reference). Submit starts the `REIMBURSEMENT` flow; the outcome handler posts one `REIMBURSEMENT` ledger row for the approved amount and moves a locked period to the next month.
- Gates 5/5 on `943a5e7`, CI green there, one independent read, no defects. Cherry-picked alone from `W-39-1-attendance-capture`; the shared `PayrollTestSchema` conflicted with `W-32`, main's side kept and the `W-31.3` lines left out. Local on the merged tree: payroll, migration and app suites green.
- **Accepted as outstanding:** full list in the merge commit. The one that matters next: `PayrollTestApp` now allows every permission, so no payroll test can prove a 403.
- **Still on the branch:** `W-31.3` (`a8632c5`) and its fix `edb9fdb` (pushed 2026-09-29, not yet reviewed). sayeed rebases onto `main` so `943a5e7` drops out.
- **Unblocking:** `W-47.4` now waits on `W-35.2` only. Nothing newly Ready.

## 2026-09-29 — `W-31.1` and `W-31.2` merged (`ac94662`)

- EPF and ESI settings (`V062`–`V063`) and professional tax (`V064` reference slabs for 21 states, `V065`–`V067` tenant overrides and history) are on `main`. Tamil Nadu at the 2024 rates; month-split override slabs allowed, as legacy.
- Gates 5/5 for both, CI green on `ac94662`, one independent read per ticket. Squashed from `W-39-1-attendance-capture` without `W-31.3`; one shared test schema conflicted with `W-32`, both sides kept.
- **Not merged:** `W-31.3` (`a8632c5`) stays on that branch. A salary save rolls back with a 500 when the employee has no personal row, and no test reaches the date-of-birth lookup. sayeed must **not** reset the branch to `main`; rebase it onto `main` so the merged commits drop out.
- **Accepted as outstanding:** full list in the merge commit. The one that matters next: `epf()`/`esi()`/`resolve()` take a `tenantId` but RLS follows `TenantContext`, so `W-31.4` must bind the tenant in the worker.
- **Unblocking:** `W-31.3` waits only on its own fix; `W-31.4` on `W-31.3` and `W-29.3`; `W-47.1b` on `W-45`, `W-28`, `W-18.1`. Nothing newly Ready.

## 2026-09-29 — `W-32.1`, `W-32.2`, `W-32.3`, `W-32.4` merged (`b704f3c`)

- Tax declaration is on `main`: window per tenant per FY and the employee header with submit, reopen and lock (`V070`–`V072`); house rent, home loan and let-out property (`V073`–`V076`); Section 6A with seed caps, pre-tax deductions, previous employment (`V077`–`V079`); other income and the tax summary, totals computed on read (`V080`–`V081`).
- Gates 5/5 for all four, CI green on `f81194c`, one independent read per ticket. Two blockers fixed before merge: every NEW-regime house-rent or let-out save returned 500; the branch's `reference/V096` clashed with main's `core/V096`.
- **Migration numbers:** the two FY 2026-27 reference scripts are `V105` and `V106`. `V097`–`V098` stay `W-35.1`'s and `V104` `W-33.3`'s. The founder's `W-36.3` and `W-36.5` specs move to `V107` and `V108`–`V109`.
- **Founder decision:** `V105` and `V106` carry the FY 2025-26 statutory values into 2026-27 unchanged, as in the frozen system. The tax-rule owner re-checks them before the first real pay run.
- **Accepted as outstanding:** the declaration FK does not tie employee to tenant at the database level (the service check covers it); two concurrent first reads can race to a 500; the 409 and 404 mappings are not proven over HTTP.
- **Newly Ready:** `W-33.1` (mohit). `W-33.2` waits on `W-33.1`; `W-36.1` on `W-29.2`; `W-47.3` on `W-45` and `W-25`.
- mohit resets `Dev-Mohit` to `main` before `W-33.1`.

## 2026-09-29 — devashis lane merged (`b6e6012`): `W-19`, `W-20.1`, `W-20.2`, `W-21`, `W-22.2`, `W-23.1`, `W-23.2`, `W-30.1`, `W-39.2`

- Nine tickets in one squash of `dev-devashis` at `46a13dd`. Pay input ledger with period and run locks (`V031`, `V032`, `V060`), overtime capture through the ledger (`V041`), document store (`V037`), notifications and reminder rules (`V038`, `V039`, `V093`), export and scheduled reports (`V040`, `V095`, `V096`), audit and notification retention (`V094`).
- Gates 5/5 for all nine, CI green on `46a13dd`, one independent read per ticket. Three defects fixed before merge: a ledger row could be reversed twice (a retried reverse or a double-clicked overtime cancel flipped the pay total); a 23:50 report schedule or reminder never ran because no quarter-hour sweep lands before midnight. Review items B-1 to B-4 and the 2026-09-26 send-back items 1–6 all verified fixed.
- **Build:** `jackson-bom` pinned to 2.21.6 for CVE-2026-68497, which turned the dependency scan red on every branch on 2026-09-29. Drop the pin when the Boot parent moves past it.
- **Accepted as outstanding by the founder:** the full list is in the merge commit. The ones that need a decision: a retried overtime POST posts twice because the spec's idempotency key is the new row's own id; W-23.2 does not yet read report rows as `readonly_user`; a W-19 write does not check the employee belongs to the tenant.
- **Before the automatic deploy:** run `deploy.sh` and the Bicep by hand so `document-link-secret` and the retention secret exist, or `app` and `worker` crash-loop.
- **Local databases:** `V031` was edited in place before it reached `main`; a database that applied the earlier version needs `flyway repair` or `compose down -v`.
- **Newly Ready:** `W-24.2` (krushna, after `W-24.1`). `W-29.1` now waits on `W-28` only; `W-29.3` on `W-29.2` and `W-18.1`; `W-30.2` on `W-29.3`; `W-40` on `W-16` only. devashis has nothing assigned and resets `dev-devashis` to `main`.

## 2026-09-28 — `W-39.1` merged (`3bf5b10`)

- Attendance capture is on `main`: `core.attendance` (`V030`) with RLS and two tenant-led indexes; `PUT /api/v1/attendance` (1–1000 entries, all-or-nothing, idempotent per employee-date), `GET` by date range (≤ 93 days), `DELETE` one row. `AttendanceQuery.days()` is `W-18`'s read. Permissions are `core.attendance.read` / `core.attendance.manage` (the `V025` names; the spec's `hrms.*` paragraph was corrected at merge).
- Gates 5/5, CI green on `0dabf74`, one independent read, no send-back. Three shared test schemas conflicted with `W-15` and `W-27` on adjacent lines; both sides kept, merged tree compiles and passes spotless.
- **Accepted as outstanding by the founder:** remarks over 255 chars returns 500 not 400; no database-level cross-tenant write IT (as `W-26`, `W-27`, `W-32`); audit assertion is `>= 1`, cannot tell insert from update; future-date check uses the server zone until a tenant locale exists.
- **Not merged:** `663f84a` (`W-31.1`) was pushed to the same branch after the review. It stays on `W-39-1-attendance-capture` and goes through its own `/merge`. sayeed must **not** reset that branch to `main`; rebase it onto `main` instead so the `W-39.1` commits drop out.
- **Unblocking:** `W-40` now waits only on `W-39.2` and `W-16`. `W-18` unchanged (waits on `W-16`, `W-17`). Nothing newly Ready.

## 2026-09-28 — `W-27.1` and `W-27.2` merged (`79c8825`)

- FBP is on `main`: `payroll.fbp` (`V051`), the three `payroll.fbp.*` action codes with grants for new and existing tenants (`V052`), and `payroll.employee_fbp_component` (`V053`), all with RLS. Employee declares under `/me/fbp-declaration` while the window is open, the officer any time; each line capped at its salary line; revise carries forward capped; editing a future version re-caps. The version-in-force read shows declared and unallocated amounts for `W-29`.
- Gates 5/5 for both, CI green on `ad569bb`, one send-back: empty reminder list and future-version re-cap fixed and proven by ITs; RLS write and re-submit ITs added.
- **Accepted as outstanding by the founder:** lock and unlock create a plan row; plan RLS IT has no cross-tenant INSERT; no test of the four permission gates; window-closed IT does not assert rows unchanged; pool excludes inactive components while the declared sum includes them; bare DTOs and camelCase JSON as for `W-26`. Full list in the merge commit.
- **Carried into `W-29.1`:** a declaration made after a future-dated revise lands only on today's version.
- **Still outstanding from `W-26`:** raw-SQL RLS write check in `ComponentRlsIT`; unused `spring-boot-starter-validation` in the payroll pom.
- **Unblocking:** `W-29.2` and `W-47.1b` lose their `W-27` wait but still wait on `W-29.1` and on `W-45`, `W-28`, `W-31`. Nothing newly Ready. biren's next is `W-45`.
- biren resets `dev-biren` to `main` before `W-45`; the ticket-named branch `W-27-1-fbp-plan` can be deleted.

## 2026-09-28 — `W-15.1`, `W-15.2`, `W-15.3` merged (`a34c14f`)

- The approval engine is on `main`: `core.approval_definition`, `approval_instance`, `approval_step`, `approval_delegation` (`V089`–`V092`), all with RLS. Seven flows seeded per tenant. Sequential and any-order routing along `chainAbove`; outcome handler called once after commit and retried by the sweep; delegation, working-day escalation, reassign and history.
- Gates 5/5, CI green on `4313f54`, two independent reads and a third pass; one blocker (retry ran without a transaction) fixed and proven by an IT before merge.
- **Accepted as outstanding by the founder:** no-handler flow silently claimed; no row lock on completion; `ROLE` routes to the first holder; holiday clock is a stub until `W-17`; escalation and reassign ignore delegations; five FK columns unindexed; assignee not validated; handler receives the instance id. Full list in the merge commit.
- **Deferred to `W-16.3`:** same-day `PUT` should version, not rewrite; a `CANCELLED` decision value for steps never seen.
- **Consumers:** `hrms` and `payroll` implement `ApprovalOutcomeHandler` per flow and `hrms` supplies the `PROJECT_MANAGER` `ApproverResolver`. A flow with no handler is not yet a startup failure.
- **Newly unblocked:** `W-16.1` (karma, next). Stream E can start. `W-40` still waits on `W-39` and `W-16`.
- karma resets `dev-karma` to `main` before `W-16.1`; the ticket-named branch `W-15-1-approval-definition` can be deleted.

## 2026-09-28 — `W-26.1` and `W-26.2` merged (`a3ad0a3`)

- Payroll has started. `payroll.earning`, `deduction`, `benefit`, `reimbursement` (`V042`–`V045`) and `payroll.ctc_structure` with its three component-row tables and `employee_statutory_profile` (`V046`–`V050`) are on `main`. Split computed server-side at scale 4; `versionInForce(tenant, employee, date)` is the pay run's read.
- Gates 5/5 for both, CI green on `5eec96d`, one review round: the future-version `PUT` crash was fixed and covered by an IT before merge.
- **Accepted as-is by the founder:** `PUT` does not check the new date; BASIC matched by code for benefits; missing `calculation_type` defaults to `FLAT`; bare DTOs until a shared envelope exists.
- **Outstanding, carried past `W-27.1`:** raw-SQL RLS write check in `ComponentRlsIT`; unused `spring-boot-starter-validation` in the payroll pom. Payroll ITs use a test stand-in for `EmployeeService`.
- **Newly unblocked:** `W-27.1` (biren, next). `W-27.2` still waits on `W-27.1`; `W-29.1` on `W-28` and `W-19`; `W-31.3` on `W-31.1`.
- biren resets `dev-biren` to `main` before `W-27.1`.

## 2026-09-27 — `W-13.3` and `W-14.2` merged (`ccc8e48`)

- `GET /api/v1/employees` is real: paged (25, clamped at 100), sorted, status-filtered, prefix search on name, number and work email. Tenant comes from the bound context only; `includeDeleted=true` needs `core.employee.delete`. `EmployeeSearchRlsIT` proves the count is the tenant's. The `core.employee` menu item is in the catalogue.
- `core.reporting_line` (`V028`) with RLS and the self-manage check; `PUT`/`GET` reporting-line, manager-chain, org-chart. Cycles refused on write at any depth. `chainAbove(employee, asOf)` is the seam `W-15.2` calls.
- **Newly Ready:** `W-15` (karma), `W-39.1` (sayeed), `W-40` no longer waits. Payroll stream is no longer blocked on `W-13.3`.
- **Deferred:** the `currentEmployee` unit test from `W-13.4`, again. No warning when a manager is deactivated; `chainAbove` stops silently there. Org chart walks every active primary line in memory, `depth` optional. Search JPQL is exercised on Postgres for first name only.
- **Founder decision 2026-09-27:** a back-dated or same-day primary `PUT` closing a later-starting line the day before the new start is accepted behaviour, not a defect.
- Gates 5/5 for both, CI green on `52a3241`, one squash commit for the two tickets. Spec § 8 curl and psql checks were read, not run. sayeed resets `W-13-3-employee-search` (or `dev-sayeed`) to `main`.

## 2026-09-26 — `W-09.1` merged (`c79755c`)

- `V027` seeds `OLD`-regime `SENIOR` and `SUPER_SENIOR` slab headers, brackets and history for FY 2023-24 to 2025-26. D-8 (#146) closed. `NEW` regime has no age rows by design.
- `ReferenceSchemaIT` now filters brackets on `age_category`; the join-on-year-and-regime trap from spec § 9 is gone.
- **Deferred:** the `V099` annual-update fixture gains the age pair when `W-33` first reads them.
- Gates 5/5, CI green on `646c1a9`, reviewer approved with two cosmetic notes. Spec § 8 Docker `psql` checks were read, not run.
- Open defects: `D-9` only (manual § 8 checks, sayeed). sayeed's next: D-9, then `W-13.3`. sayeed resets `W-09-1-age-category-seed` (or `dev-sayeed`) to `main`.

## 2026-09-26 — `W-13.4` merged (`e699699`)

- Employee ↔ login link is on `main`: `core.employee.user_account_id` (`V026`), `currentEmployee()`, `PUT /employees/{id}/login`, and `update_own` on the personal and contact `PUT`s through `@RequiresAction(anyOf)`. D-6 closed.
- **Decided once:** Flyway `out-of-order` is on. Lanes merge in tracker order from here; no renumbering.
- Merge-review fix carried in: soft delete clears the link, so a rehire can take the same account.
- **Newly unblocked:** `W-13.3` (sayeed, next) and `W-09.1`; the `W-13.4` half of `W-24.2`, `W-25` and `W-32.1`.
- **Deferred to `W-13.3`:** personal-section self-service IT; a `currentEmployee` unit test that reaches the no-account and no-link branches.
- Branch merged was `ticket/feature-sayeed` again; sayeed resets it to `main` before `W-13.3`.

## 2026-09-26 — `W-21`, `W-20.1`, `W-23.1` sent back again (`dev-devashis` at `dd1cda1`)

- Gates and CI green, but only item 1 of six (Flyway placeholders) is fixed. Items 2–6 untouched since `1dd05f0`; item 2 (inactive template still sends the default) blocks.
- Before this merges: run `deploy.sh` and the Bicep by hand so `document-link-secret` exists, or `app` and `worker` crash-loop on the automatic deploy.
- Decide once: Flyway `out-of-order`, since lane numbers now merge out of order (`V033`/`V034` already above `V026`–`V032`).
- Details in `docs/trackers/DEV-TRACKER.md` § 3d, second review.

## 2026-09-26 — `W-12.3` merged (`a4f31ae`)

- `W-12` is complete on `main`: navigation feed, feed-driven shell routes, `useCan`, tenant-switch refetch, boot-time catalogue check, enforcement IT against real controllers, frontend tests in CI.
- **Newly unblocked:** `W-24.1` (krushna, next), `W-45` shell (unassigned, stream F).
- **Deferred:** the menu holds core items only; `core.employee` returns with `W-13.3`, timesheets and pay runs with their tickets. Spec § 8's Globex expectation holds from the first module item.
- Merged `code/`, the spec and the `ci.yml` frontend-test step only; the branch's `.agents/` move stays out. krushna resets `W-12-3-navigation-feed` (or `dev-krushna`) to `main` before `W-24.1`.

- All ten review items closed on the branch; CI green; done-check 5/5. Details in `docs/trackers/DEV-TRACKER.md` § 3c "Fixed".
- Catalogue now lists only endpoints that exist; the boot-time validator refuses a dead item. Employees, timesheets and pay runs return with their tickets.
- Founder to accept: Globex sees core items only until a module endpoint ships (spec § 8 deviation, recorded in § 14a).
- Founder merges: `code/`, the spec, the `ci.yml` frontend-test step. `.agents/` move stays out.

- All five done gates pass and CI is green, but three of the seven 2026-09-25 review items are still open: frontend tests never import the real hooks, the two module items still point at unbuilt endpoints with an inert dev check, and the tenant-switch refetch can never fire. Commit messages say they are fixed.
- Three same-pass items added: the employees list stub answers `200 []` to everyone, the enforcement IT accepts 404 for a visible item, and `actions` equality is not asserted.
- Trial squash onto `main` is clean apart from the known `PermissionGuardTestApp` scan-list conflict.
- Details in `docs/trackers/DEV-TRACKER.md` § 3c, second review. krushna's next: fix on the branch, re-run `check-done.mjs W-12.3`, come back for `/merge`.

## 2026-09-25 — `W-21`, `W-20.1`, `W-23.1` sent back (`dev-devashis` at `1dd05f0`)

- Not merged. CI red on the migration module: `V038` seeds template bodies with `${...}` placeholders and Flyway reads them as its own. Every deploy would stop at `V038`. With placeholder replacement off, all 52 migration ITs pass, so it is the only migration fault.
- Second blocker: `PUT` a notification template with `active=false` does not switch the channel off — the lookup skips inactive rows and falls back to the seeded default.
- `W-21` and `W-23.1` code is approvable; they ride on the same branch, so they wait for the `W-20.1` fix. Trial merge onto `main` is clean.
- Details and the same-pass items in `docs/trackers/DEV-TRACKER.md` § 3d. devashis's next: fix on `dev-devashis`, re-run `check-done.mjs` per ticket, come back for `/merge`.
- Founder to confirm: `W-23.1` was rebuilt over `employee`, `org_master` and `audit_log` instead of leave balances and pay inputs, recorded as "accepted by the owner".

## 2026-09-25 — `W-52.1` and `W-53.1` merged (`5c07c45`)

- The worker consumes the queue: `QueueConsumerLoop` in `worker`, `StorageQueueConfig` in `shared` so `app` can enqueue, `GET /api/v1/jobs/{jobId}` guarded by `core.job.read`. D-2, D-3 and D-7 are fixed.
- Idempotency is an atomic claim (`JobService.claimForRun`), and a failing job is retried and marked `FAILED` on the third delivery under its tenant. `QueueRoundTripIT` proves it against Azurite and Postgres with nothing mocked.
- **Newly unblocked:** `W-29.4` pay run async (still after `W-29.3`); the `W-52.1` half of `W-22.2` and `W-23.2` (both still need `W-20.2`).
- **Still open from `W-52`:** a stale-`RUNNING` sweep after a worker dies mid-job (spec §9), and a local queue stand-in in `compose.yml`.
- sayeed's next: `W-13.4`. The branch merged was `ticket/feature-sayeed`; the tracker assigns `dev-sayeed`.

## 2026-09-25 — `W-12.1` and `W-12.2` merged (`b7d03ec`)

- Subscription, module selection and entitlement enforcement are on `main`: `core.subscription`, `core.subscription_module` (`V034`), tenant locale columns (`V033`), `@RequiresModule` in `shared`.
- Dev seed now differs: Acme holds `PAYROLL`, Globex `HRMS` + `PAYROLL` (`infra/docker/seed/04-subscriptions.sql`).
- **Newly unblocked:** `W-12.3` (krushna, next), `W-24.1` (krushna, after `W-12.3`), and the `W-12.1` half of `W-20.2` and `W-24.2`.
- Merged as code and tests only; the branch's harness move to `.agents/` was left out on purpose.

## 2026-09-25 — `W-04.1` and `W-11.3` merged (`3350cf2`)

- The backend suite is green on `main` again (`D-1` fixed).
- The permission catalogue is corrected: leave, holiday and attendance codes are `core.*`, 24 codes added, no tenant admin holds `core.tenant.provision` (`D-4`, `D-5` fixed).
- **Newly unblocked:** every corrected Core spec that was waiting on `W-11.3` for its codes — `W-12.x`, `W-14.2`, `W-15.x`, `W-16.x`, `W-17`, `W-18.x`, `W-19`, `W-20.x`, `W-21`, `W-22.2`, `W-23.x`, `W-25` — and `W-52.1`.
- Defects still open: `D-2`, `D-3` (`W-52.1`), `D-6` (`W-13.4`), `D-7` (`W-53.1`), `D-8` (`W-09.1`), `D-9` (manual). All but `D-9` are in flight on `dev-claude`.
- The defect list lives in `docs/trackers/DEV-TRACKER.md` § Defects on `main`.

## Where the project is

**Design finished. Build started. Nothing in production.**

| | |
|---|---|
| Repository | `infinevocloud-HCM-Suite/infinevo-platform`, private |
| Tickets | **112** — 28 closed, 84 open. GitHub is authoritative, this file is the summary |
| Waves | 9. **Wave 1 is done — all 7.** Wave 2 starts at `W-09` |
| Merged | `W-01` skeleton (#1) · `W-02` local stack (#3) · process skills and merge gate (#97) · `W-03` build pipeline (#4) · docs route through gate 5 (#100) · `W-04` test foundation (#5) · `W-05` Postgres & schemas (#6) · docs back in line with `W-05` (#114) · `W-49` containerisation (#69) · `W-50` Azure IaC (#70) · `W-51` networking & identity (#71) · `D-50` Storage Queue (#127) · `W-06` Flyway (#7) · **`W-07` tenant model (#8)** · **`W-08` tenant binding filter (#9)** · **`W-09` reference schema & seed (#10)** · `W-52` queue & worker (#72) · `W-60` observability (#80) · **`W-53` redis cache & invalidation (#73)** · docs for `W-51` (#132) and `W-07` (#142) as built · **`W-22.1` audit trail (#26)** · **`W-10` identity (#11)** · **`W-13.1` employee record (#14)** · **`W-11.1` role catalogue (#12)** · **`W-11.2` permission check (#12)** · **`W-59` scanning (#79)** · **`W-61` alerting (#81)** · **`W-55` index & query standard (#75)** · **`W-62` backup & DR (#82)** · `W-54` deployment pipeline (#74) · `W-56` secrets (#76) · **`W-14.1` org masters (#15)** · **`W-13.2` employee detail (#14)** · **`W-63` load test (#83)** |
| Team | `developers`, Write access. Gau318 `#6` · BirenGit `#69` · SayInfi `#5` |

> **`W-50` and `W-51` are verified as code and not as an environment.** The Bicep builds
> and lints clean and the scripts parse, but no live check has ever run: not Front Door
> routing, not the WAF, not the six private-path probes, not the 16 role assignments, not
> the migration job. **#124** is the follow-up covering both and should be treated as part
> of the tickets, not as polish. The shape of the risk is `W-50`'s `AcrPull`: declared,
> never exercised, green through four gate passes.

> **`D-50`: the job queue is Azure Storage Queue, not Service Bus.** A private endpoint on
> Service Bus is Premium-tier only, roughly ten times Standard, which `D-19` scale does not
> justify. `D-44` is superseded. Consequences that outlive this ticket: **`W-52` must
> handle idempotency in code**, since Storage Queue does not guarantee ordering, and the
> local stand-in moves from RabbitMQ to Azurite's queue service.

---

## `W-13.1` Employee record merged — layer 0 is done

`core.employee` (**`V010`**) is the first employee table isolated by row-level security
rather than by a `WHERE` clause someone remembered. **BUG-002 is fixed for this table**; the
other 38 HRMS entities are `W-67`'s.

| | |
|---|---|
| Merged | `7d0bab6`, closing **#14** |
| Tests | 34, none skipped. The RLS test asserts on a raw `app_user` connection, not through the service |
| Review | 4 findings, no High, all fixed on the branch |

Two legacy defects corrected rather than carried: `date_of_joining` is a real `DATE` where
`BasicDetails.java:44` holds a `String`, and `employee_number` is unique **within** a tenant
where `employeeUniqueId` (`:140`) is globally unique — which in a shared database lets one
customer's numbering block another's.

> **`W-13.3` search will trip on soft delete unless it is careful.** The repository extends
> `JpaRepository`, so `findById`, `findAll`, `getReferenceById` and `deleteById` are
> inherited and none filters `is_deleted`. Nothing uses them today. Search and listing is
> exactly the ticket that reaches for `findAll`, and it would return soft-deleted employees
> silently. The repository javadoc says so now, and names `W-13.3`.

> **No database `CHECK` on `status`.** The three-value vocabulary lives only in Java, so a
> row written outside the service is accepted at write and fails at **read**, as a Hibernate
> enum conversion error. `W-67` is the caller that will hit it, and it is the ticket that
> knows what the legacy values actually are.

---

## Layer 1 — four of ten merged, 2026-09-24

The three that unblocked the most are in. Six remain, all independent of each other.

| Branch | Blocks |
|---|---|
| ~~`W-14-1-org-masters`~~ **merged `235aab2`** | `W-14.2` and `W-17` — now unblocked |
| ~~`W-13-2-employee-detail`~~ **merged `5228385`** | `W-25` portal; **the audit opt-in is in, the trail now captures** |
| ~~`W-11-1-role-catalogue`~~ **merged `172eaaa`** | `W-11.2`, `W-12.2`, `W-24.2` — now unblocked |
| ~~`W-11-2-permission-check`~~ **merged `23d1126`** | — |
| `W-12-1-subscription` · ~~`W-13-3-employee-search`~~ **merged `ccc8e48`** · `W-19-pay-input-ledger` · `W-20-1-notifications` · `W-21-document-store` · `W-23-1-export` · `W-22-2-audit-retention`* | **the six still open**, plus `W-14.2` and `W-17` newly unblocked |

\* `W-22.2` is **layer 3 in practice**, not layer 1: its spec says "blocked by W-22.1", but
it also sweeps `core.notification` (`W-20.1`) and uses the scheduler (`W-20.2`). **It still
has no GitHub ticket and must be raised.**

> **Founder decision, 2026-09-23, now shipped: `W-13.2` turned the audit trail on.** `W-22.1` shipped the
> mechanism and it has recorded **nothing** since, because no production table carries
> `@Audited`. `W-13.2` annotates the employee tables and fixes
> the `@Embedded` redaction gap `W-22.1` deferred — without which the first audited entity
> holding an address or bank detail writes it in clear. **This is scope added to an approved
> spec, by the founder, and is recorded in the spec itself.**

> **`W-11.1` and `W-11.2` merged 2026-09-24.** `W-11.1` took `V020`–`V023`.
> Every `core`/`shared` endpoint now needs `@RequiresAction` — `EndpointGuardCoverageTest` fails
> otherwise. Run `infra/docker/seed/seed.sh` after `migrate`, or local logins get `403`.
> Outstanding: `app`'s `JobStatusController` is unguarded; employees cannot read their own
> record until an ownership ticket uses the `_own` codes.

**Flyway continues from `V024`.** Used on `main`: `V001`, `V002`, `V006`, `V008`, `V009`, `V010`, `V011`, `V012`–`V019` (`W-14.1`, `W-13.2`), `V020`–`V023` (`W-11.1`). The
rule is the next number **above everything on `main`**, not the next free one — `W-10` had to
be renumbered for exactly that, and CI cannot catch it because CI starts from an empty
database.

---

## `W-13.2` Employee detail merged — the audit trail now captures, 2026-09-24

Five optional one-to-one sections of `core.employee` (`V015`–`V019`), each written through
`PUT /api/v1/employees/{id}/{personal,contact,identification,employment,bank}`.

| | |
|---|---|
| Merged | `5228385`, closing **#14** |
| Tests | full suite at merge: 8 modules, 0 failures, 0 skips. CI green on the branch head `cdcb3aa` |
| Review | 5 findings, 2 Medium, all fixed on the branch |

**`@Audited` is on the five sections and on the root `Employee`** — the founder's added
scope. The redaction fix landed first and in that order, because these tables hold a bank
account number, an IFSC and a PAN. An association had been audited as
`String.valueOf(entity)`, so a bank change recorded `…Employee@1b6d3586` and named nobody.

Outstanding, and each names its owner:

| What | Owner |
|---|---|
| No `CHECK` on `payment_mode` or `bank_account_type` — a row written outside the service fails at **read**, as a Hibernate enum conversion error. Same shape as `core.employee.status` | `W-67` |
| PAN, Aadhaar and bank account number are **not** unique within a tenant. The frozen columns are globally unique, which in a shared database lets one customer's row block another's | `W-67` |
| HRMS's address `country` column is not carried | — |
| `check-done.mjs` gates 2 and 4 accept **any** `W-13*` spec for a `W-13.2` branch. A branch with no spec of its own would pass, and could edit a sibling's spec | #101, #104 |

---

## `W-14.1` Org masters merged — 2026-09-23

Department, designation and work location (`V011`–`V013`), each tenant-scoped and
RLS-isolated, plus the three nullable columns on `core.employee` that let an employee hold
them (`V014`). Payroll modelled these properly; HRMS kept department and job title as plain
strings with no lookup table, no foreign key and no validation.

| | |
|---|---|
| Merged | `235aab2`, closing **#15** |
| Unblocks | `W-14.2` reporting line, `W-17` holiday calendar |

> **The cross-tenant assignment check is load-bearing, not belt and braces.** The columns
> carry foreign keys, but PostgreSQL runs referential integrity as the table **owner** with
> row security off, and the owner is `migration_user` — so the database accepts an employee
> in tenant A pointing at a department in tenant B. `EmployeeAssignmentIT` demonstrates
> exactly that, then proves the service refuses it.

Free-text conversion is **deliberately not attempted** — it is `W-67`'s, with production
data in front of it, and three migration comments push back on it by name.

Two things carried forward: `EmployeeResponse.from` initialises up to three lazy proxies,
harmless today but an **N+1 across a page** the moment `W-13.3` adds search and listing; and
section 8's verification block was run by `/develop` but **not independently re-run**,
because the platform Postgres was not up during the review.

---

## `W-55` Index & query standard merged — 2026-09-24

Tenant-leading index convention, batch fetching, and HikariCP connection pool calibration are active.

| | |
|---|---|
| Merged | `2ccd723`, closing **#75** |
| Shipped | Tenant-leading composite index conventions documented in `code/backend/migration/README.md`; Flyway `V024__index_standard_optimizations.sql` (`core.employee`, `core.job_status`); automated convention enforcement in `DatabaseIndexConventionIT` (`core`, `hrms`, `payroll`); global batch fetching (`default_batch_fetch_size: 25`) in `app` and `worker`; HikariCP pool calibration (App: 10 max/5 min, Worker: 5 max/2 min, leak detection 30s) compatible with statement-level tenant binding proxy (`D-57`); `QueryCountIT` verifying N+1 elimination |
| Tests | 6 index convention tests, 4 Hikari pool calibration tests, 1 QueryCount integration test |

---

## `W-59` Scanning merged — 2026-09-23

Security scanning is now active on every pull request and push to `main`.

| | |
|---|---|
| Merged | `066ba6f` (via `ebb1d14`), closing **#79** |
| Shipped | Trivy dependency scanning (`code/backend`, `code/frontend`), Semgrep SAST (`p/java`, `p/javascript`, `p/owasp-top-ten`), Gitleaks secret detection, Trivy container image scanning, `.github/dependabot.yml` daily scanning |
| Upgrades | Spring Boot parent 3.3.13 → 3.5.16 (`D-60`, clearing 29 CVEs); Vite 5.4.10 → 8.0.16 & `@vitejs/plugin-react` 4.3.3 → 6.1.1 |
| Decisions | `D-60` (Spring Boot 3.5.x supersedes `D-39`), `D-61` (Dependabot alerts & config) — **neither is in `07-decisions.md`; the file still ends at `D-59`.** `sync-docs` work |

---

## `W-10` Identity merged — 2026-09-23

One Keycloak login now reaches the platform. **BUG-001 is closed** — HRMS minted its own
JWT with a hardcoded secret while Payroll validated Keycloak tokens, and neither recognised
the other.

| | |
|---|---|
| Merged | `ac1e531`, closing **#11** |
| Shipped | `core.user_account` (**`V009`**), one `SecurityFilterChain` in `shared`, `GET /api/v1/me`, per-request profile sync, the rewritten dev realm and its seed, Keycloak login in the frontend shell |
| Tests | 21 identity and security tests, none skipped. `LoginFlowIT` starts a real Keycloak 25 and mints a token |
| Review | one **High** and four Medium fixed on the branch; two deferred |

> **Nobody has ever actually logged in.** CI is green and `LoginFlowIT` runs a real
> Keycloak, but spec §8 steps 2–4 — bring the stack up, mint a token with `curl`, call
> `/api/v1/me` — have never been run by anyone. That matters more here than usual, because
> the High the review found was exactly the class of defect that survives a green suite:
> Keycloak stamps `iss` from the host the request arrived on, so a browser at
> `localhost:8081` and a backend validating `keycloak:8081` disagreed on every token, and
> `LoginFlowIT` could not see it because it mints and validates through one mapped port.
> **The fix — pinning `KC_HOSTNAME_URL` and splitting `issuer-uri` from `jwk-set-uri` — is
> reasoned and CI-green, not exercised against a running stack.**

Three other defects worth carrying forward as patterns, not items:

| Found | Shape |
|---|---|
| `V007` sat below the already-applied `V008` | CI starts from an empty database, so out-of-order migration is invisible to it and breaks every existing dev volume. **Renumbered to `V009`** |
| Liveness probes passed security and were then refused `401` | Two permit lists that must agree — `ResourceServerConfig` and `TenantContextFilter` — and only one was updated |
| Genuine `404`s and `500`s came back as `401` | Error dispatch re-runs the filter chain; nothing permitted `/error` |

**Deferred, and recorded in the merge commit:** `MeController` lives in `shared`, so the
worker also serves `/api/v1/me` — authenticated, but outside its stated contract and as a
role with no `USAGE` on `core`; it belongs in `app`, which is a module move. Three READMEs
still describe the pre-`W-10` realm and none records the dev logins §8 depends on — that is
`sync-docs` work.

> **Nobody can self-register.** A user with no `core.user_tenant` row gets `401` and nothing
> creates one. That is `W-24.2` invitations, by decision, not an oversight.

---

## `W-22.1` Audit trail merged — 2026-09-23

The first Stream C ticket built, and the first built one ticket to one branch.

| | |
|---|---|
| Merged | `6fb4012`, closing **#26** |
| Shipped | `core.audit_log` (`V008`), a Hibernate post-commit listener, `GET /api/v1/audit` |
| Tests | 34, **none skipped** — `docker.api.version` from `W-09` is why |
| Review | 9 findings, no High. Five fixed on the branch, three deferred with reasons |

> **It captures nothing today. No production class carries `@Audited`.** The spec named
> `core.tenant` and `core.user_tenant` as the proof; neither has a JPA entity — both are
> raw JDBC in `TenantMembershipService.java:44-58` — so a Hibernate listener cannot observe
> them, and annotating them would have proved a dead path. §2 of the spec records this.
> **The first real opt-in belongs to `W-13`.** Until then the mechanism is proved only
> against a test entity.

> **`W-22.2` retention is not raised and must be.** Nothing deletes an audit row; growth is
> unbounded, which the spec's own §9 calls "certain". The seven-year window exists only as a
> decision inside `W-22-1-audit-trail.md` §13.

Two deferrals worth knowing before the next audited entity lands: an audit insert that fails
does so **after** the business transaction has committed, so the caller sees a failure for
data that is already durable (belongs with `W-22.2`); and a property mapping to several
columns — an `@Embedded` or a `@ManyToOne` — falls back to its Java name and
`String.valueOf`, which the redaction deny-list cannot match. **`W-13` is the first ticket
that will have an association, so `W-13` must fix that or it writes PII in clear.**

One guard-shape lesson worth repeating: `@Audited` was written without `@Inherited`, so it
would have captured nothing on any subclass, silently and forever. Found by the review, not
by the build, and it is the same shape as `W-07`'s per-file grep (#137).

---

## The Core build is one ticket to one branch — 2026-09-23

**`W-10`, `W-12` and `W-13` were being built together on a single branch. That branch cannot
merge and never could.** It is preserved, unmerged, as **`origin/salvage/W-10-old`**.

| Why it is stuck | Detail |
|---|---|
| Gate 5 | A `W-10` branch may change only `docs/target-state/features/W-10-*`. It also wrote the `W-12` spec |
| Flyway collisions | It holds `core/V003`, `V004`, `V005`; `main` holds `reference/V003`, `V004`, `V005`. One global sequence — the migrate job dies |
| Harness deleted | It removes all of `.claude/` — four hooks including `guard-edit` — and installs `.agents/`. That is why a `W-10` branch could write a `W-12` spec |
| 35 commits behind | Predates `W-09`, `W-52`, `W-53`, `W-56`, `W-60` and `W-22.1` |
| Tests never ran | No `docker.api.version`, so every integration test skipped under a green build (#117). `EntitlementEnforcementIT` — the only proof of the `403` — has never executed |

> **`origin/W-10-identity` was re-pushed at 16:01 on 2026-09-23 with `W-13` added on top**
> (`2c524b5`, Sayeed). It now carries three tickets and a third collision, `core/V005`
> against `reference/V005`. **Work on it is not reaching `main` and each addition makes the
> salvage larger.** This needs a decision, not a further commit.

**The order Core is built in** is the dependency layering in
`.claude/outputs/2026-09-22-plan-W-*.md`. Layer 0 is the three tickets with nothing in front
of them: `W-10` · `W-13.1` · `W-22.1`. `W-22.1` is done. Branches for the other two exist
locally with their specs promoted and no code: `W-10-identity` (`77b9af1`) and
`W-13-1-employee-record` (`6bc7584`).

> **Flyway numbers are pre-allocated across the programme so parallel branches cannot
> collide** — but the allocation has already had to move once, and the rule is stricter than
> "don't repeat a number". `V008` went to `W-22.1`. `W-10` was allocated `V007` and **had to
> be renumbered to `V009`**, because a script below the highest already applied fails
> `validate-on-migrate` on any database that has run the later one. CI never sees this: it
> starts from an empty database every time.
>
> **So the live rule is: take the next number above everything on `main`, not the number the
> plan reserved.** `V001`–`V002`, `V006`, `V008`–`V009` are used. **`W-13.1` takes `V010`**,
> and layer 1 continues from `V011`. A branch that picks its own number without checking
> `main` is how the salvage branch got three collisions.

**Two CI runs per ticket, and one is waste.** `ci.yml` triggers on `push: branches: ['**']`,
so pushing at the end of `/develop` and again after the review's fixes burns two runs, and
gate 7 only ever reads the second. The fix is to push once, after the review — a change to
the `develop` skill, on its own branch.

---

## `W-54` Deployment pipeline merged — 2026-09-22

`.github/workflows/deploy.yml` promotes the image CI already built rather than rebuilding
it, runs the Flyway migration job, switches revision, and rolls back by shifting traffic.

| | |
|---|---|
| Merged | `b1f9533`, closing **#74** and **#138** |
| Feature | **code done — it has never run.** No deployment, no migration job, no rollback has been executed against a real subscription (#124) |

---

## `W-56` Secrets merged — 2026-09-23

Ten platform secrets now come from Key Vault, with no default value anywhere: the app fails
to start rather than running on a placeholder. `worker` gained its own database role.

| | |
|---|---|
| Merged | `64ec5fd`, closing **#76** |
| Roles | **five now** — `worker_user` and `keycloak_user` joined the three. None superuser or `BYPASSRLS` |
| Review | one blocker fixed on the branch: `--postgres-url` was parsed and ignored, so a rotation aimed at a test server hit the real Azure server |

**Verified as code, not as an environment.** Nothing here is proved against a deployment —
that is **#129**, and it covers whether a container actually resolves a Key Vault secret and
starts at all.

> **Two workflows are red on `main` and were red before this merge.** `Deploy` fails because
> `AZURE_CLIENT_ID`, `AZURE_TENANT_ID` and `AZURE_SUBSCRIPTION_ID` are not set as repository
> variables; `Azure Infrastructure CI` fails because no federated identity record matches
> `refs/heads/main`. Both are missing Azure configuration, not code, and both block #129.

**Rotation was removed entirely on 2026-09-23 (spec revision 6).** `rotate-secrets.sh` and
`SECRET_ROTATION.md` are deleted. The review found the script promised more than it did —
`--postgres-url` was ignored, two targets returned success having rotated nothing, and the
runbook gave a cadence to four secrets no code touched. A documented procedure that is not
real is worse than none.

> **There is now no rotation procedure at all.** Rotating a leaked secret means changing the
> database and Key Vault by hand and restarting the revisions, with nothing written down.
> That is the largest open gap in `W-56` and belongs to `W-64` or the first incident.

**§8 Rollback was corrected on 2026-09-23.** It told an operator to revert a Container App
secret reference to a previous version GUID. The references are unversioned by design — that
is what lets a revision restart pick up a changed secret — so there was no version to revert
to. The section now states what actually works: Container Apps keeps the last healthy revision
serving traffic, and a desynchronised password is reset by hand with `psql-admin-pw`.

Also outstanding: `id-web-dev` holds Key Vault read access the spec says it should not, and a
secret overwritten with a wrong value has no recovery path from the deployment.

---

## Build order corrected — 2026-09-23

Two lines in `09-build-order.md` described the frozen system wrongly and would have sent an
implementer down the wrong path.

| Said | Actually |
|---|---|
| "Payroll models locations properly; use that" | It models **work locations** properly. The holiday-to-location link is a `Set<String>`, so renaming an office orphans its holidays. Take the entity, fix the link |
| "a payroll event sends an email — something Payroll has never done" | It sends one: the payslip after a run, hard-coded in `PayRunServiceImpl`. The gap is the absence of a framework |

`legacy/docs/FEATURE_MAP.md` has a third error of the same kind — it says the pay run reads
loss-of-pay days from Payroll's own consumption table, while the code calls HRMS over HTTP.
**Deliberately not corrected:** `legacy/docs/` describes the frozen system and is left alone.

---

## Stream C is fully specced — 2026-09-23

**All 21 core-platform tickets are planned and founder-approved.** The nine that broke the
`plan-feature` size cap were split, so 16 tickets became 25; GitHub keeps the 9 parent tickets
and several specs now share one, with only the last saying `Closes #nn`.

| | |
|---|---|
| Specs approved | **33**, in `.claude/outputs/2026-09-22-plan-W-*.md` |
| Decisions settled | 69, recorded in `.claude/outputs/2026-09-22-plan-core-open-questions.md` |
| Evidence passes | 16, every claim carrying `file:line` |
| Can start today | **Layer 1 — ten branches, all in parallel.** Layer 0 is done |

Nine decisions went against the recommendation in the spec and are worth reading before
building: the pay divisor stays **calendar days** and a missing policy **falls back silently**
(both to keep payslip amounts identical at cutover), a leave-policy change applies to the
**year in progress**, self-approval is **allowed**, and the per-employee portal switch is
**kept**. All nine are listed in §6 of the open-questions file.

> **Approval is not promotion.** The specs live in `.claude/outputs/`. Each moves to
> `docs/target-state/features/W-nn-<slug>.md` on its own ticket branch during `/develop` —
> that is the only path `guard-edit` allows.

---

## Current direction

**One platform replacing four applications, then Azure.** A customer buys HRMS,
Payroll, or both, and upgrades with a switch rather than a re-onboarding.

One repository · one backend with three enforced modules (`core` / `hrms` / `payroll`)
· one React frontend · **one Postgres database with four schemas** · one login
(Keycloak, single realm) · **Azure Container Apps**.

> **Not AKS. Not MySQL. No subtree, no sync.** If a document or skill says otherwise it
> is stale — the decisions are `D-09` Postgres, `D-10` Container Apps, `D-17` no sync.

Design: `docs/target-state/` — 12 documents, **59 decisions recorded (`D-01`–`D-59`), zero
open questions.** `D-60` and `D-61` were taken at `W-59` and are not written down yet. Start at `docs/target-state/README.md`.

> **`W-06` Flyway is on `main` and the tenancy chain is complete.** This file said
> otherwise from 2026-09-17 to 2026-09-21; it was wrong, and it steered work with a
> phantom blocker. `a0cdb2f` was reverted by `ae761ed`, but the whole migration module
> came back inside `365a319` — a commit whose message says *"Documentation only. No code
> changed."* **How a documentation-only approval carried thirteen code files past the
> merge gate is #139, and it is a gate defect, not a `W-06` defect.** `W-06` → `W-07`
> (`c1cb5ee`) → `W-08` (`f99e712`) are all merged.

### The three threads

1. **The platform repository and a runnable stack — done.** `W-01` gave seven Maven
   modules with the `hrms` ↔ `payroll` boundary enforced by the build. `W-02` gave nine
   containers from one command — `docker compose -f infra/docker/compose.yml up -d`,
   all healthy in 114 seconds. `app` connects as `app_user` and is refused DDL.
   `W-05` made the database posture canonical: `infra/postgres/` holds the three SQL
   scripts and `provision.sh` that local Docker, Testcontainers and (at `W-50`) Azure
   all run, four schemas owned by `migration_user`, four roles none of which is
   superuser or `BYPASSRLS`, and `DatabasePrivilegesIT` asserting the matrix in both
   directions.
2. **Multi-tenancy — the mechanism is in. `W-06` → `W-07` → `W-08` are all merged.**
   Flyway runs four locations; `core.tenant` and `core.user_tenant` exist with
   row-level security; a request carries its tenant from the JWT through
   `TenantContextFilter` into the database session, so RLS has something to match on
   (`code/backend/shared/src/main/java/com/infinevo/shared/tenant/`). **What is in is the
   mechanism, not the coverage** — no business table is under it yet. Payroll is
   org-scoped on 63 of 97 entities; HRMS on **none at all** (0 of 39, `BUG-002`).
   Target stays `tenant_id` on every table outside `reference`, enforced by Postgres
   row-level security (`D-09`). Four follow-ups came out of the chain and are open:
   #136 #137 #138 #139.
3. **Azure — opened.** `W-49` containerisation **merged 2026-09-17 (#116)**: three
   production images — backend carrying both `app.jar` and `worker.jar` selected by
   `INFINEVO_ROLE` (`D-48`), unprivileged nginx on 8080 (`D-49`), and Keycloak with no
   realm baked in. All non-root, no secrets, 154 / 24 / 225 MB, built and gated by CI
   which pushes nothing. **`W-50` and `W-51` followed and are merged** — the Bicep,
   the network perimeter and the identities all exist as code. Nothing has been deployed
   (#124). **`W-54` deployment pipeline and `W-56` secrets are also merged** —
   `deploy.yml` promotes the image CI built and runs the migration job; neither has ever
   executed against Azure. `W-59` scanning closed the two things `W-49` left behind.

### Code is ported, never synced

The four frozen applications are snapshots in `legacy/`, taken 2026-09-13. **Production
fixes made after that date do not arrive automatically** (`D-17`). Payroll was actively
developed to the day of the freeze, so divergence starts now — keep a list of post-freeze
production fixes or they are lost at cutover.

---

## The queue — assigned by the founder, 2026-09-24

**Founder decision, 2026-09-24: the founder writes the spec and assigns it in the tracker.**
There is no self-claiming on GitHub and no spec-approval stop. Each developer works one
ticket at a time on their own `dev-<name>` branch.

| Issue | Ticket | Size | Skill | Why it is at the head |
|---|---|---|---|---|
| **none yet** | `W-22.2` audit retention | S | BE | **Must be raised.** Nothing deletes an audit row and `W-22.1` shipped without it. Spec and seven-year window are in `W-22-1-audit-trail.md` §13 |
| **#44** | `W-33.2` Tax calculator — old regime with section deductions | XL | BE | **Newly unblocked.** `W-09` shipped the 15 `reference` tables it reads. Carries three conditions from W-09's review (see `55a5a83`): C-1 Chapter VI-A has no `financial_year`, C-2 `home_loan_rule_master` has no regime column, C-3 loss carry-forward defaults FALSE |
| **#146** | `W-09` follow-up — senior-citizen tax slabs are not seeded | S | DATA | `W-09` seeded only `age_category = 'GENERAL'`. Under the old regime a senior gets ₹2.5L exemption instead of ₹3L, and a super-senior instead of ₹5L — both over-deducted. `W-33` cannot fix it without a new migration |
| #139 | `W-06` code reached `main` inside a documentation-only commit | S | INFRA | A gate defect, not a code defect. Belongs with #101 and #104 — the same merge gate, the same failure shape |
| #138 | Migrate job reports success while applying nothing | S | INFRA | `compose up migrate` without `--build` finds zero scripts and exits 0 |
| #124 | `W-50`/`W-51` follow-up — prove the unverified checks against a real dev environment | M | INFRA | Everything Azure is verified as code only. Nothing has been deployed |
| #101 | Merge-gate hardening — 3 defects from `W-03` | S | INFRA | Small, unblocks nothing but hardens `/merge` |
| #104 | Three gate paths never executed; harness not in CI | S | INFRA | Same |
| #86 | `W-66` Marketing website | L | FE | Independent of the chain |

Newly claimable after `W-14.1` and `W-13.2`: `W-13.3` search, `W-14.2` reporting line,
`W-17` holiday calendar, `W-12.1` subscription, `W-19` pay input ledger, `W-20.1`
notifications, `W-21` document store, `W-23.1` export.

> **`W-09` closed #10, #136, #137 and #117 together.** The three fixes rode with it because nothing in `W-09` could be proved without them: until #136 nothing ran a shipped migration through Flyway, until #137 a two-table script could ship an unprotected table, and until #117 every integration test skipped under a green build. The backend suite went from 46 passing with 34 skipping to **100 passing with none skipped**.

`W-49` (#69) inherited the `images` job from `W-03` and replaced its dev Dockerfile
targets with the production ones — **done, merged 2026-09-17**. The job now enables the
containerd image store (`D-47`), builds three production and two dev images, runs a
three-part secret scan and asserts size thresholds. **`W-59` (#79) is merged** (`ebb1d14`) and
landed as its own `security.yml`, closing both inherited conditions.

---

## What the gates found in themselves

`W-03` built the pipeline; building it surfaced defects in the gates that were supposed
to be checking the work. Recorded here because the pattern matters more than the items:
**every one was found by verify or review, none by the person who wrote it.**

| # | Open | What |
|---|---|---|
| #101 | yes | Gate 10's bootstrap fallback is dead code now `ci.yml` is on `main`; gate 10 checks the pushed PR head while gates 5-9 check the local tree; `guard-merge` diffs the current `HEAD` rather than the ref being pushed |
| #104 | yes | The `legacy/` gate has never been proved, `images` has never been observed red, and the 62-case gate-5 harness is invoked by nothing |
| #100 | closed | Gate 5 had no route for a `docs/` file that is not a ticket spec — and the first fix had four working bypasses, each reproduced before merge |
| #139 | yes | A commit whose message reads "Documentation only. No code changed." carried the entire thirteen-file migration module onto `main`. Found by `/review` of `W-07`, two days later, by accident |

The four bypasses in #100 are worth knowing about, because they are how a gate stops
refusing: an approval that bound paths but not content; a marker hidden in a fenced code
block, which made the skill's own template a passing approval file; a branch named
`w-04-tenant` taking the permissive route on one lowercase letter; and the same hiding
trick in markdown's other code syntax. Gate 5 now binds content by blob sha, requires the
approval to be **added** by the pull request, and gates 2, 3 and 5 share one ticket
matcher so no seam opens between them.

---

## Frozen — `legacy/`

All four applications are frozen as of 2026-09-13 and live in `legacy/`. Read them,
port logic out of them, cite their `file:line`. **Never edit them** — `guard-edit`
blocks it, and a change there is not deployed anywhere.

| Folder | Branch taken | Commit |
|---|---|---|
| `legacy/HRMS_Backend` | `main` | `d984c64` · 2026-06-16 |
| `legacy/HRMS_Frontend` | `main` | `c72116c` · 2025-12-17 |
| `legacy/Payroll-Bend-SBoot` | **`taxation`** | `39b37d6` · 2026-09-09 |
| `legacy/Payroll-Fend-react` | **`employee`** | `053ca62` · 2026-09-10 |

**The two Payroll apps are not on `main`.** `taxation` and `employee` are the live
branches; their `main` is 9 and 13 months behind. The snapshots are of the live branches.

How they work: `legacy/docs/` — `ARCHITECTURE.md`, `DB_SCHEMA.md`, `FEATURE_MAP.md`,
`GAP_INVENTORY.md`.

---

## Incidents — the running system

**These are operational, not target-state work.** Do not wait for this programme.

| # | Issue | Action |
|---|---|---|
| 1 | Keycloak administrative credentials committed with a trivial password — `legacy/Payroll-Bend-SBoot/src/main/resources/application.properties:16-21` | **Rotate now.** Assume the value is compromised; check the realm for unexpected users and clients |
| 2 | `POST /public/get-employee-leaves` returns employee leave data with **no authentication** — `legacy/HRMS_Backend/.../IntegrateWithPayroll.java:29,64` | Check whether it is reachable from the internet |
| 3 | Signed payslip token written to the logs | Stop logging it |

Evidence: `.claude/outputs/2026-09-11-security-finding-public-endpoint.md`.
The target state removes all three (`D-22`, `D-23`, `W-57`).

---

## Open questions

**None.** The design closed on 2026-09-13 — `docs/target-state/07-decisions.md` §2.

Three former questions became migration decisions rather than design blockers, and are
settled at `W-67` before any row moves: which timesheet system survives, which leave
entities are authoritative, and whether the HRMS→Payroll leave integration carries over.

---

## Known constraints

| | |
|---|---|
| **No branch protection** | GitHub refuses it on private repositories on the Free plan (`D-43`). `main` is convention, not enforcement, until the plan changes |
| **Pipeline is advisory** | `W-03` merged 2026-09-14. Four jobs on every branch push — **not on `pull_request`**, because the develop loop has no pull requests (`de14751`). `D-43` means CI cannot be a *required* check; `check-done.mjs` reads the run conclusion for the exact `HEAD` commit and is the gate that enforces it |
| **The two-tenant seed is now `W-09`'s** | `W-02` shipped the loader and `W-07` created `core.tenant`, but nothing seeds two tenants. Seed one tenant holding everything and entitlement bugs stay invisible until a customer buys one module |
| **Nobody has run the stack but me** | `W-02` done-when item 11 is unticked. Have a developer run `up -d` and `smoke.sh` |
| **Test foundation is in, coverage is not** | `W-04` merged 2026-09-15. `AbstractIntegrationTest` runs a real Postgres 16 as non-owner `app_user`; 24 tests, all in `shared`. Three things to know: integration tests were **skipped silently** on any machine running Docker Engine 25 or newer until `W-09` fixed it — docker-java asked for API 1.32, the engine answered "minimum 1.40" with a 400, and Testcontainers read that as "no Docker here", so 34 tests skipped under a green build (#117, `code/backend/pom.xml` `docker.api.version`). They still skip silently when Docker is genuinely absent; `W-05` gave Failsafe its first real match, `DatabasePrivilegesIT` (10 tests, green in CI); `app_user` was created by the initializer, not the bootstrap script — **`W-05` switched it**, so the initializer now runs the canonical `infra/postgres/` scripts |
| **Toolchain** | Java 21, Maven 3.9.11 (`C:/Tools/apache-maven-3.9.11`), Node 24. `D-38`–`D-42` |

---

## Related

`docs/target-state/README.md` · `CONTRIBUTING.md` · `README.md` ·
`.claude/outputs/` for the investigations the design rests on
