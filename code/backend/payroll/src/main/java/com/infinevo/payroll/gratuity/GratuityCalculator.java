package com.infinevo.payroll.gratuity;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.Period;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * Pure calculation engine for the Payment of Gratuity Act, 1972 and the gratuity tax exemption (W-91).
 *
 * <p>Service runs from the joining date to the exit date, both days included: the exit date is the
 * last working day.
 */
public final class GratuityCalculator {

    public static final BigDecimal STATUTORY_CEILING = new BigDecimal("2000000.00");
    /** Founder 2026-12-01: 4 years plus 240 days of the fifth year counts as 5 years. */
    static final int FIFTH_YEAR_QUALIFYING_DAYS = 240;

    private static final BigDecimal MULTIPLIER = new BigDecimal("15");
    private static final BigDecimal WORKING_DAYS_DIVISOR = new BigDecimal("26");
    private static final BigDecimal TWO = new BigDecimal("2");
    private static final int MIN_SERVICE_YEARS = 5;
    private static final BigDecimal ZERO = new BigDecimal("0.00");

    public record Result(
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

    private GratuityCalculator() {}

    /**
     * Computes eligibility, the formula amount, the statutory ceiling and the tax split.
     *
     * @param monthlyGross the monthly gross of the salary in force on the exit date; used only by
     *     {@link GratuityWageBase#BASIC_DA_MIN_HALF_GROSS}
     */
    public static Result calculate(
            LocalDate joiningDate,
            LocalDate exitDate,
            GratuityReason reason,
            GratuityWageBase wageBase,
            BigDecimal lastDrawnBasic,
            BigDecimal lastDrawnDa,
            BigDecimal monthlyGross) {
        return calculate(joiningDate, exitDate, reason, wageBase, lastDrawnBasic, lastDrawnDa, monthlyGross, null);
    }

    /**
     * Overload taking the amount actually paid, for the taxable excess when an employer pays more than
     * the Act requires.
     */
    static Result calculate(
            LocalDate joiningDate,
            LocalDate exitDate,
            GratuityReason reason,
            GratuityWageBase wageBase,
            BigDecimal lastDrawnBasic,
            BigDecimal lastDrawnDa,
            BigDecimal monthlyGross,
            BigDecimal actualGratuityPaidOverride) {
        Objects.requireNonNull(joiningDate, "joiningDate must not be null");
        Objects.requireNonNull(exitDate, "exitDate must not be null");
        Objects.requireNonNull(reason, "reason must not be null");
        Objects.requireNonNull(wageBase, "wageBase must not be null");
        if (exitDate.isBefore(joiningDate)) {
            throw new IllegalArgumentException("exitDate must not be before joiningDate");
        }

        BigDecimal basic = normalizeMoney(lastDrawnBasic);
        BigDecimal da = normalizeMoney(lastDrawnDa);
        BigDecimal gross = normalizeMoney(monthlyGross);
        BigDecimal wage = gratuityWage(wageBase, basic, da, gross);
        boolean exemptFrom5YrRule = reason.isExemptFrom5YrRule();

        // The exit date is the last day worked, so service ends the day after it.
        LocalDate serviceEnd = exitDate.plusDays(1);
        Period servicePeriod = Period.between(joiningDate, serviceEnd);
        boolean eligible = exemptFrom5YrRule || meetsFiveYearRule(joiningDate, serviceEnd, servicePeriod);
        int completedYears = roundCompletedYears(servicePeriod);

        if (!eligible || completedYears <= 0) {
            return new Result(
                    eligible,
                    exemptFrom5YrRule,
                    completedYears,
                    wageBase,
                    basic,
                    da,
                    gross,
                    wage,
                    ZERO,
                    STATUTORY_CEILING,
                    ZERO,
                    ZERO,
                    ZERO);
        }

        BigDecimal calculatedAmount = MULTIPLIER
                .multiply(wage)
                .multiply(BigDecimal.valueOf(completedYears))
                .divide(WORKING_DAYS_DIVISOR, 2, RoundingMode.HALF_UP);

        BigDecimal grossPayable = actualGratuityPaidOverride != null
                ? normalizeMoney(actualGratuityPaidOverride)
                : calculatedAmount.min(STATUTORY_CEILING).setScale(2, RoundingMode.HALF_UP);

        // Exempt: the least of (1) the amount received, (2) the ceiling, (3) the formula amount.
        BigDecimal taxExemptAmount =
                grossPayable.min(STATUTORY_CEILING).min(calculatedAmount).setScale(2, RoundingMode.HALF_UP);
        BigDecimal taxableAmount =
                grossPayable.subtract(taxExemptAmount).max(ZERO).setScale(2, RoundingMode.HALF_UP);

        return new Result(
                true,
                exemptFrom5YrRule,
                completedYears,
                wageBase,
                basic,
                da,
                gross,
                wage,
                calculatedAmount,
                STATUTORY_CEILING,
                grossPayable,
                taxExemptAmount,
                taxableAmount);
    }

    /** Five full years, or four full years plus {@value #FIFTH_YEAR_QUALIFYING_DAYS} days of the fifth. */
    static boolean meetsFiveYearRule(LocalDate joiningDate, LocalDate serviceEnd, Period servicePeriod) {
        if (servicePeriod.getYears() >= MIN_SERVICE_YEARS) {
            return true;
        }
        if (servicePeriod.getYears() < MIN_SERVICE_YEARS - 1) {
            return false;
        }
        long daysIntoFifthYear = ChronoUnit.DAYS.between(joiningDate.plusYears(MIN_SERVICE_YEARS - 1), serviceEnd);
        return daysIntoFifthYear >= FIFTH_YEAR_QUALIFYING_DAYS;
    }

    /**
     * A part of a year over six months counts as a full year; six months or less is dropped.
     */
    static int roundCompletedYears(Period servicePeriod) {
        int years = servicePeriod.getYears();
        int months = servicePeriod.getMonths();
        int days = servicePeriod.getDays();
        if (months > 6 || (months == 6 && days > 0)) {
            return years + 1;
        }
        return years;
    }

    static BigDecimal gratuityWage(GratuityWageBase wageBase, BigDecimal basic, BigDecimal da, BigDecimal gross) {
        BigDecimal basicAndDa = basic.add(da);
        if (wageBase == GratuityWageBase.BASIC_DA_MIN_HALF_GROSS) {
            BigDecimal halfGross = gross.divide(TWO, 2, RoundingMode.HALF_UP);
            return basicAndDa.max(halfGross);
        }
        return basicAndDa;
    }

    private static BigDecimal normalizeMoney(BigDecimal value) {
        if (value == null) {
            return ZERO;
        }
        if (value.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("Monetary amount must not be negative");
        }
        return value.setScale(2, RoundingMode.HALF_UP);
    }
}
