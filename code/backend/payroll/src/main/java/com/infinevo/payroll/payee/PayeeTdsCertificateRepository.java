package com.infinevo.payroll.payee;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** {@code payroll.payee_tds_certificate} (W-125.6). Every finder names the tenant; RLS is the backstop. */
public interface PayeeTdsCertificateRepository extends JpaRepository<PayeeTdsCertificate, UUID> {

    Optional<PayeeTdsCertificate> findByIdAndTenantIdAndPayeeId(UUID id, UUID tenantId, UUID payeeId);

    List<PayeeTdsCertificate> findByTenantIdAndPayeeIdOrderByValidFromDesc(UUID tenantId, UUID payeeId);

    List<PayeeTdsCertificate> findByTenantIdAndPayeeIdAndKindCodeAndRetiredAtIsNull(
            UUID tenantId, UUID payeeId, String kindCode);
}
