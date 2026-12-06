package com.infinevo.payroll.payee;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * What a payee bill needs to work out its TDS (W-125.6 for W-125.7): the PAN in force and its status, the
 * constitution, the linked employee, the default kind, the own rate and the fee rate. Built by
 * {@link PayeeService#tdsProfile(UUID)}; the rate itself is W-125.7's.
 *
 * @param pan the PAN in force (an outside payee's own, or the linked employee's), upper case; null when missing or
 *     malformed
 * @param panStatus {@link PanStatus#MISSING} or {@link PanStatus#INOPERATIVE} mean the no-PAN rate applies
 * @param employeeId the linked employee; null for an outside payee
 * @param ownRatePercent the payee's own rate; null when none
 */
public record PayeeTdsProfile(
        UUID payeeId,
        PayeeType payeeType,
        UUID employeeId,
        String name,
        PayeeConstitution constitution,
        String pan,
        PanStatus panStatus,
        String defaultKindCode,
        BigDecimal ownRatePercent,
        PayeeFeeBasis feeBasis,
        BigDecimal feeRate,
        PayeeStatus status,
        LocalDate closedOn) {

    /** Whether a bill dated {@code billDate} may be recorded: open, or dated on or before {@code closedOn}. */
    public boolean acceptsBillDated(LocalDate billDate) {
        return status == PayeeStatus.ACTIVE || closedOn == null || !billDate.isAfter(closedOn);
    }
}
