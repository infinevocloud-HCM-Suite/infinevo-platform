package com.infinevo.payroll.payrun;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.Optional;
import java.util.UUID;

/**
 * Says whether the tax of an employee for the year was settled by a full and final settlement (W-90):
 * the settlement worked out the tax of the whole year to the last working day and deducts the balance
 * itself, so a monthly run for the exit month or later must not spread it again. The tax line of a
 * regular run asks every bean of this type. With no bean, nothing is settled.
 */
public interface FinalTaxSettled {

    /**
     * Empty when no approved or paid settlement settles the tax of {@code period}. Otherwise the TDS the
     * regular run for {@code period} carries: what that run had already deducted when the settlement was
     * approved (the final tax was worked out net of it), or zero when it had deducted nothing.
     */
    Optional<BigDecimal> regularRunTds(UUID tenantId, UUID employeeId, YearMonth period);
}
