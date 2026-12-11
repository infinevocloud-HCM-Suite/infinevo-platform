package com.infinevo.core.approval;

import java.util.Optional;
import java.util.UUID;

/**
 * Provides human-readable subject details for an approval flow (e.g. leave type, dates, and reason)
 * without coupling {@code approval} to domain repositories.
 */
public interface ApprovalSubjectDetailsProvider {

    ApprovalFlowType flowType();

    Optional<ApprovalSubjectDetails> details(UUID tenantId, UUID subjectId);
}
