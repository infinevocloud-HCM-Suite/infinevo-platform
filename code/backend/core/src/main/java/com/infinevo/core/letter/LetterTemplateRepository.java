package com.infinevo.core.letter;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LetterTemplateRepository extends JpaRepository<LetterTemplate, UUID> {

    List<LetterTemplate> findByTenantIdOrderByLetterTypeAscNameAsc(UUID tenantId);

    Optional<LetterTemplate> findByIdAndTenantId(UUID id, UUID tenantId);

    Optional<LetterTemplate> findByTenantIdAndLetterTypeAndIsDefaultTrue(UUID tenantId, LetterType letterType);

    boolean existsByTenantIdAndRetiredFalseAndNameIgnoreCaseAndIdNot(UUID tenantId, String name, UUID id);

    /** Clears the default of a type before another template takes it: the unique index allows one. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update LetterTemplate t set t.isDefault = false"
            + " where t.tenantId = :tenantId and t.letterType = :type and t.isDefault = true and t.id <> :keep")
    int clearDefault(@Param("tenantId") UUID tenantId, @Param("type") LetterType type, @Param("keep") UUID keep);
}
