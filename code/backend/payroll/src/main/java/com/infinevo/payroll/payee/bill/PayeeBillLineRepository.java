package com.infinevo.payroll.payee.bill;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** {@code payroll.payee_bill_line} (W-125.7). Every finder names the tenant; RLS is the backstop. */
public interface PayeeBillLineRepository extends JpaRepository<PayeeBillLine, UUID> {

    List<PayeeBillLine> findByTenantIdAndBillIdOrderByLineNo(UUID tenantId, UUID billId);

    List<PayeeBillLine> findByTenantIdAndBillIdInOrderByLineNo(UUID tenantId, Collection<UUID> billIds);

    /** A draft's lines, before they are written again (executed at once, so the new line numbers do not clash). */
    @Modifying(flushAutomatically = true, clearAutomatically = false)
    @Query("DELETE FROM PayeeBillLine l WHERE l.tenantId = :tenantId AND l.billId = :billId")
    int deleteDraftLines(@Param("tenantId") UUID tenantId, @Param("billId") UUID billId);
}
