package com.infinevo.payroll.settlement;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Repository for {@link FnfSetting} with explicit tenant scoping (W-90).
 */
public interface FnfSettingRepository extends JpaRepository<FnfSetting, UUID> {

    Optional<FnfSetting> findByTenantId(UUID tenantId);
}
