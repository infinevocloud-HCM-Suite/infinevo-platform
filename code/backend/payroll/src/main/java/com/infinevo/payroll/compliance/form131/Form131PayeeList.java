package com.infinevo.payroll.compliance.form131;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.infinevo.payroll.payee.PanStatus;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * The Form 131 screen's payee list for a quarter (W-125.11 §2 row 8): every payee with TDS deducted in the quarter, by
 * name, with the TDS, what challans cover, and whether its statement is final.
 *
 * @param filed whether the quarter's Form 140 is marked filed
 * @param deductorSet false until the TDS deductor is set; the statements are refused until then
 */
public record Form131PayeeList(
        String financialYear,
        String quarter,
        LocalDate dueDate,
        boolean filed,
        String tokenNumber,
        LocalDate filedOn,
        boolean deductorSet,
        List<Payee> payees) {

    public Form131PayeeList {
        payees = payees == null ? List.of() : List.copyOf(payees);
    }

    /** One payee's line. */
    public record Payee(
            UUID payeeId,
            String name,
            PanStatus panStatus,
            int deductions,
            BigDecimal amountPaid,
            BigDecimal tdsDeducted,
            BigDecimal tdsDeposited,
            BigDecimal notCovered,
            @JsonProperty("final") boolean isFinal) {}
}
