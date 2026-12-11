package com.infinevo.core.approval;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Repository for {@link ApprovalEmailActionToken}. */
public interface ApprovalEmailActionTokenRepository extends JpaRepository<ApprovalEmailActionToken, UUID> {

    Optional<ApprovalEmailActionToken> findByTenantIdAndTokenHash(UUID tenantId, String tokenHash);

    @Modifying
    @Query("UPDATE ApprovalEmailActionToken t SET t.usedAt = :usedAt "
            + "WHERE t.tenantId = :tenantId AND t.stepId = :stepId AND t.usedAt IS NULL")
    int invalidateOpenTokensForStep(
            @Param("tenantId") UUID tenantId, @Param("stepId") UUID stepId, @Param("usedAt") Instant usedAt);
}
