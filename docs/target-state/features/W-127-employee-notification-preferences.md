# Feature: Employee Notification Preferences, Weekly Timesheet Reminder & In-App Bell

| Field | Value |
|---|---|
| **Feature ID** | W-127 |
| **Owner** | krushna |
| **Apps touched** | core backend (`notification`, `portal`, `wfh`), hrms backend (`timesheet`, `leave`), payroll backend (`reimbursement`), migration (`core`), frontend (`shell/AppShell.jsx`, `shell/portal`) |
| **Status** | Ready |
| **Approved by** | Product / Founder, in chat 2026-12-15 |
| **Depends on** | W-20.1, W-20.2, W-43.2, W-123 |
| **Build order** | New (2026-12-15) |
| **Flyway** | `V316` (core) |
| **Size** | M |

## 1. Problem

1. **No per-employee opt-in/opt-out**: `NotificationServiceImpl.compose(...)` sends to both `IN_APP` and `EMAIL` whenever a tenant template is active. Employees cannot disable specific notifications (for example, turning off Timesheet Reminders while keeping Leave Approved/Rejected enabled).
2. **Missing weekly timesheet reminder coverage & default schedule**: `TimesheetLateQueryImpl` currently checks active employees with an active `STARTED` project assignment; it does not cover all active `employee` role holders (when required) nor exclude employees on full-week approved leave, and a default weekly `TIMESHEET_REMINDER` rule is not seeded.
3. **Missing decision notifications for Leave, WFH, and Reimbursement/Claims**:
   - `LEAVE_APPROVED` / `LEAVE_REJECTED` templates exist in `core.notification_template`, but no service currently calls `NotificationService.compose(...)` on leave decision.
   - `WfhApprovalOutcomeHandler` and the Reimbursement/Claim approval handler do not currently emit `APPROVAL_DECIDED` notifications.
4. **No frontend In-App Notification Bell or Preferences tab**: `/api/v1/notifications` exists on the backend, but `AppShell.jsx` has no bell icon/dropdown to display unread in-app notifications, and `/me` (`PortalLayout.jsx`) has no **Notifications** tab for managing preferences.

## 2. Scope

**In scope**
- **7 configurable notification categories** (each with independent **Email** and **In-App** toggles, defaulting to `true` when no row exists):
  1. `TIMESHEET_REMINDER` — Weekly pending timesheet reminder (`TIMESHEET_REMINDER`)
  2. `TIMESHEET_DECISION` — Timesheet approved / rejected (`APPROVAL_DECIDED` for timesheets)
  3. `LEAVE_DECISION` — Leave approved / rejected / cancelled (`LEAVE_APPROVED`, `LEAVE_REJECTED`, `LEAVE_CANCELLED`)
  4. `WFH_DECISION` — Work From Home approved / rejected (`APPROVAL_DECIDED` for WFH)
  5. `CLAIM_DECISION` — Reimbursement / Claim approved / rejected (`APPROVAL_DECIDED` for claims)
  6. `PAYSLIP_READY` — Monthly payslip ready (`PAYSLIP_READY`)
  7. `APPROVAL_PENDING` — New approval request waiting for manager/approver (`APPROVAL_PENDING`, `LEAVE_APPLIED`)
- **Mandatory system notifications** (`CREDENTIALS`, `USER_INVITATION`, `EMPLOYEE_INVITATION`) are never suppressed by user preferences.
- **Database (`V316` core)**: `core.notification_preference` table with RLS, unique `(tenant_id, employee_id, preference_key)`, and default weekly `TIMESHEET_REMINDER` rule seed (Monday 10:00 AM tenant timezone) if missing.
- **Backend Preference Filtering & API**:
  - `NotificationServiceImpl.compose(...)` checks the employee's preference for the resolved `preference_key` before queueing `EMAIL` or `IN_APP`.
  - `GET /api/v1/notifications/preferences` and `PUT /api/v1/notifications/preferences` for the signed-in employee.
- **Backend Triggers**:
  - Weekly `TIMESHEET_REMINDER` audience (`TimesheetLateQueryImpl`) updated for `employee` role coverage (and full-week approved leave exclusion).
  - Hook Leave (`LEAVE_APPROVED` / `LEAVE_REJECTED`), WFH (`APPROVAL_DECIDED`), and Reimbursement/Claim (`APPROVAL_DECIDED`) outcome handlers to `NotificationService.compose(...)`.
- **Frontend**:
  - **Top Header Bell Icon** in `AppShell.jsx` with unread count `Badge`, recent notifications popover/dropdown (`GET /api/v1/notifications`), click-to-mark-read (`POST /api/v1/notifications/{id}/read`), and link to `/me/notifications`.
  - **Notifications Tab** at the end of the `/me` Employee Self-Service bar (`PortalLayout.jsx` + backend `PortalPanelProvider` + `MyNotifications.jsx`) displaying the 7 categories with separate **Email** and **In-App** `Switch` toggles.

**Out of scope**
- Per-user toggles for `IT_DECLARATION_*`, `POI_*`, `LETTER_ISSUED`, `EXIT_CLEARED`, `TIMESHEET_ESCALATION`, or `APPROVAL_ESCALATION_*`.
- SMS / WhatsApp / Push delivery channels.

## 3. Database (`V316__notification_preference.sql`)

```sql
CREATE TABLE core.notification_preference (
    id             UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id      UUID NOT NULL,
    employee_id    UUID NOT NULL,
    preference_key VARCHAR(64) NOT NULL,
    email_enabled  BOOLEAN NOT NULL DEFAULT TRUE,
    in_app_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uk_notification_pref_tenant_emp_key UNIQUE (tenant_id, employee_id, preference_key),
    CONSTRAINT fk_notification_pref_employee FOREIGN KEY (tenant_id, employee_id)
        REFERENCES core.employee (tenant_id, id) ON DELETE CASCADE
);
```
- Enable RLS (`tenant_id = current_setting('app.current_tenant', true)::uuid`) matching `core.notification`.
- Seed default `WEEKLY` `TIMESHEET_REMINDER` rule (Monday `10:00`) per tenant if not already present.

## 4. Backend Changes

| Layer | File | Change |
|---|---|---|
| Core Notification | `NotificationPreference.java`, `NotificationPreferenceRepository.java` | Entity & repo for `core.notification_preference` |
| Core Notification | `NotificationPreferenceService.java` / `Impl` | Resolve `preference_key` from `NotificationEvent` + category; CRUD for current employee |
| Core Notification | `NotificationServiceImpl.java` | Check `email_enabled` / `in_app_enabled` before composing `EMAIL` / `IN_APP` |
| Core Notification | `NotificationController.java` | Add `GET /api/v1/notifications/preferences` and `PUT /api/v1/notifications/preferences` |
| Core Portal | `NotificationsPanelProvider.java` | Register `notifications` panel at the end of `/me` portal tabs |
| Core WFH | `WfhApprovalOutcomeHandler.java` | Call `NotificationService.compose(APPROVAL_DECIDED, ...)` mapped to `WFH_DECISION` |
| HRMS Leave | Leave approval outcome handler | Call `NotificationService.compose(LEAVE_APPROVED / LEAVE_REJECTED, ...)` |
| HRMS Timesheet | `TimesheetLateQueryImpl.java` | Check `employee` role and exclude employees on full-week approved leave |
| Payroll Claims | Claim/Reimbursement approval outcome handler | Call `NotificationService.compose(APPROVAL_DECIDED, ...)` mapped to `CLAIM_DECISION` |

## 5. Frontend Changes

| File | Change |
|---|---|
| `code/frontend/src/shell/notificationService.js` | API client for `GET /api/v1/notifications`, `POST /api/v1/notifications/{id}/read`, `GET / PUT /api/v1/notifications/preferences` |
| `code/frontend/src/shell/AppShell.jsx` | Top header Notification Bell (`BellOutlined`) with unread `Badge`, dropdown list, mark-as-read, and link to `/me/notifications` |
| `code/frontend/src/shell/portal/PortalLayout.jsx` | Register `notifications` icon & `MyNotifications` component |
| `code/frontend/src/shell/portal/panels/MyNotifications.jsx` | Preferences card with 7 rows and individual Email & In-App `Switch` toggles |

## 6. Verification

- **Backend (`./mvnw test`)**:
  - `NotificationServiceImpl` skips disabled channels and always sends mandatory system events.
  - `NotificationController` `GET`/`PUT` preferences tests + tenant isolation.
  - `TimesheetLateQueryImpl` role & leave-exclusion tests.
  - Leave, WFH, and Claim approval notification composition tests.
- **Frontend (`npm test`, `npm run lint`, `npm run build`)**:
  - `MyNotifications.test.jsx` verifies all 7 toggles render and save individually.
  - `AppShell` bell badge, dropdown, and mark-as-read interaction tests.
