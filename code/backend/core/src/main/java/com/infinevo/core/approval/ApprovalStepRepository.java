package com.infinevo.core.approval;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Spring Data repository for {@link ApprovalStep} (W-15.2).
 */
public interface ApprovalStepRepository extends JpaRepository<ApprovalStep, UUID> {

    Optional<ApprovalStep> findByTenantIdAndId(UUID tenantId, UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM ApprovalStep s WHERE s.tenantId = :tenantId AND s.id = :id")
    Optional<ApprovalStep> findByTenantIdAndIdForUpdate(@Param("tenantId") UUID tenantId, @Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM ApprovalStep s WHERE s.tenantId = :tenantId AND s.id IN :ids ORDER BY s.id ASC")
    List<ApprovalStep> findAllForUpdate(@Param("tenantId") UUID tenantId, @Param("ids") List<UUID> ids);

    List<ApprovalStep> findByTenantIdAndInstanceIdOrderByStepIndexAsc(UUID tenantId, UUID instanceId);

    List<ApprovalStep> findByTenantIdAndInstanceIdAndStepIndex(UUID tenantId, UUID instanceId, int stepIndex);

    List<ApprovalStep> findByTenantIdAndInstanceIdAndDecisionIsNull(UUID tenantId, UUID instanceId);

    Page<ApprovalStep> findByTenantIdAndAssigneeEmployeeIdAndDecisionIsNullOrderByCreatedAtAsc(
            UUID tenantId, UUID assigneeEmployeeId, Pageable pageable);

    @Query("SELECT s FROM ApprovalStep s WHERE s.tenantId = :tenantId AND s.decision IS NULL AND "
            + "(s.assigneeEmployeeId = :employeeId OR s.assigneeEmployeeId IS NULL) ORDER BY s.createdAt ASC")
    Page<ApprovalStep> findPendingForAssigneeOrUnassigned(
            @Param("tenantId") UUID tenantId, @Param("employeeId") UUID employeeId, Pageable pageable);

    @Query("SELECT s FROM ApprovalStep s WHERE s.tenantId = :tenantId AND s.decision IS NULL AND "
            + "s.assigneeEmployeeId IS NULL ORDER BY s.createdAt ASC")
    Page<ApprovalStep> findUnassignedPendingSteps(@Param("tenantId") UUID tenantId, Pageable pageable);

    @Query("SELECT s FROM ApprovalStep s JOIN ApprovalInstance i "
            + "ON i.id = s.instanceId AND i.tenantId = s.tenantId "
            + "WHERE s.tenantId = :tenantId AND s.decision IS NULL AND ("
            + "s.assigneeEmployeeId = :employeeId OR "
            + "(s.assigneeEmployeeId IS NULL AND s.assigneeRoleId IN :roleIds AND i.subjectEmployeeId <> :employeeId)"
            + ") ORDER BY s.createdAt ASC")
    Page<ApprovalStep> findPendingForEmployeeOrRoles(
            @Param("tenantId") UUID tenantId,
            @Param("employeeId") UUID employeeId,
            @Param("roleIds") Collection<UUID> roleIds,
            Pageable pageable);

    @Query("SELECT s FROM ApprovalStep s JOIN ApprovalInstance i "
            + "ON i.id = s.instanceId AND i.tenantId = s.tenantId "
            + "WHERE s.tenantId = :tenantId AND s.decision IS NULL AND ("
            + "s.assigneeEmployeeId = :employeeId OR "
            + "(s.assigneeEmployeeId IS NULL AND s.assigneeRoleId IS NULL) OR "
            + "(s.assigneeEmployeeId IS NULL AND s.assigneeRoleId IN :roleIds AND i.subjectEmployeeId <> :employeeId)"
            + ") ORDER BY s.createdAt ASC")
    Page<ApprovalStep> findPendingForEmployeeOrRolesOrUnassigned(
            @Param("tenantId") UUID tenantId,
            @Param("employeeId") UUID employeeId,
            @Param("roleIds") Collection<UUID> roleIds,
            Pageable pageable);

    List<ApprovalStep> findByTenantIdAndDecisionIsNullOrderByCreatedAtAsc(UUID tenantId);

    @Query(value = "SELECT tenant_id FROM core.list_distinct_tenants_with_pending_approval_steps()", nativeQuery = true)
    List<UUID> findDistinctTenantsWithPendingSteps();
}
