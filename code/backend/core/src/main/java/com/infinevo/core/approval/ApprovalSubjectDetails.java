package com.infinevo.core.approval;

/**
 * Display details of a subject (e.g. a leave request) shown in escalation warning emails and the
 * email-action confirmation screen.
 */
public record ApprovalSubjectDetails(
        String requesterName,
        String subjectTypeLabel,
        String fromDate,
        String toDate,
        String daysCount,
        String reason) {}
