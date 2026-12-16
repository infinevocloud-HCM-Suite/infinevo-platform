package com.infinevo.payroll.payrun;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Repository for {@link PayRunLineSnapshot} (W-114.36). */
public interface PayRunLineSnapshotRepository extends JpaRepository<PayRunLineSnapshot, UUID> {

    @Modifying
    @Query(
            "DELETE FROM PayRunLineSnapshot s WHERE s.tenantId = :tenantId AND s.payrunId = :payrunId AND s.employeeId = :employeeId")
    int deleteByTenantIdAndPayrunIdAndEmployeeId(
            @Param("tenantId") UUID tenantId, @Param("payrunId") UUID payrunId, @Param("employeeId") UUID employeeId);

    List<PayRunLineSnapshot> findByTenantIdAndPayrunId(UUID tenantId, UUID payrunId);
}
