package com.infinevo.payroll.gratuity;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Breakdown of gratuity eligibility, the wage used, the formula amount, the ceiling and the tax split
 * (W-91).
 */
public record GratuityEstimateResponse(
        UUID employeeId,
        LocalDate joiningDate,
        LocalDate exitDate,
        GratuityReason reason,
        boolean eligible,
        boolean exemptFrom5YrRule,
        int completedYears,
        GratuityWageBase wageBase,
        BigDecimal lastDrawnBasic,
        BigDecimal lastDrawnDa,
        BigDecimal monthlyGross,
        BigDecimal gratuityWage,
        BigDecimal calculatedAmount,
        BigDecimal statutoryCeiling,
        BigDecimal grossGratuityPayable,
        BigDecimal taxExemptAmount,
        BigDecimal taxableAmount) {}
