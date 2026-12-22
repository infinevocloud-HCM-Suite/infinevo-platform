package com.infinevo.core.leave;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/**
 * Repository for {@link LeaveAllocation} entities (W-16.2).
 */
@Repository
public interface LeaveAllocationRepository extends JpaRepository<LeaveAllocation, UUID> {

    Optional<LeaveAllocation> findByTenantIdAndEmployeeIdAndLeaveTypeIdAndLeaveYear(
            UUID tenantId, UUID employeeId, UUID leaveTypeId, String leaveYear);

    Optional<LeaveAllocation>
            findFirstByTenantIdAndEmployeeIdAndLeaveTypeIdAndYearStartDateLessThanEqualAndYearEndDateGreaterThanEqual(
                    UUID tenantId, UUID employeeId, UUID leaveTypeId, LocalDate asOf1, LocalDate asOf2);

    List<LeaveAllocation> findByTenantIdAndEmployeeIdAndYearStartDateLessThanEqualAndYearEndDateGreaterThanEqual(
            UUID tenantId, UUID employeeId, LocalDate asOf1, LocalDate asOf2);

    List<LeaveAllocation> findByTenantIdAndLeaveTypeIdAndYearStartDateLessThanEqualAndYearEndDateGreaterThanEqual(
            UUID tenantId, UUID leaveTypeId, LocalDate asOf1, LocalDate asOf2);

    List<LeaveAllocation> findByTenantIdAndYearStartDateLessThanEqualAndYearEndDateGreaterThanEqual(
            UUID tenantId, LocalDate asOf1, LocalDate asOf2);

    List<LeaveAllocation> findByTenantIdAndEmployeeId(UUID tenantId, UUID employeeId);

    List<LeaveAllocation> findByTenantId(UUID tenantId);

    @org.springframework.data.jpa.repository.Query("SELECT DISTINCT a.tenantId FROM LeaveAllocation a")
    List<UUID> findDistinctTenantIds();

    @org.springframework.data.jpa.repository.Query("SELECT COUNT(a) > 0 FROM LeaveAllocation a "
            + "WHERE a.tenantId = :tenantId AND a.employeeId = :employeeId AND a.leaveTypeId = :leaveTypeId "
            + "AND a.yearStartDate <= :yearEnd AND a.yearEndDate >= :yearStart")
    boolean existsOverlappingAllocation(
            @org.springframework.data.repository.query.Param("tenantId") UUID tenantId,
            @org.springframework.data.repository.query.Param("employeeId") UUID employeeId,
            @org.springframework.data.repository.query.Param("leaveTypeId") UUID leaveTypeId,
            @org.springframework.data.repository.query.Param("yearStart") LocalDate yearStart,
            @org.springframework.data.repository.query.Param("yearEnd") LocalDate yearEnd);

    /**
     * Allocations whose year recently ended before {@code asOf} but whose worked-days streak was not yet evaluated
     * through {@code yearEndDate} (e.g. 31 December evaluated on 1 January) (W-130).
     */
    @org.springframework.data.jpa.repository.Query("SELECT a FROM LeaveAllocation a WHERE a.tenantId = :tenantId "
            + "AND a.yearEndDate < :asOf AND a.yearEndDate >= :cutoff "
            + "AND (a.streakEvaluatedUntil IS NULL OR a.streakEvaluatedUntil < a.yearEndDate)")
    List<LeaveAllocation> findPendingYearEndStreakAllocations(
            @org.springframework.data.repository.query.Param("tenantId") UUID tenantId,
            @org.springframework.data.repository.query.Param("asOf") LocalDate asOf,
            @org.springframework.data.repository.query.Param("cutoff") LocalDate cutoff);
}
