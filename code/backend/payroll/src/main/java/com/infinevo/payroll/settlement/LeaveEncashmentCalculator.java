package com.infinevo.payroll.settlement;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Leave encashment on exit and its tax-free part (W-90.1). Pure arithmetic: no database, no clock.
 *
 * <p>Tax-free part for a non-government employee: the least of the amount received, the lifetime
 * ceiling less what earlier employers already exempted, ten months' average salary, and the cash value
 * of at most 30 days of leave per completed year of service. On death the whole amount is tax-free.
 */
public final class LeaveEncashmentCalculator {

    public static final BigDecimal LIFETIME_CEILING = new BigDecimal("2500000.00");
    private static final BigDecimal THIRTY = new BigDecimal("30");
    private static final BigDecimal TWENTY_SIX = new BigDecimal("26");
    private static final BigDecimal TEN = new BigDecimal("10");
    private static final BigDecimal ZERO = new BigDecimal("0.00");

    /** Unused days of one encashable leave type. */
    public record LeaveDays(UUID leaveTypeId, String leaveTypeCode, String leaveTypeName, BigDecimal days) {}

    /** One leave type valued at the day rate. */
    public record TypeAmount(
            UUID leaveTypeId, String leaveTypeCode, String leaveTypeName, BigDecimal days, BigDecimal amount) {}

    /**
     * @param averageMonthlySalary average Basic + DA of the ten months before exit
     * @param completedYears full years of service
     * @param exemptedEarlier leave encashment already taken tax-free from earlier employers
     * @param death the employment ended by death
     */
    public record ExemptionInput(
            BigDecimal averageMonthlySalary, int completedYears, BigDecimal exemptedEarlier, boolean death) {}

    public record Result(
            LeaveDayRate rateRule,
            BigDecimal dayRate,
            List<TypeAmount> types,
            BigDecimal totalDays,
            BigDecimal amount,
            BigDecimal ceilingLeft,
            BigDecimal tenMonthsSalary,
            BigDecimal thirtyDaysPerYearValue,
            BigDecimal taxExemptAmount,
            BigDecimal taxableAmount) {}

    private LeaveEncashmentCalculator() {}

    public static BigDecimal dayRate(LeaveDayRate rule, SettlementWages wages) {
        Objects.requireNonNull(rule, "rule must not be null");
        Objects.requireNonNull(wages, "wages must not be null");
        return switch (rule) {
            case BASIC_DA_30 -> wages.basicAndDa().divide(THIRTY, 2, RoundingMode.HALF_UP);
            case BASIC_DA_26 -> wages.basicAndDa().divide(TWENTY_SIX, 2, RoundingMode.HALF_UP);
            case GROSS_30 -> wages.gross().divide(THIRTY, 2, RoundingMode.HALF_UP);
        };
    }

    public static Result calculate(
            List<LeaveDays> leave, SettlementWages wages, LeaveDayRate rule, ExemptionInput exemption) {
        Objects.requireNonNull(leave, "leave must not be null");
        Objects.requireNonNull(exemption, "exemption must not be null");
        BigDecimal dayRate = dayRate(rule, wages);

        List<TypeAmount> types = new ArrayList<>();
        BigDecimal totalDays = BigDecimal.ZERO;
        BigDecimal amount = ZERO;
        for (LeaveDays item : leave) {
            BigDecimal days = item.days() == null ? BigDecimal.ZERO : item.days();
            if (days.signum() <= 0) {
                continue;
            }
            BigDecimal typeAmount = days.multiply(dayRate).setScale(2, RoundingMode.HALF_UP);
            types.add(new TypeAmount(item.leaveTypeId(), item.leaveTypeCode(), item.leaveTypeName(), days, typeAmount));
            totalDays = totalDays.add(days);
            amount = amount.add(typeAmount);
        }

        BigDecimal average = money(exemption.averageMonthlySalary());
        BigDecimal ceilingLeft =
                LIFETIME_CEILING.subtract(money(exemption.exemptedEarlier())).max(ZERO);
        BigDecimal tenMonths = average.multiply(TEN).setScale(2, RoundingMode.HALF_UP);
        BigDecimal daysAllowed =
                totalDays.min(THIRTY.multiply(BigDecimal.valueOf(Math.max(0, exemption.completedYears()))));
        BigDecimal thirtyPerYear = daysAllowed.multiply(average).divide(THIRTY, 2, RoundingMode.HALF_UP);

        BigDecimal exempt = exemption.death()
                ? amount
                : amount.min(ceilingLeft).min(tenMonths).min(thirtyPerYear).max(ZERO);
        exempt = exempt.setScale(2, RoundingMode.HALF_UP);
        BigDecimal taxable = amount.subtract(exempt).setScale(2, RoundingMode.HALF_UP);

        return new Result(
                rule,
                dayRate,
                List.copyOf(types),
                totalDays,
                amount,
                ceilingLeft,
                tenMonths,
                thirtyPerYear,
                exempt,
                taxable);
    }

    private static BigDecimal money(BigDecimal value) {
        if (value == null || value.signum() < 0) {
            return ZERO;
        }
        return value.setScale(2, RoundingMode.HALF_UP);
    }
}
