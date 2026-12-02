package com.infinevo.hrms.exit;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Repository for {@link EmployeeExit}, every finder scoped by tenant (W-103.1). */
public interface EmployeeExitRepository extends JpaRepository<EmployeeExit, UUID> {

    Optional<EmployeeExit> findByTenantIdAndId(UUID tenantId, UUID id);

    List<EmployeeExit> findByTenantIdOrderByCreatedAtDesc(UUID tenantId);

    /** The employee's exit in one of these statuses; the unique index allows one live exit. */
    Optional<EmployeeExit> findFirstByTenantIdAndEmployeeIdAndStatusIn(
            UUID tenantId, UUID employeeId, Collection<ExitStatus> statuses);

    /** The employee's newest exit, whatever its status. */
    Optional<EmployeeExit> findFirstByTenantIdAndEmployeeIdOrderByCreatedAtDesc(UUID tenantId, UUID employeeId);

    boolean existsByTenantIdAndEmployeeIdAndStatusIn(UUID tenantId, UUID employeeId, Collection<ExitStatus> statuses);
}
