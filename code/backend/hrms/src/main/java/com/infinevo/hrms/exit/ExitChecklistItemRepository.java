package com.infinevo.hrms.exit;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Repository for {@link ExitChecklistItem}, scoped by tenant (W-103.2). */
public interface ExitChecklistItemRepository extends JpaRepository<ExitChecklistItem, UUID> {

    Optional<ExitChecklistItem> findByTenantIdAndId(UUID tenantId, UUID id);

    List<ExitChecklistItem> findByTenantIdOrderBySortOrderAscTitleAsc(UUID tenantId);

    List<ExitChecklistItem> findByTenantIdAndActiveTrueOrderBySortOrderAscTitleAsc(UUID tenantId);
}
