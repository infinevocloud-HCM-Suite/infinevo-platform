package com.infinevo.core.letter;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LetterIssueRepository extends JpaRepository<LetterIssue, UUID> {

    Optional<LetterIssue> findByIdAndTenantId(UUID id, UUID tenantId);

    List<LetterIssue> findByTenantIdAndLetterTypeAndSubjectIdOrderByIssuedAtDesc(
            UUID tenantId, LetterType letterType, UUID subjectId);

    boolean existsByTenantIdAndTemplateId(UUID tenantId, UUID templateId);

    /** When each of the tenant's templates was last used, for the template list. */
    @Query("select i.templateId as templateId, max(i.issuedAt) as lastIssuedAt from LetterIssue i"
            + " where i.tenantId = :tenantId group by i.templateId")
    List<LastUse> lastUse(@Param("tenantId") UUID tenantId);

    interface LastUse {
        UUID getTemplateId();

        Instant getLastIssuedAt();
    }
}
