package com.infinevo.hrms.performance;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/** Cycles of {@code hrms.performance_cycle}, always by tenant (W-106.1). */
@Transactional(readOnly = true)
public interface PerformanceCycleRepository extends JpaRepository<PerformanceCycle, UUID> {

    Optional<PerformanceCycle> findByIdAndTenantId(UUID id, UUID tenantId);

    /**
     * The cycle under {@code FOR SHARE}, read by a self or manager submit so that a concurrent close and a submit
     * cannot both commit. Not read-only: PostgreSQL refuses a row lock in a read-only transaction.
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Transactional
    @Query("select c from PerformanceCycle c where c.id = :id and c.tenantId = :tenantId")
    Optional<PerformanceCycle> findLockedByIdAndTenantId(@Param("id") UUID id, @Param("tenantId") UUID tenantId);

    List<PerformanceCycle> findByTenantIdOrderByPeriodStartDescPeriodEndDesc(UUID tenantId);

    List<PerformanceCycle> findByTenantIdAndIdIn(UUID tenantId, Collection<UUID> ids);
}
