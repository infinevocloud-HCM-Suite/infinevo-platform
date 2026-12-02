package com.infinevo.payroll.settlement;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Repository for {@link FnfSettlementLine} with explicit tenant scoping (W-90.3).
 */
public interface FnfSettlementLineRepository extends JpaRepository<FnfSettlementLine, UUID> {

    List<FnfSettlementLine> findByTenantIdAndSettlementIdOrderBySortOrderAscCreatedAtAscIdAsc(
            UUID tenantId, UUID settlementId);

    Optional<FnfSettlementLine> findByIdAndTenantIdAndSettlementId(UUID id, UUID tenantId, UUID settlementId);
}
