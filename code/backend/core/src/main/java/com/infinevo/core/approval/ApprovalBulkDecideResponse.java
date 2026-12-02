package com.infinevo.core.approval;

/**
 * Response body for {@code POST /api/v1/approvals/steps/bulk-decide} (W-120).
 */
public record ApprovalBulkDecideResponse(int decidedCount, ApprovalDecision decision) {}
