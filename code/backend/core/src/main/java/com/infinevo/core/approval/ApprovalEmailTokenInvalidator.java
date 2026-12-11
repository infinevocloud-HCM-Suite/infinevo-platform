package com.infinevo.core.approval;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Invalidates any pending email action tokens for a step once the step is decided, escalated,
 * reassigned, or withdrawn. Kept separate from {@link ApprovalEmailActionService} to avoid a bean cycle
 * with {@link ApprovalService}.
 */
@Component
public class ApprovalEmailTokenInvalidator {

    private final ApprovalEmailActionTokenRepository tokenRepository;

    public ApprovalEmailTokenInvalidator(ApprovalEmailActionTokenRepository tokenRepository) {
        this.tokenRepository = Objects.requireNonNull(tokenRepository, "tokenRepository must not be null");
    }

    public void invalidateForStep(UUID tenantId, UUID stepId) {
        if (tenantId != null && stepId != null) {
            tokenRepository.invalidateOpenTokensForStep(tenantId, stepId, Instant.now());
        }
    }
}
