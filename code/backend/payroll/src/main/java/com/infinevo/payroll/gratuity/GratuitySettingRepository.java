package com.infinevo.payroll.gratuity;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Repository for {@link GratuitySetting} with explicit tenant scoping (W-91).
 */
public interface GratuitySettingRepository extends JpaRepository<GratuitySetting, UUID> {

    Optional<GratuitySetting> findByTenantId(UUID tenantId);
}
