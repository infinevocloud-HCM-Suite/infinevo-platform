package com.infinevo.core.approval;

import java.util.List;
import java.util.UUID;

/**
 * Request body for {@code POST /api/v1/approvals/steps/bulk-decide} (W-120).
 */
public record ApprovalBulkDecideRequest(List<UUID> stepIds, ApprovalDecision decision, String comment) {}
