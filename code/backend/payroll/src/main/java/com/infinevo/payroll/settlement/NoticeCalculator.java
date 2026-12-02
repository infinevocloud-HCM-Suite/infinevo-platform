package com.infinevo.payroll.settlement;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * Notice pay and notice recovery (W-90.2). Pure arithmetic: no database, no clock.
 *
 * <p>Notice is counted from the day it was given to the last working day, both included. When fewer
 * days were served than required, the missing days are owed: by the employee when they resigned, by
 * the company when it ended the employment.
 */
public final class NoticeCalculator {

    private static final BigDecimal THIRTY = new BigDecimal("30");
    private static final BigDecimal ZERO = new BigDecimal("0.00");

    /** Who owes the missing notice days. */
    public enum Direction {
        /** Nothing is owed, or there is not enough to work it out. */
        NONE,
        /** The employee left early: recovered from the settlement. */
        RECOVERY,
        /** The company ended the employment early: paid in the settlement. */
        PAYOUT
    }

    public record Result(
            Direction direction,
            int requiredDays,
            int servedDays,
            int shortfallDays,
            NoticeDayRate rateRule,
            BigDecimal dayRate,
            BigDecimal amount,
            String note) {}

    private NoticeCalculator() {}

    public static BigDecimal dayRate(NoticeDayRate rule, SettlementWages wages) {
        Objects.requireNonNull(rule, "rule must not be null");
        Objects.requireNonNull(wages, "wages must not be null");
        return switch (rule) {
            case GROSS_30 -> wages.gross().divide(THIRTY, 2, RoundingMode.HALF_UP);
            case BASIC_30 -> wages.basic().divide(THIRTY, 2, RoundingMode.HALF_UP);
        };
    }

    /**
     * @param requiredDays notice the employment terms ask for; null or 0 means none
     * @param noticeGivenOn the resignation date, or the day the company gave notice; null when unknown
     */
    public static Result calculate(
            Integer requiredDays,
            LocalDate noticeGivenOn,
            LocalDate lastWorkingDay,
            SettlementReason reason,
            SettlementWages wages,
            NoticeDayRate rule) {
        Objects.requireNonNull(lastWorkingDay, "lastWorkingDay must not be null");
        Objects.requireNonNull(reason, "reason must not be null");
        BigDecimal dayRate = dayRate(rule, wages);
        int required = requiredDays == null ? 0 : Math.max(0, requiredDays);

        Direction owedBy =
                switch (reason) {
                    case RESIGNATION -> Direction.RECOVERY;
                    case TERMINATION -> Direction.PAYOUT;
                    case RETIREMENT, DEATH, DISABLEMENT -> Direction.NONE;
                };
        if (owedBy == Direction.NONE) {
            return none(required, 0, rule, dayRate, "No notice applies to this reason for leaving");
        }
        if (required == 0) {
            return none(required, 0, rule, dayRate, "The employee has no notice period set");
        }
        if (noticeGivenOn == null) {
            return none(required, 0, rule, dayRate, "No notice date is recorded, so notice was not worked out");
        }
        if (noticeGivenOn.isAfter(lastWorkingDay)) {
            throw new IllegalArgumentException("The notice date must not be after the last working day");
        }

        int served = (int) ChronoUnit.DAYS.between(noticeGivenOn, lastWorkingDay) + 1;
        int shortfall = Math.max(0, required - served);
        if (shortfall == 0) {
            return none(required, served, rule, dayRate, "The full notice was served");
        }
        BigDecimal amount = dayRate.multiply(BigDecimal.valueOf(shortfall)).setScale(2, RoundingMode.HALF_UP);
        return new Result(owedBy, required, served, shortfall, rule, dayRate, amount, null);
    }

    private static Result none(int required, int served, NoticeDayRate rule, BigDecimal dayRate, String note) {
        return new Result(Direction.NONE, required, served, 0, rule, dayRate, ZERO, note);
    }
}
