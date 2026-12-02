package com.infinevo.core.leave;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Spring Data JPA repository for {@link LeaveConsumption} (W-16.4a).
 */
public interface LeaveConsumptionRepository extends JpaRepository<LeaveConsumption, UUID> {

    boolean existsByTenantIdAndLeaveRequestIdAndReversesIdIsNull(UUID tenantId, UUID leaveRequestId);

    List<LeaveConsumption> findByTenantIdAndEmployeeIdAndPeriodStartingWithOrderByConsumedOnAscCreatedAtAsc(
            UUID tenantId, UUID employeeId, String yearPrefix);

    List<LeaveConsumption> findByTenantIdAndEmployeeIdOrderByConsumedOnAscCreatedAtAsc(UUID tenantId, UUID employeeId);

    List<LeaveConsumption> findByTenantIdAndLeaveRequestId(UUID tenantId, UUID leaveRequestId);

    Optional<LeaveConsumption> findFirstByTenantIdAndLeaveRequestIdAndReversesIdIsNull(
            UUID tenantId, UUID leaveRequestId);

    /** W-90: whether {@code sourceRef} already consumed days from this allocation (V286's index allows one such row). */
    boolean existsByTenantIdAndSourceRefAndAllocationIdAndReversesIdIsNull(
            UUID tenantId, String sourceRef, UUID allocationId);

    /** W-90: the days {@code sourceRef} holds off this allocation now, reversals taken off. */
    @Query("SELECT COALESCE(SUM(lc.consumedDays), 0) FROM LeaveConsumption lc "
            + "WHERE lc.tenantId = :tenantId AND lc.sourceRef = :sourceRef AND lc.allocationId = :allocationId")
    BigDecimal sumConsumedDaysBySourceRefAndAllocation(
            @Param("tenantId") UUID tenantId,
            @Param("sourceRef") String sourceRef,
            @Param("allocationId") UUID allocationId);

    @Query("SELECT COALESCE(SUM(lc.consumedDays), 0) FROM LeaveConsumption lc "
            + "JOIN LeaveAllocation la ON lc.allocationId = la.id "
            + "WHERE lc.tenantId = :tenantId AND lc.employeeId = :employeeId "
            + "AND la.leaveTypeId = :leaveTypeId AND lc.period LIKE :yearPrefix%")
    BigDecimal sumConsumedDaysByEmployeeAndTypeAndYear(
            @Param("tenantId") UUID tenantId,
            @Param("employeeId") UUID employeeId,
            @Param("leaveTypeId") UUID leaveTypeId,
            @Param("yearPrefix") String yearPrefix);

    @Query("SELECT COALESCE(SUM(lc.consumedDays), 0) FROM LeaveConsumption lc "
            + "WHERE lc.tenantId = :tenantId AND lc.allocationId = :allocationId")
    BigDecimal sumConsumedDaysByAllocation(@Param("tenantId") UUID tenantId, @Param("allocationId") UUID allocationId);

    @Query("SELECT COALESCE(SUM(lc.consumedDays), 0) FROM LeaveConsumption lc "
            + "WHERE lc.tenantId = :tenantId AND lc.allocationId = :allocationId "
            + "AND lc.consumedOn <= :asOfDate")
    BigDecimal sumConsumedDaysByAllocationAndConsumedOnLessThanEqual(
            @Param("tenantId") UUID tenantId,
            @Param("allocationId") UUID allocationId,
            @Param("asOfDate") java.time.LocalDate asOfDate);
}
