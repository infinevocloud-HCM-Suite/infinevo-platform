package com.infinevo.payroll.challan;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * A Form 140 challan's share of one payee TDS deduction (W-125.10), for W-125.11's Form 131 certificate: the challan's
 * BSR code, date and serial, and the amount it covers (tax + surcharge + cess).
 */
public record PayeeDeductionChallan(
        UUID deductionId,
        UUID challanId,
        String financialYear,
        String quarter,
        String bsrCode,
        LocalDate tenderDate,
        String challanSerialNo,
        String minorHead,
        BigDecimal allocatedTax,
        BigDecimal allocatedSurcharge,
        BigDecimal allocatedCess,
        BigDecimal amountCovered) {}
