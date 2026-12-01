package com.infinevo.payroll.gratuity;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Response payload representing a persisted {@link GratuitySettlement} (W-91).
 */
public record GratuitySettlementResponse(
        UUID id,
        UUID employeeId,
        LocalDate joiningDate,
        LocalDate exitDate,
        GratuityReason reason,
        int completedYears,
        boolean exemptFrom5YrRule,
        GratuityWageBase wageBase,
        BigDecimal lastDrawnBasic,
        BigDecimal lastDrawnDa,
        BigDecimal monthlyGross,
        BigDecimal gratuityWage,
        BigDecimal calculatedAmount,
        BigDecimal statutoryCeiling,
        BigDecimal grossGratuityPayable,
        BigDecimal taxExemptAmount,
        BigDecimal taxableAmount,
        GratuitySettlementStatus status,
        Instant createdAt,
        String createdBy,
        Instant updatedAt,
        String updatedBy) {}
