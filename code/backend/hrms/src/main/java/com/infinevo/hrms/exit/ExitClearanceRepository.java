package com.infinevo.hrms.exit;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Repository for {@link ExitClearance}, scoped by tenant (W-103.2). */
public interface ExitClearanceRepository extends JpaRepository<ExitClearance, UUID> {

    List<ExitClearance> findByTenantIdAndExitIdOrderBySortOrderAscTitleAsc(UUID tenantId, UUID exitId);

    List<ExitClearance> findByTenantIdAndExitIdIn(UUID tenantId, Collection<UUID> exitIds);

    Optional<ExitClearance> findByTenantIdAndIdAndExitId(UUID tenantId, UUID id, UUID exitId);

    boolean existsByTenantIdAndExitId(UUID tenantId, UUID exitId);

    long countByTenantIdAndExitIdAndStatus(UUID tenantId, UUID exitId, ClearanceStatus status);
}
