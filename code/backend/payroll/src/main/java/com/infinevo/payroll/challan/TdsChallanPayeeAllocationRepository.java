package com.infinevo.payroll.challan;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Form 140 challan allocations to payee deductions (W-125.10, V308). Every finder names the tenant. */
public interface TdsChallanPayeeAllocationRepository extends JpaRepository<TdsChallanPayeeAllocation, UUID> {

    List<TdsChallanPayeeAllocation> findByTenantIdAndChallanId(UUID tenantId, UUID challanId);

    List<TdsChallanPayeeAllocation> findByTenantIdAndChallanIdIn(UUID tenantId, Collection<UUID> challanIds);

    List<TdsChallanPayeeAllocation> findByTenantIdAndDeductionIdIn(UUID tenantId, Collection<UUID> deductionIds);

    void deleteByTenantIdAndChallanId(UUID tenantId, UUID challanId);
}
