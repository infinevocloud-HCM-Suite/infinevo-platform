package com.infinevo.payroll.challan;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * A payee TDS deduction of a Form 140 challan's quarter (W-125.10): the TDS deducted, how much other challans already
 * cover, how much this challan covers, and what is left to cover.
 *
 * @param amount paid or credited, excluding GST
 * @param invoiceNumber the taxed bill's invoice number, when it has one
 */
public record PayeeAllocationCandidate(
        UUID deductionId,
        UUID billId,
        String invoiceNumber,
        UUID payeeId,
        String payeeName,
        String kindCode,
        String kindName,
        LocalDate deductionDate,
        BigDecimal amount,
        BigDecimal tdsDeducted,
        BigDecimal allocatedElsewhere,
        BigDecimal allocatedHere,
        BigDecimal remaining) {}
