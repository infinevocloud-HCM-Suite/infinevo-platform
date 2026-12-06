package com.infinevo.payroll.payee;

import java.util.UUID;

/**
 * Whether a lower-deduction certificate has been used by a bill (W-125.6 §2 row 7: "edit while unused"). Bills are
 * W-125.7's, which implements this; until then no bean exists and every certificate counts as unused.
 */
public interface PayeeTdsCertificateUsage {

    /** True when a bill in the bound tenant applied {@code certificateId}. */
    boolean used(UUID tenantId, UUID certificateId);
}
