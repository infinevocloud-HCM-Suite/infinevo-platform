package com.infinevo.payroll.payee.bill;

import com.infinevo.payroll.payee.PayeeTdsCertificateUsage;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * W-125.6's "edit while unused" (§2 row 7): a certificate is used once any live ledger row applied it. A cancelled
 * bill's rows do not count. Reads only the ledger, so {@code PayeeServiceImpl} can take it with no cycle.
 */
@Component
public class PayeeTdsCertificateUsageImpl implements PayeeTdsCertificateUsage {

    private final PayeeTdsDeductionRepository ledger;

    public PayeeTdsCertificateUsageImpl(PayeeTdsDeductionRepository ledger) {
        this.ledger = Objects.requireNonNull(ledger, "ledger must not be null");
    }

    @Override
    @Transactional(readOnly = true)
    public boolean used(UUID tenantId, UUID certificateId) {
        return tenantId != null
                && certificateId != null
                && ledger.existsByTenantIdAndCertificateIdAndCancelledAtIsNull(tenantId, certificateId);
    }
}
