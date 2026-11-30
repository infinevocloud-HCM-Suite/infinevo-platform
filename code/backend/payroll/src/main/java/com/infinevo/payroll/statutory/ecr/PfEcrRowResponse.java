package com.infinevo.payroll.statutory.ecr;

import java.util.UUID;

/**
 * One member's line of the EPFO ECR 2.0 file (W-87 §4). {@code employeeId} and {@code employeeNumber} are for the
 * preview only; the file carries the 11 columns.
 */
public record PfEcrRowResponse(
        UUID employeeId,
        String employeeNumber,
        String uan,
        String memberName,
        long grossWages,
        long epfWages,
        long epsWages,
        long edliWages,
        long eeShare,
        long epsShare,
        long erShare,
        int ncpDays,
        long refundOfAdvances) {

    static final String DELIMITER = "#~#";

    /** The 11 columns joined by {@code #~#}, with no header. */
    public String toEcrLine() {
        return String.join(
                DELIMITER,
                uan != null ? uan : "",
                memberName != null ? memberName : "",
                Long.toString(grossWages),
                Long.toString(epfWages),
                Long.toString(epsWages),
                Long.toString(edliWages),
                Long.toString(eeShare),
                Long.toString(epsShare),
                Long.toString(erShare),
                Integer.toString(ncpDays),
                Long.toString(refundOfAdvances));
    }
}
