package com.infinevo.payroll.tdsrate;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Saves and resets per kind, newest first (W-125.5). */
public interface TdsPayeeRateHistoryRepository extends JpaRepository<TdsPayeeRateHistory, UUID> {

    List<TdsPayeeRateHistory> findByTenantIdAndKindCodeOrderByChangedAtDesc(UUID tenantId, String kindCode);
}
