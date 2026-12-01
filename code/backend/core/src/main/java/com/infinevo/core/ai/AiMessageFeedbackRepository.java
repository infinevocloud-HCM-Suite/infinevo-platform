package com.infinevo.core.ai;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/**
 * Repository for {@link AiMessageFeedback} (W-114.25). Callers prove the message is an answer in one of the caller's
 * own chats first; row-level security on {@code core.ai_message_feedback} limits every statement to the bound tenant
 * besides.
 */
@Repository
public interface AiMessageFeedbackRepository extends JpaRepository<AiMessageFeedback, UUID> {

    Optional<AiMessageFeedback> findByTenantIdAndMessageId(UUID tenantId, UUID messageId);

    List<AiMessageFeedback> findByTenantIdAndMessageIdIn(UUID tenantId, Collection<UUID> messageIds);

    @Modifying
    @Query("DELETE FROM AiMessageFeedback f WHERE f.tenantId = :tenantId AND f.messageId = :messageId")
    int deleteByTenantIdAndMessageId(@Param("tenantId") UUID tenantId, @Param("messageId") UUID messageId);

    /**
     * Sets the one rating of the message: a first rating is inserted, a later one replaces it. One statement on the
     * unique index {@code (tenant_id, message_id)}, so two requests at once cannot leave two rows.
     */
    @Modifying
    @Query(
            value = "INSERT INTO core.ai_message_feedback (tenant_id, message_id, user_id, rating, reason_code)"
                    + " VALUES (:tenantId, :messageId, :userId, :rating, :reasonCode)"
                    + " ON CONFLICT (tenant_id, message_id) DO UPDATE SET rating = EXCLUDED.rating,"
                    + " reason_code = EXCLUDED.reason_code, updated_at = now()",
            nativeQuery = true)
    int upsert(
            @Param("tenantId") UUID tenantId,
            @Param("messageId") UUID messageId,
            @Param("userId") UUID userId,
            @Param("rating") String rating,
            @Param("reasonCode") String reasonCode);
}
