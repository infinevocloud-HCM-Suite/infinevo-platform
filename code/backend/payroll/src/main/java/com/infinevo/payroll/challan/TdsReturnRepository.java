package com.infinevo.payroll.challan;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Filed quarters (W-89), one per form (W-125.10, V308). Every finder names the form. */
public interface TdsReturnRepository extends JpaRepository<TdsReturn, UUID> {

    Optional<TdsReturn> findByTenantIdAndFormAndFinancialYearAndQuarter(
            UUID tenantId, TdsForm form, String financialYear, String quarter);

    boolean existsByTenantIdAndFormAndFinancialYearAndQuarter(
            UUID tenantId, TdsForm form, String financialYear, String quarter);

    List<TdsReturn> findByTenantIdAndFormAndFinancialYearOrderByQuarterAsc(
            UUID tenantId, TdsForm form, String financialYear);
}
