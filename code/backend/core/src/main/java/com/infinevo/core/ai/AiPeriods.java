package com.infinevo.core.ai;

import static com.infinevo.core.ai.AiToolInputs.date;
import static com.infinevo.core.ai.AiToolInputs.dateProperty;
import static com.infinevo.core.ai.AiToolInputs.enumProperty;
import static com.infinevo.core.ai.AiToolInputs.enumValue;
import static com.infinevo.core.ai.AiToolInputs.text;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.infinevo.core.ai.AiToolInputs.BadInput;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * How a list tool takes its period (D-174): the app, not the model, turns "this quarter" or "last month" into two
 * dates. A tool adds {@link #properties()} to its input schema and reads the range with {@link #resolve}.
 *
 * <p>Three ways to give a period; when more than one is given the most exact wins: {@code from} and {@code to}, then
 * {@code month}, then {@code period}. With none it is this month. A quarter is three calendar months (January to
 * March, April to June, July to September, October to December) - the same months whether the year is counted from
 * January or from April. The financial year runs from 1 April to 31 March.
 */
public final class AiPeriods {

    /** The periods the app works out from today's date. */
    public enum Named {
        THIS_MONTH,
        LAST_MONTH,
        THIS_QUARTER,
        LAST_QUARTER,
        THIS_FINANCIAL_YEAR,
        LAST_FINANCIAL_YEAR
    }

    /** Both ends are part of the period. */
    public record Range(LocalDate from, LocalDate to) {

        /** The month when the range is exactly one calendar month, else {@code null}. */
        public YearMonth singleMonth() {
            YearMonth month = YearMonth.from(from);
            return from.equals(month.atDay(1)) && to.equals(month.atEndOfMonth()) ? month : null;
        }
    }

    /** The longest period a tool reads at once: a year, leap day included. */
    public static final int MAX_DAYS = 366;

    static final int FINANCIAL_YEAR_FIRST_MONTH = 4;

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private AiPeriods() {}

    /** The four input properties, for a tool's schema. */
    public static Map<String, ObjectNode> properties() {
        Map<String, ObjectNode> properties = new LinkedHashMap<>();
        properties.put(
                "period",
                enumProperty(
                        "A period worked out from today's date. Use this for \"this quarter\", \"last month\","
                                + " \"this financial year\" and the like - one call covers the whole period."
                                + " Default THIS_MONTH.",
                        List.of(
                                Named.THIS_MONTH.name(),
                                Named.LAST_MONTH.name(),
                                Named.THIS_QUARTER.name(),
                                Named.LAST_QUARTER.name(),
                                Named.THIS_FINANCIAL_YEAR.name(),
                                Named.LAST_FINANCIAL_YEAR.name())));
        properties.put(
                "month",
                NODES.objectNode()
                        .put("type", "string")
                        .put("pattern", "^[0-9]{4}-[0-9]{2}$")
                        .put("description", "One named month, YYYY-MM."));
        properties.put(
                "from",
                dateProperty("First day of any other period, YYYY-MM-DD. Give it together with to; at most " + MAX_DAYS
                        + " days."));
        properties.put("to", dateProperty("Last day of that period, YYYY-MM-DD."));
        return properties;
    }

    /** The period {@code args} ask for, as of {@code today} in the customer's time zone. */
    public static Range resolve(JsonNode args, LocalDate today) {
        LocalDate from = date(args, "from");
        LocalDate to = date(args, "to");
        if (from != null || to != null) {
            if (from == null || to == null) {
                throw new BadInput("from and to go together: give both, or use period or month");
            }
            if (to.isBefore(from)) {
                throw new BadInput("to must be on or after from");
            }
            if (ChronoUnit.DAYS.between(from, to) >= MAX_DAYS) {
                throw new BadInput("the period can be at most " + MAX_DAYS + " days");
            }
            return new Range(from, to);
        }
        String month = text(args, "month");
        if (month != null) {
            try {
                return month(YearMonth.parse(month.trim()));
            } catch (DateTimeParseException e) {
                throw new BadInput("month must be YYYY-MM");
            }
        }
        Named named = enumValue(args, "period", Named.class);
        return named(named == null ? Named.THIS_MONTH : named, today);
    }

    /** A named period as of {@code today}. */
    public static Range named(Named named, LocalDate today) {
        YearMonth now = YearMonth.from(today);
        return switch (named) {
            case THIS_MONTH -> month(now);
            case LAST_MONTH -> month(now.minusMonths(1));
            case THIS_QUARTER -> quarter(now);
            case LAST_QUARTER -> quarter(now.minusMonths(3));
            case THIS_FINANCIAL_YEAR -> financialYear(now);
            case LAST_FINANCIAL_YEAR -> financialYear(now.minusYears(1));
        };
    }

    private static Range month(YearMonth month) {
        return new Range(month.atDay(1), month.atEndOfMonth());
    }

    private static Range quarter(YearMonth in) {
        YearMonth first = in.withMonth((in.getMonthValue() - 1) / 3 * 3 + 1);
        return new Range(first.atDay(1), first.plusMonths(2).atEndOfMonth());
    }

    private static Range financialYear(YearMonth in) {
        int startYear = in.getMonthValue() >= FINANCIAL_YEAR_FIRST_MONTH ? in.getYear() : in.getYear() - 1;
        YearMonth first = YearMonth.of(startYear, FINANCIAL_YEAR_FIRST_MONTH);
        return new Range(first.atDay(1), first.plusMonths(11).atEndOfMonth());
    }
}
