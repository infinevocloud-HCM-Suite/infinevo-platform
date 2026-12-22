package com.infinevo.core.notification;

import java.util.Set;

/**
 * Every event that can notify someone (W-20.1, contracts section 5 row 15) — closed, deliberately.
 *
 * <p>The Payroll half is the email-provider template map the frozen system actually sends from
 * ({@code legacy/Payroll-Bend-SBoot/src/main/resources/application.properties:52-65}); the rest are the
 * events this platform's own tickets raise. A new event is a code change and a migration: it needs a
 * default template seeded for every tenant, and {@code core.notification_template} carries a
 * {@code CHECK} over this list ({@code V038}).
 *
 * <p>Each event names the placeholders its caller supplies. A template may use only those — checked
 * against the seeded defaults by {@code NotificationEventTest}, and at render time by
 * {@link TemplateRenderer}, which fails on a placeholder with no value rather than sending
 * {@code ${name}} to a person.
 */
public enum NotificationEvent {
    POI_REMINDER("employee_name", "financial_year", "due_date"),
    POI_SUBMITTED("employee_name", "financial_year"),
    IT_DECLARATION_REMINDER("employee_name", "financial_year", "due_date"),
    IT_DECLARATION_LOCK("employee_name", "financial_year"),
    IT_DECLARATION_RELEASE("employee_name", "financial_year", "due_date"),
    /** Legacy {@code salary.slip} — the one payroll email the frozen system sends ({@code PayRunServiceImpl.java:975}). */
    PAYSLIP_READY("employee_name", "period", "link"),
    /** {@code W-24.2}. The recipient is not an employee yet, so the caller passes {@code recipient_email}. */
    USER_INVITATION("tenant_name", "link"),
    EMPLOYEE_INVITATION("employee_name", "tenant_name", "link"),
    /** One event for both legacy credential mails; the template decides the wording. */
    CREDENTIALS("tenant_name", "link"),
    LEAVE_APPLIED("employee_name", "leave_type", "from_date", "to_date"),
    LEAVE_APPROVED("employee_name", "leave_type", "from_date", "to_date"),
    LEAVE_REJECTED("employee_name", "leave_type", "from_date", "to_date"),
    LEAVE_CANCELLED("employee_name", "leave_type", "from_date", "to_date"),
    APPROVAL_PENDING("employee_name", "requester_name", "request_title"),
    APPROVAL_DECIDED("employee_name", "request_title", "decision"),
    /** Rule-driven by {@code W-20.2}, from HRMS's {@code NotificationSchedular}. */
    TIMESHEET_REMINDER("employee_name", "week_start"),
    /** Sent by the scheduled-report evaluator when a scheduled export run completes (W-23.2). */
    SCHEDULED_REPORT("report_name", "link", "expires_at"),
    /**
     * W-43.1. To a manager: the people in their team who have not submitted a timesheet for a week
     * (legacy {@code NotificationSchedularServiceImpl.java:677}). The audience supplies {@code week_start} and
     * {@code late_employees}; the sweep supplies the name.
     */
    TIMESHEET_ESCALATION("employee_name", "week_start", "late_employees"),
    /**
     * W-103.2. To HR, the tenant admin and the payroll officer, once: every clearance item of a leaver's exit is
     * done or waived. {@code employee_name} is the recipient, {@code leaver_name} the person leaving.
     */
    EXIT_CLEARED("employee_name", "leaver_name", "last_working_day"),
    /**
     * W-124.4. To the employee, when HR sends an issued letter: its name and a download link that expires
     * ({@code expires_at}), never the file itself.
     */
    LETTER_ISSUED("employee_name", "tenant_name", "letter_name", "link", "expires_at"),
    /**
     * Sent to the current approver 24 hours (1 working day) before an overdue approval step escalates,
     * with subject details and single-use Approve/Reject links.
     */
    APPROVAL_ESCALATION_WARNING(
            "tenant_name",
            "tenant_logo_url",
            "employee_name",
            "requester_name",
            "leave_type",
            "from_date",
            "to_date",
            "days_count",
            "reason",
            "next_approver_name",
            "approve_url",
            "reject_url",
            "portal_url"),
    /** Sent to the escalated approver (or admin) when an overdue approval step escalates to them. */
    APPROVAL_ESCALATED(
            "tenant_name",
            "tenant_logo_url",
            "employee_name",
            "requester_name",
            "leave_type",
            "from_date",
            "to_date",
            "days_count",
            "reason",
            "previous_approver_name",
            "portal_url");

    private final Set<String> placeholders;

    NotificationEvent(String... placeholders) {
        this.placeholders = Set.of(placeholders);
    }

    /** The names a template for this event may use as {@code ${name}}. */
    public Set<String> placeholders() {
        return placeholders;
    }
}
