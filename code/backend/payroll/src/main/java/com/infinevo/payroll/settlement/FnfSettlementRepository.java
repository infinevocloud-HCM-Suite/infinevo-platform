package com.infinevo.payroll.settlement;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Repository for {@link FnfSettlement} with explicit tenant scoping (W-90.3).
 */
public interface FnfSettlementRepository extends JpaRepository<FnfSettlement, UUID> {

    Optional<FnfSettlement> findByIdAndTenantId(UUID id, UUID tenantId);

    List<FnfSettlement> findByTenantIdOrderByCreatedAtDesc(UUID tenantId);

    List<FnfSettlement> findByTenantIdAndStatusOrderByCreatedAtDesc(UUID tenantId, SettlementStatus status);

    /** The live settlement of an employee: at most one is not cancelled (unique index). */
    Optional<FnfSettlement> findFirstByTenantIdAndEmployeeIdAndStatusNot(
            UUID tenantId, UUID employeeId, SettlementStatus status);

    /** The settlements of these employees not in {@code status}: one query for a list of leavers (W-103). */
    List<FnfSettlement> findByTenantIdAndEmployeeIdInAndStatusNot(
            UUID tenantId, Collection<UUID> employeeIds, SettlementStatus status);

    /** Whether the employee has a settlement in one of these statuses: decides the portal tab of the leaver. */
    boolean existsByTenantIdAndEmployeeIdAndStatusIn(
            UUID tenantId, UUID employeeId, Collection<SettlementStatus> statuses);

    Optional<FnfSettlement> findFirstByTenantIdAndEmployeeIdOrderByCreatedAtDesc(UUID tenantId, UUID employeeId);

    Optional<FnfSettlement> findFirstByTenantIdAndPayrunId(UUID tenantId, UUID payrunId);

    /** The settlement of an employee in one of these statuses; the unique index allows one that is not cancelled. */
    Optional<FnfSettlement> findFirstByTenantIdAndEmployeeIdAndStatusIn(
            UUID tenantId, UUID employeeId, Collection<SettlementStatus> statuses);

    /** Every settlement in one of these statuses whose last working day is on or before {@code day}. */
    List<FnfSettlement> findByTenantIdAndStatusInAndLastWorkingDayLessThanEqual(
            UUID tenantId, Collection<SettlementStatus> statuses, LocalDate day);

    /** Whether the salary of the month holding these days is held for a settlement of this employee. */
    boolean existsByTenantIdAndEmployeeIdAndSalaryHeldTrueAndStatusInAndLastWorkingDayBetween(
            UUID tenantId, UUID employeeId, Collection<SettlementStatus> statuses, LocalDate from, LocalDate to);
}
