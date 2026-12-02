package com.infinevo.hrms.exit;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Repository for {@link ExitSetting}: one row per tenant (W-103.2). */
public interface ExitSettingRepository extends JpaRepository<ExitSetting, UUID> {

    Optional<ExitSetting> findByTenantId(UUID tenantId);
}
