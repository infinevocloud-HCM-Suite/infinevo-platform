package com.infinevo.payroll.salary;

import com.infinevo.payroll.component.CalculationType;
import com.infinevo.payroll.component.PercentageOf;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Response payload for an allocated salary component line in a CTC version (W-26.2, W-27.2).
 *
 * <p>W-124.1: {@code includedInCtc} is the line's effective setting (the employee's override, else the
 * component's); {@code payouts} are a variable line's months and amounts, empty for every other line.
 * W-124.2: {@code upToAmount} is the "Up to ₹X, based on performance" figure of a variable line, or null.
 */
public record SalaryComponentItemResponse(
        UUID id,
        UUID componentId,
        String componentCode,
        String componentName,
        CalculationType calculationType,
        BigDecimal value,
        PercentageOf percentageOf,
        BigDecimal monthlyAmount,
        BigDecimal annualAmount,
        boolean enabled,
        boolean includedInCtc,
        String earningFrequency,
        String carryForwardOption,
        boolean isFbp,
        BigDecimal declaredAnnualAmount,
        BigDecimal declaredMonthlyAmount,
        List<PayoutMonth> payouts,
        BigDecimal upToAmount) {

    public SalaryComponentItemResponse {
        payouts = payouts == null ? List.of() : List.copyOf(payouts);
    }

    public SalaryComponentItemResponse(
            UUID id,
            UUID componentId,
            String componentCode,
            String componentName,
            CalculationType calculationType,
            BigDecimal value,
            PercentageOf percentageOf,
            BigDecimal monthlyAmount,
            BigDecimal annualAmount,
            boolean enabled,
            boolean includedInCtc,
            String earningFrequency,
            String carryForwardOption,
            boolean isFbp,
            BigDecimal declaredAnnualAmount,
            BigDecimal declaredMonthlyAmount,
            List<PayoutMonth> payouts) {
        this(
                id,
                componentId,
                componentCode,
                componentName,
                calculationType,
                value,
                percentageOf,
                monthlyAmount,
                annualAmount,
                enabled,
                includedInCtc,
                earningFrequency,
                carryForwardOption,
                isFbp,
                declaredAnnualAmount,
                declaredMonthlyAmount,
                payouts,
                null);
    }

    public SalaryComponentItemResponse(
            UUID id,
            UUID componentId,
            String componentCode,
            String componentName,
            CalculationType calculationType,
            BigDecimal value,
            PercentageOf percentageOf,
            BigDecimal monthlyAmount,
            BigDecimal annualAmount,
            boolean enabled,
            boolean includedInCtc,
            String earningFrequency,
            String carryForwardOption,
            boolean isFbp,
            BigDecimal declaredAnnualAmount,
            BigDecimal declaredMonthlyAmount) {
        this(
                id,
                componentId,
                componentCode,
                componentName,
                calculationType,
                value,
                percentageOf,
                monthlyAmount,
                annualAmount,
                enabled,
                includedInCtc,
                earningFrequency,
                carryForwardOption,
                isFbp,
                declaredAnnualAmount,
                declaredMonthlyAmount,
                List.of());
    }

    public SalaryComponentItemResponse(
            UUID id,
            UUID componentId,
            String componentCode,
            String componentName,
            CalculationType calculationType,
            BigDecimal value,
            PercentageOf percentageOf,
            BigDecimal monthlyAmount,
            BigDecimal annualAmount,
            boolean enabled,
            boolean includedInCtc,
            String earningFrequency,
            String carryForwardOption) {
        this(
                id,
                componentId,
                componentCode,
                componentName,
                calculationType,
                value,
                percentageOf,
                monthlyAmount,
                annualAmount,
                enabled,
                includedInCtc,
                earningFrequency,
                carryForwardOption,
                false,
                null,
                null);
    }

    public SalaryComponentItemResponse(
            UUID id,
            UUID componentId,
            String componentCode,
            String componentName,
            CalculationType calculationType,
            BigDecimal value,
            PercentageOf percentageOf,
            BigDecimal monthlyAmount,
            BigDecimal annualAmount,
            boolean enabled,
            boolean includedInCtc) {
        this(
                id,
                componentId,
                componentCode,
                componentName,
                calculationType,
                value,
                percentageOf,
                monthlyAmount,
                annualAmount,
                enabled,
                includedInCtc,
                null,
                null);
    }
}
