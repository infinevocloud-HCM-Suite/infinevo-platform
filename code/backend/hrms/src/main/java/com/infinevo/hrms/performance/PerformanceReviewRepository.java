package com.infinevo.hrms.performance;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/** Reviews of {@code hrms.performance_review}, always by tenant (W-106.1). */
@Transactional(readOnly = true)
public interface PerformanceReviewRepository extends JpaRepository<PerformanceReview, UUID> {

    Optional<PerformanceReview> findByIdAndTenantId(UUID id, UUID tenantId);

    List<PerformanceReview> findByTenantIdAndCycleId(UUID tenantId, UUID cycleId);

    List<PerformanceReview> findByTenantIdAndEmployeeIdOrderByCreatedAtDesc(UUID tenantId, UUID employeeId);

    List<PerformanceReview> findByTenantIdAndManagerIdOrderByCreatedAtDesc(UUID tenantId, UUID managerId);

    /** Whether the employee has any review: the portal's Reviews tab shows only then. */
    boolean existsByTenantIdAndEmployeeId(UUID tenantId, UUID employeeId);

    /** Who gets a review when a cycle is activated: every active, not deleted employee. One query for the tenant. */
    @Query(
            """
            SELECT e.id FROM Employee e
            WHERE e.tenantId = :tenantId
              AND e.deleted = false
              AND e.status = com.infinevo.core.employee.EmploymentStatus.ACTIVE
            """)
    List<UUID> findActiveEmployeeIds(@Param("tenantId") UUID tenantId);
}
