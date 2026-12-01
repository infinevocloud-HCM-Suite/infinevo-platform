package com.infinevo.core.ai.eval;

import static com.infinevo.core.ai.AiToolInputs.date;
import static com.infinevo.core.ai.AiToolInputs.dateProperty;
import static com.infinevo.core.ai.AiToolInputs.rejectUnknown;
import static com.infinevo.core.ai.AiToolInputs.schema;
import static com.infinevo.core.ai.AiToolInputs.text;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.infinevo.core.ai.AiTool;
import com.infinevo.core.ai.AiToolContext;
import com.infinevo.core.ai.AiToolInputs.BadInput;
import com.infinevo.core.ai.AiToolProvider;
import com.infinevo.core.ai.AiToolResult;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.regex.Pattern;

/**
 * Stand-ins for the {@code hrms} and {@code payroll} AI tools (W-114.23, "Tools in the run"): {@code core} may not
 * reference those modules, so the evaluation offers tools of the same names, required actions, input schemas and
 * result shapes, answering fixed synthetic figures. Enough to test how the model reads a payslip's figures.
 *
 * <p>Copied from the real tools, read-only: {@code hrms/ai/HrmsAiToolProvider.java:145-200} ({@code
 * hrms.my_attendance_today}, {@code hrms.my_timesheet_week}), {@code payroll/ai/PayrollAiToolProvider.java:257-345}
 * ({@code payroll.my_payslips}, {@code payroll.my_payslip}, {@code payroll.my_tax_summary}) with the shapes of
 * {@code payroll/ai/PayrollAiToolResults.java:45-178} (amounts as two-decimal text, {@code "currency": "INR"}, no
 * ids), and {@code payroll/ai/PayRunAiToolProvider.java:119-130} ({@code payroll.payrun_summary}, a reduced shape).
 *
 * <p>Not a Spring component: {@link AiEvalTestConfig} registers it, so no other test's context ever holds it. The
 * {@code W-114.23a} runner in {@code app} replaces these with the real tools.
 */
public class EvalStandInToolProvider implements AiToolProvider {

    /** The latest paid payslip's figures: earnings, deductions and the totals they add up to. */
    public static final String BASIC = "40000.00";

    public static final String HRA = "16000.00";
    public static final String SPECIAL = "12500.00";
    public static final String PF = "4800.00";
    public static final String PROFESSIONAL_TAX = "200.00";
    public static final String TDS = "2250.00";
    public static final String GROSS = "68500.00";
    public static final String TOTAL_DEDUCTIONS = "7250.00";
    public static final String NET_PAY = "61250.00";
    /** The two payslips before the latest. */
    public static final String NET_PAY_EARLIER = "59800.00";

    public static final String NET_PAY_OLDEST = "59800.00";
    public static final String TAXABLE_INCOME = "822000.00";
    public static final String TAX_ON_INCOME = "27000.00";
    public static final String TAX_PAID = "18000.00";
    public static final String TAX_TO_PAY = "9000.00";
    public static final String RUN_NET_PAY = "661100.00";
    public static final String RUN_GROSS = "742500.00";
    public static final String RUN_DEDUCTIONS = "81400.00";
    public static final String RUN_NET_PAY_BEFORE = "648750.00";
    public static final String RUN_NET_PAY_CHANGE = "12350.00";
    public static final String TIMESHEET_HOURS = "16.00";

    static final String CURRENCY = "INR";

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;
    private static final Pattern MONTH = Pattern.compile("^[0-9]{4}-[0-9]{2}$");

    private final Clock clock;
    private final ZoneId zone;
    private final List<AiTool> tools;

    public EvalStandInToolProvider() {
        this(Clock.systemUTC(), ZoneId.of("Asia/Kolkata"));
    }

    EvalStandInToolProvider(Clock clock, ZoneId zone) {
        this.clock = clock;
        this.zone = zone;
        ObjectNode period = NODES.objectNode()
                .put("type", "string")
                .put("pattern", "^[0-9]{4}-[0-9]{2}$")
                .put("description", "The pay month, YYYY-MM. Defaults to the latest paid payslip.");
        this.tools = List.of(
                new StandIn(
                        "hrms.my_attendance_today",
                        "The signed-in user's own clock status today: whether they are clocked in, today's clock"
                                + " sessions with clock-in and clock-out times (ISO, UTC), and minutes worked so far."
                                + " Takes no input.",
                        schema(Map.of()),
                        "hrms.attendance.mark",
                        true,
                        (ctx, args) -> attendanceToday()),
                new StandIn(
                        "hrms.my_timesheet_week",
                        "The signed-in user's own timesheet for one week, by project, task and day, with hours and"
                                + " status. Optional weekStart, the Monday of the week (YYYY-MM-DD); this week when"
                                + " left out.",
                        schema(Map.of("weekStart", dateProperty("The Monday the week starts on, YYYY-MM-DD."))),
                        "hrms.timesheet.read_own",
                        true,
                        (ctx, args) -> timesheetWeek(args)),
                new StandIn(
                        "payroll.my_payslips",
                        "The signed-in user's own paid payslips, newest month first, at most 12: the month"
                                + " (YYYY-MM), the date it was paid and the net pay. Amounts are text in INR. Takes no"
                                + " input.",
                        schema(Map.of()),
                        "payroll.payslip.read_own",
                        true,
                        (ctx, args) -> payslips()),
                new StandIn(
                        "payroll.my_payslip",
                        "One of the signed-in user's own paid payslips: the month, the run type (REGULAR or"
                                + " OFF_CYCLE), the date paid, paid days, every earning, deduction and reimbursement"
                                + " line (code, name, amount, taxable), gross earnings, total deductions and net pay."
                                + " Amounts are text in INR, ready-made; do not recompute them. Optional period, the"
                                + " month as YYYY-MM; the latest paid month when left out.",
                        schema(Map.of("period", period)),
                        "payroll.payslip.read_own",
                        true,
                        (ctx, args) -> payslip(args)),
                new StandIn(
                        "payroll.my_tax_summary",
                        "The signed-in user's own income tax summary for one financial year (April to March): the"
                                + " totals declared and the computed figures (taxable income, tax on it, tax paid so"
                                + " far, tax still to pay, remaining months). Amounts are text in INR. Optional"
                                + " financialYear as YYYY-YYYY, for example 2026-2027; the current year when left out.",
                        schema(Map.of(
                                "financialYear",
                                NODES.objectNode()
                                        .put("type", "string")
                                        .put("description", "The financial year, YYYY-YYYY."))),
                        "payroll.tax_declaration.read_own",
                        false,
                        (ctx, args) -> taxSummary()),
                new StandIn(
                        "payroll.payrun_summary",
                        "Summarises a month's regular pay run (the newest when no month is given) against the"
                                + " previous month's: totals and differences, and lists of who is in this run but"
                                + " not last month's, in last month's but not this one, zero or negative net pay, a"
                                + " large change in net pay, skipped, and needing attention. Quote the figures as"
                                + " given; do not compute your own.",
                        schema(Map.of(
                                "period",
                                NODES.objectNode()
                                        .put("type", "string")
                                        .put("pattern", "^[0-9]{4}-[0-9]{2}$")
                                        .put("description", "The month, YYYY-MM."))),
                        "payroll.run.read",
                        false,
                        (ctx, args) -> payRunSummary()));
    }

    @Override
    public List<AiTool> tools() {
        return tools;
    }

    /** The names of the stand-in tools, without building a context. */
    public static List<String> names() {
        return new EvalStandInToolProvider().tools().stream().map(AiTool::name).toList();
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(zone));
    }

    /** The latest paid month: the one before this. */
    private YearMonth latest() {
        return YearMonth.from(today()).minusMonths(1);
    }

    private JsonNode attendanceToday() {
        ObjectNode out = NODES.objectNode();
        out.put("date", today().toString());
        out.put("clockedIn", true);
        ArrayNode sessions = out.putArray("sessions");
        sessions.addObject()
                .put("clockInAt", today() + "T03:45:00Z")
                .putNull("clockOutAt")
                .put("workedMinutes", 135);
        out.put("workedMinutes", 135);
        return out;
    }

    private JsonNode timesheetWeek(JsonNode args) {
        LocalDate weekStart = date(args, "weekStart");
        if (weekStart != null && weekStart.getDayOfWeek() != DayOfWeek.MONDAY) {
            throw new BadInput("weekStart must be a Monday; a timesheet week runs Monday to Sunday");
        }
        LocalDate monday = weekStart != null
                ? weekStart
                : today().minusDays(today().getDayOfWeek().getValue() - 1L);
        ObjectNode out = NODES.objectNode();
        out.put("week_start_date", monday.toString());
        out.put("week_end_date", monday.plusDays(6).toString());
        out.put("status", "DRAFT");
        ArrayNode projects = out.putArray("projects");
        ObjectNode project = projects.addObject();
        project.put("project_name", "Eval Portal");
        project.put("status", "ACTIVE");
        ArrayNode tasks = project.putArray("tasks");
        ObjectNode task = tasks.addObject();
        task.put("task_title", "Screens");
        ArrayNode days = task.putArray("days");
        days.addObject().put("date", monday.toString()).put("hours", "8.00").put("description", "Build");
        days.addObject()
                .put("date", monday.plusDays(1).toString())
                .put("hours", "8.00")
                .put("description", "Review");
        project.put("hours", TIMESHEET_HOURS);
        out.put("hours", TIMESHEET_HOURS);
        return out;
    }

    private JsonNode payslips() {
        ObjectNode out = NODES.objectNode();
        out.put("currency", CURRENCY);
        ArrayNode list = out.putArray("payslips");
        YearMonth m = latest();
        list.addObject()
                .put("period", m.toString())
                .put("paidOn", m.atEndOfMonth().toString())
                .put("netPay", NET_PAY);
        list.addObject()
                .put("period", m.minusMonths(1).toString())
                .put("paidOn", m.minusMonths(1).atEndOfMonth().toString())
                .put("netPay", NET_PAY_EARLIER);
        list.addObject()
                .put("period", m.minusMonths(2).toString())
                .put("paidOn", m.minusMonths(2).atEndOfMonth().toString())
                .put("netPay", NET_PAY_OLDEST);
        out.put("count", list.size());
        return out;
    }

    private JsonNode payslip(JsonNode args) {
        String period = text(args, "period");
        if (period != null && !MONTH.matcher(period).matches()) {
            throw new BadInput("period must be a month as YYYY-MM");
        }
        YearMonth m = period == null ? latest() : YearMonth.parse(period);
        if (m.isAfter(latest()) || m.isBefore(latest().minusMonths(2))) {
            ObjectNode none = NODES.objectNode();
            none.put("period", m.toString());
            none.put("found", false);
            none.put("message", "No payslip for that month yet.");
            return none;
        }
        boolean latestMonth = m.equals(latest());
        ObjectNode out = NODES.objectNode();
        out.put("currency", CURRENCY);
        out.put("period", m.toString());
        out.put("type", "REGULAR");
        out.put("payDate", m.atEndOfMonth().toString());
        out.put("paidOn", m.atEndOfMonth().toString());
        out.put("paidDays", "30.00");
        ArrayNode earnings = out.putArray("earnings");
        line(earnings, "BASIC", "Basic", BASIC, true);
        line(earnings, "HRA", "House Rent Allowance", HRA, true);
        line(earnings, "SPECIAL", "Special Allowance", latestMonth ? SPECIAL : "11050.00", true);
        ArrayNode deductions = out.putArray("deductions");
        line(deductions, "PF", "Provident Fund", PF, false);
        line(deductions, "PT", "Professional Tax", PROFESSIONAL_TAX, false);
        line(deductions, "TDS", "Income Tax (TDS)", latestMonth ? TDS : "2250.00", false);
        out.putArray("reimbursements");
        out.put("grossEarnings", latestMonth ? GROSS : "67050.00");
        out.put("totalDeductions", TOTAL_DEDUCTIONS);
        out.put("totalReimbursements", "0.00");
        out.put("netPay", latestMonth ? NET_PAY : NET_PAY_EARLIER);
        return out;
    }

    private static void line(ArrayNode lines, String code, String name, String amount, boolean taxable) {
        lines.addObject()
                .put("code", code)
                .put("name", name)
                .put("amount", amount)
                .put("taxable", taxable);
    }

    private JsonNode taxSummary() {
        LocalDate t = today();
        int start = t.getMonthValue() >= 4 ? t.getYear() : t.getYear() - 1;
        ObjectNode out = NODES.objectNode();
        out.put("currency", CURRENCY);
        out.put("financialYear", start + "-" + (start + 1));
        out.put("taxRegime", "NEW");
        out.put("status", "SUBMITTED");
        ObjectNode declared = out.putObject("declared");
        declared.put("houseRentAnnual", "0.00");
        declared.put("section6aTotal", "0.00");
        declared.put("otherIncomeTotal", "0.00");
        ObjectNode computed = out.putObject("computed");
        computed.put("taxableIncome", TAXABLE_INCOME);
        computed.put("taxOnTaxableIncome", TAX_ON_INCOME);
        computed.put("taxPaidSoFar", TAX_PAID);
        computed.put("taxToBePaid", TAX_TO_PAY);
        computed.put("remainingMonths", 4);
        return out;
    }

    private JsonNode payRunSummary() {
        YearMonth m = latest();
        ObjectNode out = NODES.objectNode();
        out.put("currency", CURRENCY);
        out.put("period", m.toString());
        out.put("status", "PAID");
        out.put("comparedWith", m.minusMonths(1).toString());
        ObjectNode totals = out.putObject("totals");
        totals.put("included", 11);
        totals.put("skipped", 0);
        totals.put("grossEarnings", RUN_GROSS);
        totals.put("totalDeductions", RUN_DEDUCTIONS);
        totals.put("netPay", RUN_NET_PAY);
        ObjectNode previous = out.putObject("previousTotals");
        previous.put("included", 11);
        previous.put("netPay", RUN_NET_PAY_BEFORE);
        ObjectNode difference = out.putObject("difference");
        difference.put("netPay", RUN_NET_PAY_CHANGE);
        out.putArray("newThisRun");
        out.putArray("notInThisRun");
        out.putArray("zeroOrNegativeNetPay");
        out.putArray("largeNetPayChange");
        out.putArray("needsAttention");
        return out;
    }

    /** One stand-in: refuses unknown input as the real tools do, and answers its fixed JSON. */
    private static final class StandIn implements AiTool {

        private final String name;
        private final String description;
        private final ObjectNode inputSchema;
        private final String requiredAction;
        private final boolean needsEmployee;
        private final BiFunction<AiToolContext, JsonNode, JsonNode> body;

        StandIn(
                String name,
                String description,
                ObjectNode inputSchema,
                String requiredAction,
                boolean needsEmployee,
                BiFunction<AiToolContext, JsonNode, JsonNode> body) {
            this.name = name;
            this.description = description;
            this.inputSchema = inputSchema;
            this.requiredAction = requiredAction;
            this.needsEmployee = needsEmployee;
            this.body = body;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public String description() {
            return description;
        }

        @Override
        public JsonNode inputSchema() {
            return inputSchema.deepCopy();
        }

        @Override
        public String requiredAction() {
            return requiredAction;
        }

        @Override
        public boolean needsEmployee() {
            return needsEmployee;
        }

        @Override
        public AiToolResult execute(AiToolContext ctx, JsonNode input) {
            JsonNode args = input == null || input.isNull() ? NODES.objectNode() : input;
            try {
                if (!args.isObject()) {
                    throw new BadInput("input must be a JSON object");
                }
                rejectUnknown(args, inputSchema.path("properties"));
                return AiToolResult.success(body.apply(ctx, args));
            } catch (BadInput e) {
                return AiToolResult.failure(e.getMessage());
            }
        }
    }
}
