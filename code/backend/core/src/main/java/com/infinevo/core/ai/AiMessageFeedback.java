package com.infinevo.core.ai;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * The rating of one helper answer (W-114.25) - {@code core.ai_message_feedback} (V232). One row per message; deleted
 * with its message by the database ({@code ON DELETE CASCADE}). Read through JPA; written only by
 * {@link AiMessageFeedbackRepository#upsert}, one statement, so two clicks at once still leave one row.
 */
@Entity
@Table(
        name = "ai_message_feedback",
        schema = "core",
        indexes = {
            @Index(name = "uk_ai_message_feedback_tenant_message", columnList = "tenant_id, message_id", unique = true),
            @Index(name = "idx_ai_message_feedback_message", columnList = "message_id")
        })
public class AiMessageFeedback {

    @Id
    @Column(name = "id", nullable = false, updatable = false, insertable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false, insertable = false)
    private UUID tenantId;

    @Column(name = "message_id", nullable = false, updatable = false, insertable = false)
    private UUID messageId;

    @Column(name = "user_id", nullable = false, updatable = false, insertable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "rating", nullable = false, updatable = false, insertable = false, length = 8)
    private AiFeedbackRating rating;

    @Enumerated(EnumType.STRING)
    @Column(name = "reason_code", updatable = false, insertable = false, length = 24)
    private AiFeedbackReason reasonCode;

    @Column(name = "created_at", nullable = false, updatable = false, insertable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false, updatable = false, insertable = false)
    private Instant updatedAt;

    protected AiMessageFeedback() {}

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public UUID getMessageId() {
        return messageId;
    }

    public UUID getUserId() {
        return userId;
    }

    public AiFeedbackRating getRating() {
        return rating;
    }

    public AiFeedbackReason getReasonCode() {
        return reasonCode;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
