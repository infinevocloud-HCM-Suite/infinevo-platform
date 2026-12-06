package com.infinevo.payroll.challan;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Request payload to create or update an ITNS 281 TDS challan (W-89.1). {@code form} is {@code "138"} or
 * {@code "140"} (W-125.10); absent means 138, so a caller from before W-125.10 keeps working. It cannot be changed once
 * the challan is allocated.
 */
public record TdsChallanRequest(
        String financialYear,
        String quarter,
        String bsrCode,
        String challanSerialNo,
        LocalDate tenderDate,
        BigDecimal taxAmount,
        BigDecimal surchargeAmount,
        BigDecimal cessAmount,
        BigDecimal interestAmount,
        BigDecimal feePenaltyAmount,
        String minorHead,
        String remarks,
        String form) {

    /** A Form 138 challan, as before W-125.10. */
    @SuppressWarnings("java:S107")
    public TdsChallanRequest(
            String financialYear,
            String quarter,
            String bsrCode,
            String challanSerialNo,
            LocalDate tenderDate,
            BigDecimal taxAmount,
            BigDecimal surchargeAmount,
            BigDecimal cessAmount,
            BigDecimal interestAmount,
            BigDecimal feePenaltyAmount,
            String minorHead,
            String remarks) {
        this(
                financialYear,
                quarter,
                bsrCode,
                challanSerialNo,
                tenderDate,
                taxAmount,
                surchargeAmount,
                cessAmount,
                interestAmount,
                feePenaltyAmount,
                minorHead,
                remarks,
                null);
    }
}
