-- Migration: V319__approval_escalation_email_tenant_logo.sql
-- Description: Replace the hardcoded Infinevo HCM header in APPROVAL_ESCALATION_WARNING and
-- APPROVAL_ESCALATED EMAIL templates with the tenant's own logo (or tenant name fallback).
-- ${...} is safe here: Flyway placeholder replacement is off.

CREATE OR REPLACE FUNCTION core.seed_notification_templates(p_tenant_id UUID)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    INSERT INTO core.notification_template AS nt (tenant_id, event, channel, subject, body, effective_from)
    SELECT p_tenant_id, d.event, d.channel, d.subject, d.body, DATE '2026-01-01'
    FROM (VALUES
        ('POI_REMINDER', 'IN_APP', NULL, 'Submit your proof of investment for ${financial_year} by ${due_date}.'),
        ('POI_REMINDER', 'EMAIL', 'Reminder: submit your proof of investment', '<p>Hello ${employee_name},</p><p>Please submit your proof of investment for ${financial_year} by ${due_date}.</p>'),
        ('POI_SUBMITTED', 'IN_APP', NULL, '${employee_name} submitted proof of investment for ${financial_year}.'),
        ('POI_SUBMITTED', 'EMAIL', 'Proof of investment submitted', '<p>${employee_name} submitted proof of investment for ${financial_year}.</p>'),
        ('IT_DECLARATION_REMINDER', 'IN_APP', NULL, 'Complete your income tax declaration for ${financial_year} by ${due_date}.'),
        ('IT_DECLARATION_REMINDER', 'EMAIL', 'Reminder: complete your income tax declaration', '<p>Hello ${employee_name},</p><p>Please complete your income tax declaration for ${financial_year} by ${due_date}.</p>'),
        ('IT_DECLARATION_LOCK', 'IN_APP', NULL, 'Income tax declarations for ${financial_year} are now locked.'),
        ('IT_DECLARATION_LOCK', 'EMAIL', 'Income tax declarations are locked', '<p>Hello ${employee_name},</p><p>Income tax declarations for ${financial_year} are now locked.</p>'),
        ('IT_DECLARATION_RELEASE', 'IN_APP', NULL, 'Income tax declarations for ${financial_year} are open until ${due_date}.'),
        ('IT_DECLARATION_RELEASE', 'EMAIL', 'Income tax declarations are open', '<p>Hello ${employee_name},</p><p>Income tax declarations for ${financial_year} are open until ${due_date}.</p>'),
        ('PAYSLIP_READY', 'IN_APP', NULL, 'Your payslip for ${period} is ready.'),
        ('PAYSLIP_READY', 'EMAIL', 'Your payslip for ${period} is ready', '<p>Hello ${employee_name},</p><p>Your payslip for ${period} is ready. <a href="${link}">Download it</a>. The link works for seven days.</p>'),
        ('USER_INVITATION', 'IN_APP', NULL, 'You have been invited to ${tenant_name}.'),
        ('USER_INVITATION', 'EMAIL', 'You are invited to ${tenant_name} on Infinevo', '<p>You have been invited to join ${tenant_name} on Infinevo.</p><p><a href="${link}">Accept the invitation</a></p>'),
        ('EMPLOYEE_INVITATION', 'IN_APP', NULL, 'You have been invited to the ${tenant_name} employee portal.'),
        ('EMPLOYEE_INVITATION', 'EMAIL', 'Your ${tenant_name} employee portal', '<p>Hello ${employee_name},</p><p>You have been invited to the ${tenant_name} employee portal.</p><p><a href="${link}">Accept the invitation</a></p>'),
        ('CREDENTIALS', 'IN_APP', NULL, 'Your account for ${tenant_name} is ready.'),
        ('CREDENTIALS', 'EMAIL', 'Your Infinevo account for ${tenant_name}', '<p>Your account for ${tenant_name} is ready.</p><p><a href="${link}">Sign in</a></p>'),
        ('LEAVE_APPLIED', 'IN_APP', NULL, '${employee_name} applied for ${leave_type} from ${from_date} to ${to_date}.'),
        ('LEAVE_APPLIED', 'EMAIL', '${employee_name} applied for leave', '<p>${employee_name} applied for ${leave_type} from ${from_date} to ${to_date}.</p>'),
        ('LEAVE_APPROVED', 'IN_APP', NULL, 'Your ${leave_type} from ${from_date} to ${to_date} was approved.'),
        ('LEAVE_APPROVED', 'EMAIL', 'Your leave was approved', '<p>Hello ${employee_name},</p><p>Your ${leave_type} from ${from_date} to ${to_date} was approved.</p>'),
        ('LEAVE_REJECTED', 'IN_APP', NULL, 'Your ${leave_type} from ${from_date} to ${to_date} was not approved.'),
        ('LEAVE_REJECTED', 'EMAIL', 'Your leave was not approved', '<p>Hello ${employee_name},</p><p>Your ${leave_type} from ${from_date} to ${to_date} was not approved.</p>'),
        ('LEAVE_CANCELLED', 'IN_APP', NULL, 'The ${leave_type} from ${from_date} to ${to_date} was cancelled.'),
        ('LEAVE_CANCELLED', 'EMAIL', 'Leave cancelled', '<p>Hello ${employee_name},</p><p>The ${leave_type} from ${from_date} to ${to_date} was cancelled.</p>'),
        ('APPROVAL_PENDING', 'IN_APP', NULL, '${requester_name} is waiting for your approval: ${request_title}.'),
        ('APPROVAL_PENDING', 'EMAIL', 'An approval is waiting for you', '<p>Hello ${employee_name},</p><p>${requester_name} is waiting for your approval: ${request_title}.</p>'),
        ('APPROVAL_DECIDED', 'IN_APP', NULL, 'Your request ${request_title} was ${decision}.'),
        ('APPROVAL_DECIDED', 'EMAIL', 'Your request was ${decision}', '<p>Hello ${employee_name},</p><p>Your request ${request_title} was ${decision}.</p>'),
        ('TIMESHEET_REMINDER', 'IN_APP', NULL, 'Your timesheet for the week of ${week_start} is due.'),
        ('TIMESHEET_REMINDER', 'EMAIL', 'Reminder: submit your timesheet', '<p>Hello ${employee_name},</p><p>Your timesheet for the week of ${week_start} is due.</p>'),
        ('SCHEDULED_REPORT', 'IN_APP', NULL, 'Your scheduled report ${report_name} is ready until ${expires_at}.'),
        ('SCHEDULED_REPORT', 'EMAIL', 'Your scheduled report ${report_name} is ready', '<p>Your scheduled report <strong>${report_name}</strong> is ready.</p><p><a href="${link}">Download the report</a>. The link works until ${expires_at}.</p>'),
        ('TIMESHEET_ESCALATION', 'IN_APP', NULL, 'Timesheets for the week of ${week_start} are still missing: ${late_employees}.'),
        ('TIMESHEET_ESCALATION', 'EMAIL', 'Timesheets still missing for the week of ${week_start}', '<p>Hello ${employee_name},</p><p>These people in your team have not submitted their timesheet for the week of ${week_start}: ${late_employees}.</p>'),
        ('EXIT_CLEARED', 'IN_APP', NULL, 'Exit clearance for ${leaver_name} is complete. Last working day ${last_working_day}.'),
        ('EXIT_CLEARED', 'EMAIL', 'Exit clearance complete for ${leaver_name}', '<p>Hello ${employee_name},</p><p>Every clearance item for ${leaver_name} is done or waived. Their last working day is ${last_working_day}.</p>'),
        ('LETTER_ISSUED', 'IN_APP', NULL, 'Your ${letter_name} is ready in your documents.'),
        ('LETTER_ISSUED', 'EMAIL', 'Your ${letter_name} from ${tenant_name}', '<p>Hello ${employee_name},</p><p>${tenant_name} has issued your ${letter_name}. <a href="${link}">Download it</a>. The link works until ${expires_at}. A copy is kept in your documents.</p>'),
        ('APPROVAL_ESCALATION_WARNING', 'IN_APP', NULL, 'Reminder: ${requester_name}''s ${leave_type} (${from_date} to ${to_date}) will escalate to ${next_approver_name} in 24 hours. Please approve or reject before then.'),
        ('APPROVAL_ESCALATION_WARNING', 'EMAIL', 'Action Required: Leave request from ${requester_name} escalates in 24 hours', '<div style="background:#f8fafc;padding:24px 12px;font-family:Arial,Helvetica,sans-serif;color:#1f2937;font-size:14px;line-height:1.5"><div style="max-width:560px;margin:0 auto;background:#ffffff;border:1px solid #e5e7eb;border-radius:10px;padding:24px"><div style="margin:0 0 18px 0">{{#if tenant_logo_url}}<img src="${tenant_logo_url}" alt="${tenant_name}" style="max-height:44px;max-width:200px;display:block;border:0" />{{else}}<span style="font-size:18px;font-weight:700;color:#1e3a8a">${tenant_name}</span>{{/if}}</div><p style="margin:0 0 12px 0">Hello <b>${employee_name}</b>,</p><p style="margin:0 0 16px 0"><b>${requester_name}</b> has submitted a leave request that is still waiting for your approval:</p><table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="width:100%;border-collapse:collapse;border:1px solid #e5e7eb;margin:0 0 18px 0"><tr><td style="padding:10px 12px;border-bottom:1px solid #e5e7eb;width:32%;font-weight:600;color:#374151;background:#f9fafb">Employee</td><td style="padding:10px 12px;border-bottom:1px solid #e5e7eb;color:#111827">${requester_name}</td></tr><tr><td style="padding:10px 12px;border-bottom:1px solid #e5e7eb;font-weight:600;color:#374151;background:#f9fafb">Leave Type</td><td style="padding:10px 12px;border-bottom:1px solid #e5e7eb;color:#111827">${leave_type}</td></tr><tr><td style="padding:10px 12px;border-bottom:1px solid #e5e7eb;font-weight:600;color:#374151;background:#f9fafb">Dates</td><td style="padding:10px 12px;border-bottom:1px solid #e5e7eb;color:#111827">${from_date} to ${to_date} (${days_count})</td></tr><tr><td style="padding:10px 12px;font-weight:600;color:#374151;background:#f9fafb">Reason</td><td style="padding:10px 12px;color:#111827">${reason}</td></tr></table><div style="background:#fffbeb;border:1px solid #fde68a;border-left:4px solid #f59e0b;border-radius:6px;padding:12px 14px;margin:0 0 20px 0;color:#92400e"><div style="font-weight:700;margin:0 0 4px 0">24-Hour Escalation Notice:</div><div>This leave request will automatically escalate to <b>${next_approver_name}</b> after 24 hours. Please take action before escalation by approving or rejecting below.</div></div><div style="text-align:center;margin:0 0 16px 0"><a href="${approve_url}" style="display:inline-block;background:#16a34a;color:#ffffff;padding:10px 20px;border-radius:6px;text-decoration:none;font-weight:600;margin:0 6px 6px 6px">Approve Leave</a><a href="${reject_url}" style="display:inline-block;background:#dc2626;color:#ffffff;padding:10px 20px;border-radius:6px;text-decoration:none;font-weight:600;margin:0 6px 6px 6px">Reject Leave</a></div><p style="text-align:center;margin:0;font-size:12px;color:#64748b">Or open in portal: <a href="${portal_url}" style="color:#2563eb;text-decoration:underline">View Approval Inbox</a> &bull; Single-use secure links</p></div></div>'),
        ('APPROVAL_ESCALATED', 'IN_APP', NULL, 'Escalated to you: ${requester_name}''s ${leave_type} (${from_date} to ${to_date}) from ${previous_approver_name}.'),
        ('APPROVAL_ESCALATED', 'EMAIL', 'Escalated to you: Leave request from ${requester_name}', '<div style="background:#f8fafc;padding:24px 12px;font-family:Arial,Helvetica,sans-serif;color:#1f2937;font-size:14px;line-height:1.5"><div style="max-width:560px;margin:0 auto;background:#ffffff;border:1px solid #e5e7eb;border-radius:10px;padding:24px"><div style="margin:0 0 18px 0">{{#if tenant_logo_url}}<img src="${tenant_logo_url}" alt="${tenant_name}" style="max-height:44px;max-width:200px;display:block;border:0" />{{else}}<span style="font-size:18px;font-weight:700;color:#1e3a8a">${tenant_name}</span>{{/if}}</div><p style="margin:0 0 12px 0">Hello <b>${employee_name}</b>,</p><p style="margin:0 0 16px 0">A leave request from <b>${requester_name}</b> was not actioned by ${previous_approver_name} within the deadline and has escalated to you:</p><table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="width:100%;border-collapse:collapse;border:1px solid #e5e7eb;margin:0 0 20px 0"><tr><td style="padding:10px 12px;border-bottom:1px solid #e5e7eb;width:32%;font-weight:600;color:#374151;background:#f9fafb">Employee</td><td style="padding:10px 12px;border-bottom:1px solid #e5e7eb;color:#111827">${requester_name}</td></tr><tr><td style="padding:10px 12px;border-bottom:1px solid #e5e7eb;font-weight:600;color:#374151;background:#f9fafb">Leave Type</td><td style="padding:10px 12px;border-bottom:1px solid #e5e7eb;color:#111827">${leave_type}</td></tr><tr><td style="padding:10px 12px;border-bottom:1px solid #e5e7eb;font-weight:600;color:#374151;background:#f9fafb">Dates</td><td style="padding:10px 12px;border-bottom:1px solid #e5e7eb;color:#111827">${from_date} to ${to_date} (${days_count})</td></tr><tr><td style="padding:10px 12px;font-weight:600;color:#374151;background:#f9fafb">Reason</td><td style="padding:10px 12px;color:#111827">${reason}</td></tr></table><div style="text-align:center;margin:0"><a href="${portal_url}" style="display:inline-block;background:#2563eb;color:#ffffff;padding:10px 20px;border-radius:6px;text-decoration:none;font-weight:600">Review in Approval Inbox</a></div></div></div>')
    ) AS d (event, channel, subject, body)
    ON CONFLICT (tenant_id, event, channel, locale, effective_from) DO UPDATE
    SET subject = EXCLUDED.subject,
        body = EXCLUDED.body,
        updated_at = CURRENT_TIMESTAMP
    WHERE nt.updated_by = 'system'
      AND nt.event IN ('APPROVAL_ESCALATION_WARNING', 'APPROVAL_ESCALATED')
      AND nt.channel = 'EMAIL';
END;
$$;

-- Existing tenants: refresh system-default email templates for escalation warning & escalation
SELECT core.seed_notification_templates(t.tenant_id) FROM core.tenant t;
