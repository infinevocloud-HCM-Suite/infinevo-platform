package com.infinevo.payroll.payee.bill;

import com.infinevo.payroll.payee.Payee;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * Row-locks a payee (W-125.7 §4): every bill write of one payee - create, approve, mark paid, cancel, opening entry -
 * takes it first, so two approvals cannot both miss the threshold or both catch up one bill, and W-125.9's two clicks
 * cannot both pass the overlap check. As {@code challan/TdsChallanRepository.lockByTenantIdAndId}.
 */
public interface PayeeLockRepository extends Repository<Payee, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Payee p WHERE p.tenantId = :tenantId AND p.id = :id")
    Optional<Payee> lock(@Param("tenantId") UUID tenantId, @Param("id") UUID payeeId);
}
