package com.infinevo.core.ai;

import com.infinevo.shared.tenant.TenantContext;
import java.util.Objects;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Implementation of {@link AiFeedbackService} (W-114.25).
 *
 * <p>The message is loaded by id and tenant, then its session by id, tenant and user, as {@link AiSessionServiceImpl}
 * loads every chat - so another user's message in the same tenant is "not found" and nothing is written. The switch
 * and the monthly cap are not asked: a rating calls no model (spec rule 5).
 */
@Service
public class AiFeedbackServiceImpl implements AiFeedbackService {

    private final AiMessageRepository messages;
    private final AiSessionRepository sessions;
    private final AiMessageFeedbackRepository feedback;

    public AiFeedbackServiceImpl(
            AiMessageRepository messages, AiSessionRepository sessions, AiMessageFeedbackRepository feedback) {
        this.messages = Objects.requireNonNull(messages, "messages must not be null");
        this.sessions = Objects.requireNonNull(sessions, "sessions must not be null");
        this.feedback = Objects.requireNonNull(feedback, "feedback must not be null");
    }

    @Override
    @Transactional
    public AiMessageResponse.Feedback set(UUID messageId, AiFeedbackRating rating, AiFeedbackReason reason) {
        if (rating == null) {
            throw new IllegalArgumentException("rating must be UP or DOWN");
        }
        if (reason != null && rating != AiFeedbackRating.DOWN) {
            throw new IllegalArgumentException("reasonCode is allowed only with rating DOWN");
        }
        UUID tenantId = TenantContext.require();
        UUID userId = requireUser();
        AiMessage message = requireMyAnswer(messageId, tenantId, userId);
        feedback.upsert(tenantId, message.getId(), userId, rating.name(), reason == null ? null : reason.name());
        return new AiMessageResponse.Feedback(rating, reason);
    }

    @Override
    @Transactional
    public void remove(UUID messageId) {
        UUID tenantId = TenantContext.require();
        UUID userId = requireUser();
        AiMessage message = requireMyAnswer(messageId, tenantId, userId);
        feedback.deleteByTenantIdAndMessageId(tenantId, message.getId());
    }

    private AiMessage requireMyAnswer(UUID messageId, UUID tenantId, UUID userId) {
        if (messageId == null) {
            throw new IllegalArgumentException("message id must be provided");
        }
        return messages.findByIdAndTenantId(messageId, tenantId)
                .filter(m -> m.getRole() == AiMessageRole.ASSISTANT)
                .filter(m -> sessions.findByIdAndTenantIdAndUserId(m.getSessionId(), tenantId, userId)
                        .isPresent())
                .orElseThrow(() -> new AiMessageNotFoundException(messageId));
    }

    /** {@code @RequiresAction} has already refused a caller with no user; this is the same refusal, kept closed. */
    private static UUID requireUser() {
        return AiCaller.currentUserId()
                .orElseThrow(() -> new AccessDeniedException("No signed-in user with a UUID subject"));
    }
}
