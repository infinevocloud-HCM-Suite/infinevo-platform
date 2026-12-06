package com.infinevo.payroll.tdsrate;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** The company's values per kind (W-125.5). Every call names the tenant; RLS checks it again. */
public interface TdsPayeeRateSettingRepository extends JpaRepository<TdsPayeeRateSetting, UUID> {

    Optional<TdsPayeeRateSetting> findByTenantIdAndKindCode(UUID tenantId, String kindCode);

    List<TdsPayeeRateSetting> findByTenantId(UUID tenantId);
}
