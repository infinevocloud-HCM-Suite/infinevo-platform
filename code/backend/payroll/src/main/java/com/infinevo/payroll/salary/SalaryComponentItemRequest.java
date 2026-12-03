package com.infinevo.payroll.salary;

import com.infinevo.payroll.component.CalculationType;
import com.infinevo.payroll.component.PercentageOf;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Request DTO for allocating a salary component within a CTC version (W-26.2).
 *
 * <p>{@code balancing} marks the one earning whose amount the server computes so the in-CTC total
 * equals the CTC exactly (W-75.1); {@code null} means {@code false}. Its sent {@code value} is ignored.
 *
 * <p>W-124.1, a variable earning paid quarterly, half-yearly or yearly only: {@code payouts} are the
 * months it pays and the amount each (its annual amount is their sum; {@code value} is then ignored);
 * {@code includedInCtc} overrides the component's in-CTC setting for this employee. Both may be null.
 *
 * <p>W-124.2: {@code upToAmount} is the most a variable line can pay in a year ("Up to ₹X, based on
 * performance"); null shows no note.
 */
public record SalaryComponentItemRequest(
        UUID componentId,
        CalculationType calculationType,
        BigDecimal value,
        PercentageOf percentageOf,
        Boolean enabled,
        String earningFrequency,
        String carryForwardOption,
        Boolean balancing,
        List<PayoutMonth> payouts,
        Boolean includedInCtc,
        BigDecimal upToAmount) {

    public SalaryComponentItemRequest(
            UUID componentId,
            CalculationType calculationType,
            BigDecimal value,
            PercentageOf percentageOf,
            Boolean enabled,
            String earningFrequency,
            String carryForwardOption,
            Boolean balancing,
            List<PayoutMonth> payouts,
            Boolean includedInCtc) {
        this(
                componentId,
                calculationType,
                value,
                percentageOf,
                enabled,
                earningFrequency,
                carryForwardOption,
                balancing,
                payouts,
                includedInCtc,
                null);
    }

    public SalaryComponentItemRequest(
            UUID componentId,
            CalculationType calculationType,
            BigDecimal value,
            PercentageOf percentageOf,
            Boolean enabled,
            String earningFrequency,
            String carryForwardOption,
            Boolean balancing) {
        this(
                componentId,
                calculationType,
                value,
                percentageOf,
                enabled,
                earningFrequency,
                carryForwardOption,
                balancing,
                null,
                null);
    }

    public SalaryComponentItemRequest(
            UUID componentId,
            CalculationType calculationType,
            BigDecimal value,
            PercentageOf percentageOf,
            Boolean enabled,
            String earningFrequency,
            String carryForwardOption) {
        this(componentId, calculationType, value, percentageOf, enabled, earningFrequency, carryForwardOption, null);
    }
}
