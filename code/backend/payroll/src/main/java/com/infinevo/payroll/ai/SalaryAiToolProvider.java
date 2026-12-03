package com.infinevo.payroll.ai;

import static com.infinevo.core.ai.AiToolInputs.date;
import static com.infinevo.core.ai.AiToolInputs.rejectUnknown;
import static com.infinevo.core.ai.AiToolInputs.schema;
import static com.infinevo.core.ai.AiToolInputs.text;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.infinevo.core.ai.AiProposedAction;
import com.infinevo.core.ai.AiTool;
import com.infinevo.core.ai.AiToolContext;
import com.infinevo.core.ai.AiToolInputs;
import com.infinevo.core.ai.AiToolInputs.BadInput;
import com.infinevo.core.ai.AiToolProvider;
import com.infinevo.core.ai.AiToolResult;
import com.infinevo.core.ai.action.AiActionProposals;
import com.infinevo.core.ai.action.NamedEmployee;
import com.infinevo.core.employee.EmployeeQueryService;
import com.infinevo.core.employee.EmployeeSummaryResponse;
import com.infinevo.core.letter.LetterErrors;
import com.infinevo.core.letter.LetterIssueExecutor;
import com.infinevo.core.letter.LetterIssueRequest;
import com.infinevo.core.letter.LetterIssueResponse;
import com.infinevo.core.letter.LetterIssueService;
import com.infinevo.core.letter.LetterSendExecutor;
import com.infinevo.core.letter.LetterTemplateResponse;
import com.infinevo.core.letter.LetterTemplateService;
import com.infinevo.core.letter.LetterType;
import com.infinevo.payroll.salary.BonusPayoutService;
import com.infinevo.payroll.salary.EmployeeSalaryService;
import com.infinevo.payroll.salary.PayoutMonth;
import com.infinevo.payroll.salary.SalaryComponentItemResponse;
import com.infinevo.payroll.salary.SalaryVersionResponse;
import com.infinevo.shared.authz.PermissionService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.Month;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.time.format.TextStyle;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

/**
 * The AI helper's part of variable pay in salary revision (W-124.5): five tools.
 *
 * <ul>
 *   <li>{@code payroll.explain_salary_revision} - one salary version against the one before it: CTC, the change and
 *       each component that moved ({@code payroll.salary.read}).
 *   <li>{@code payroll.variable_pay_status} - the Variable pay card in words: each payout month planned, to pay, paid
 *       ({@code payroll.salary.read}).
 *   <li>{@code payroll.propose_bonus_month_change} - proposes what one payout month pays; carried out on Confirm by
 *       {@link BonusPayoutSetExecutor} ({@code payroll.salary.manage}).
 *   <li>{@code payroll.propose_salary_letter} and {@code payroll.propose_salary_letter_email} - propose issuing the
 *       salary revision letter and emailing its link; carried out on Confirm by core's {@link LetterIssueExecutor}
 *       and {@link LetterSendExecutor} ({@code core.letter.issue}).
 * </ul>
 *
 * <p>No tool here makes or changes a salary version, touches a pay run, or changes a month a run has approved or
 * paid. A person is found only by a caller who may search employees ({@link NamedEmployee}). No answer carries an id.
 */
@Component
public class SalaryAiToolProvider implements AiToolProvider {

    static final String TOOL_EXPLAIN = "payroll.explain_salary_revision";
    static final String TOOL_VARIABLE = "payroll.variable_pay_status";
    static final String TOOL_BONUS_CHANGE = "payroll.propose_bonus_month_change";
    static final String TOOL_LETTER = "payroll.propose_salary_letter";
    static final String TOOL_LETTER_EMAIL = "payroll.propose_salary_letter_email";

    static final String READ = "payroll.salary.read";
    static final String MANAGE = BonusPayoutSetExecutor.MANAGE;
    static final String LETTER_ISSUE = "core.letter.issue";

    static final String NO_SALARY = "This employee has no salary set up yet.";
    static final String NO_VERSION_ON = "This employee has no salary version from ";
    static final String NO_VARIABLE = "This employee has no variable pay paid in set months in that year.";
    static final String NO_TEMPLATE = "There is no salary revision letter template yet. Add one in Settings, Letter"
            + " templates (New template gives a first draft).";
    static final String NO_LETTER =
            "No salary revision letter has been issued for this version yet. Ask to issue" + " it first.";
    static final String SERVICE_FAILED = "The Payroll service could not answer just now. Try again later.";
    static final String NOT_ALLOWED = "Not available: the signed-in user is not allowed to see this";
    static final String SCREEN_NOTE = "Open the employee and the Salary tab.";
    static final String NO_SALARY_READ = "The salary revision letter is about a salary version, and you may not read"
            + " salaries. Ask a payroll officer, or an administrator for salary access.";

    static final String HOW_TO = "How it is done on the screens: the employee's Salary tab, Revise salary. A variable"
            + " earning paid quarterly, half-yearly or yearly has its own payout months and an amount for each; months a"
            + " pay run has already paid this year are locked, and a new yearly total is shared over the months still to"
            + " pay. The Variable pay card on the Salary tab shows each month planned, to pay and paid; Change sets what"
            + " one month pays without a new version (CTC keeps the plan). Letter on a version issues the salary"
            + " revision letter.";

    private static final Logger log = LoggerFactory.getLogger(SalaryAiToolProvider.class);
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final EmployeeSalaryService salaries;
    private final BonusPayoutService bonuses;
    private final EmployeeQueryService employees;
    private final LetterTemplateService letterTemplates;
    private final LetterIssueService letters;
    private final AiActionProposals proposals;
    private final PermissionService permissions;
    private final List<AiTool> tools;

    public SalaryAiToolProvider(
            EmployeeSalaryService salaries,
            BonusPayoutService bonuses,
            EmployeeQueryService employees,
            LetterTemplateService letterTemplates,
            LetterIssueService letters,
            AiActionProposals proposals,
            PermissionService permissions) {
        this.salaries = Objects.requireNonNull(salaries, "salaries must not be null");
        this.bonuses = Objects.requireNonNull(bonuses, "bonuses must not be null");
        this.employees = Objects.requireNonNull(employees, "employees must not be null");
        this.letterTemplates = Objects.requireNonNull(letterTemplates, "letterTemplates must not be null");
        this.letters = Objects.requireNonNull(letters, "letters must not be null");
        this.proposals = Objects.requireNonNull(proposals, "proposals must not be null");
        this.permissions = Objects.requireNonNull(permissions, "permissions must not be null");
        this.tools = List.of(new Explain(), new Variable(), new BonusChange(), new Letter(), new LetterEmail());
    }

    @Override
    public List<AiTool> tools() {
        return tools;
    }

    private static ObjectNode employeeProperty() {
        return NODES.objectNode()
                .put("type", "string")
                .put("maxLength", 128)
                .put("description", "The employee number, or the employee's full name.");
    }

    private static ObjectNode effectiveFromProperty() {
        return AiToolInputs.dateProperty(
                "The date the salary version starts, as YYYY-MM-DD. Leave out for the latest" + " version.");
    }

    private static ObjectNode stringProperty(String description, int max) {
        return NODES.objectNode().put("type", "string").put("maxLength", max).put("description", description);
    }

    // ── payroll.explain_salary_revision

    private final class Explain implements AiTool {

        private final ObjectNode inputSchema =
                schema(Map.of("employee", employeeProperty(), "effectiveFrom", effectiveFromProperty()), "employee");

        @Override
        public String name() {
            return TOOL_EXPLAIN;
        }

        @Override
        public String description() {
            return "Explains a named employee's salary revision: the new CTC against the previous one, the change in"
                    + " rupees and per cent, each component that went up, down, in or out, and the variable pay with its"
                    + " months and any 'up to' amount. The latest version unless a start date is given. For 'why did"
                    + " <name>'s salary change', 'explain <name>'s revision', 'what is <name>'s CTC'. " + HOW_TO;
        }

        @Override
        public JsonNode inputSchema() {
            return inputSchema.deepCopy();
        }

        @Override
        public String requiredAction() {
            return READ;
        }

        @Override
        public AiToolResult execute(AiToolContext ctx, JsonNode input) {
            return guarded(TOOL_EXPLAIN, () -> {
                JsonNode args = object(input, inputSchema);
                EmployeeSummaryResponse employee = employee(args);
                Versions v = versions(employee.id(), date(args, "effectiveFrom"));
                ObjectNode out = NODES.objectNode();
                out.put("employee", NamedEmployee.label(employee));
                out.put("currency", PayrollAiToolResults.CURRENCY);
                out.put("effectiveFrom", v.version().effectiveFrom().toString());
                out.put("newAnnualCtc", amount(v.version().annualCtc()));
                out.put("newMonthlyCtc", amount(v.version().monthlyCtc()));
                if (v.previous() == null) {
                    out.put("previous", "None: this is the employee's first salary version.");
                } else {
                    BigDecimal change =
                            v.version().annualCtc().subtract(v.previous().annualCtc());
                    out.put(
                            "previousEffectiveFrom",
                            v.previous().effectiveFrom().toString());
                    out.put("previousAnnualCtc", amount(v.previous().annualCtc()));
                    out.put("annualCtcChange", amount(change));
                    if (v.previous().annualCtc().signum() != 0) {
                        out.put(
                                "annualCtcChangePercent",
                                change.multiply(BigDecimal.valueOf(100))
                                        .divide(v.previous().annualCtc(), 2, RoundingMode.HALF_UP)
                                        .toPlainString());
                    }
                }
                out.set("components", componentChanges(v.version(), v.previous()));
                ArrayNode variable = out.putArray("variablePay");
                for (SalaryComponentItemResponse item : components(v.version())) {
                    if (!item.payouts().isEmpty()) {
                        ObjectNode line = variable.addObject();
                        line.put("component", item.componentName());
                        line.put("yearly", amount(item.annualAmount()));
                        line.put("paidIn", months(item.payouts()));
                        line.put("inCtc", item.includedInCtc());
                        if (item.upToAmount() != null) {
                            line.put("upTo", amount(item.upToAmount()) + ", based on performance");
                        }
                    }
                }
                if (v.version().notes() != null && !v.version().notes().isBlank()) {
                    out.put("notes", v.version().notes());
                }
                out.put(
                        "monthlyNote",
                        "Variable pay paid in set months is not part of a regular month's pay; it is paid in its"
                                + " months only.");
                out.put("screenNote", SCREEN_NOTE);
                return out;
            });
        }
    }

    /** Each component in either version, with its yearly amount before and after, and how it moved. */
    static ArrayNode componentChanges(SalaryVersionResponse now, SalaryVersionResponse before) {
        Map<String, BigDecimal> after = annualByName(now);
        Map<String, BigDecimal> earlier = before == null ? Map.of() : annualByName(before);
        Set<String> names = new LinkedHashSet<>(after.keySet());
        names.addAll(earlier.keySet());
        ArrayNode out = NODES.arrayNode();
        for (String name : names) {
            BigDecimal a = after.get(name);
            BigDecimal b = earlier.get(name);
            ObjectNode row = out.addObject();
            row.put("component", name);
            if (b != null) {
                row.put("before", amount(b));
            }
            if (a != null) {
                row.put("after", amount(a));
            }
            row.put(
                    "change",
                    before == null
                            ? "first version"
                            : b == null
                                    ? "added"
                                    : a == null
                                            ? "removed"
                                            : switch (a.compareTo(b)) {
                                                case 1 -> "up by " + amount(a.subtract(b));
                                                case -1 -> "down by " + amount(b.subtract(a));
                                                default -> "same";
                                            });
        }
        return out;
    }

    private static Map<String, BigDecimal> annualByName(SalaryVersionResponse v) {
        Map<String, BigDecimal> out = new LinkedHashMap<>();
        for (SalaryComponentItemResponse item : components(v)) {
            out.merge(item.componentName(), item.annualAmount(), BigDecimal::add);
        }
        return out;
    }

    // ── payroll.variable_pay_status

    private final class Variable implements AiTool {

        private final ObjectNode inputSchema = schema(
                Map.of(
                        "employee",
                        employeeProperty(),
                        "financialYear",
                        stringProperty(
                                "The financial year, as 2026-27 or its starting year 2026. Leave out for the current"
                                        + " one.",
                                7)),
                "employee");

        @Override
        public String name() {
            return TOOL_VARIABLE;
        }

        @Override
        public String description() {
            return "A named employee's variable pay paid in set months (a bonus paid in January and July) for one"
                    + " financial year: each payout month's planned amount, what it will pay, what pay runs have paid,"
                    + " its status and whether it can still be changed, with the year's totals and any 'up to' amount."
                    + " For 'when is <name>'s bonus paid', 'how much bonus is left', 'was July's bonus paid'. "
                    + HOW_TO;
        }

        @Override
        public JsonNode inputSchema() {
            return inputSchema.deepCopy();
        }

        @Override
        public String requiredAction() {
            return READ;
        }

        @Override
        public AiToolResult execute(AiToolContext ctx, JsonNode input) {
            return guarded(TOOL_VARIABLE, () -> {
                JsonNode args = object(input, inputSchema);
                EmployeeSummaryResponse employee = employee(args);
                Integer year = financialYear(text(args, "financialYear"));
                BonusPayoutService.YearView view = bonuses.year(employee.id(), year);
                ObjectNode out = NODES.objectNode();
                out.put("employee", NamedEmployee.label(employee));
                out.put("financialYear", view.financialYear());
                out.put("currency", PayrollAiToolResults.CURRENCY);
                if (view.lines().isEmpty()) {
                    out.put("message", NO_VARIABLE);
                    return out;
                }
                ArrayNode lines = out.putArray("lines");
                for (BonusPayoutService.Line line : view.lines()) {
                    ObjectNode l = lines.addObject();
                    l.put("component", line.componentName());
                    l.put("plannedYearly", amount(line.plannedAnnual()));
                    if (line.upToAmount() != null) {
                        l.put("upTo", amount(line.upToAmount()) + ", based on performance");
                    }
                    l.put("inCtc", line.includedInCtc());
                    l.put("plannedThisYear", amount(line.plannedTotal()));
                    l.put("toPayThisYear", amount(line.toPayTotal()));
                    l.put("paidThisYear", amount(line.paidTotal()));
                    ArrayNode months = l.putArray("months");
                    for (BonusPayoutService.Month m : line.months()) {
                        ObjectNode row = months.addObject();
                        row.put("month", monthLabel(m.period()));
                        row.put("planned", amount(m.planned()));
                        row.put("toPay", amount(m.toPay()));
                        if (m.changed()) {
                            row.put("changedByHr", true);
                        }
                        if (m.paid() != null && m.paid().signum() != 0) {
                            row.put("paid", amount(m.paid()));
                        }
                        row.put("status", statusWords(m.status()));
                        row.put("canChange", m.editable());
                    }
                }
                out.put("screenNote", "Open the employee, Salary tab, Variable pay.");
                return out;
            });
        }
    }

    // ── payroll.propose_bonus_month_change

    private final class BonusChange implements AiTool {

        private final ObjectNode inputSchema;

        BonusChange() {
            Map<String, ObjectNode> props = new LinkedHashMap<>();
            props.put("employee", employeeProperty());
            props.put(
                    "component",
                    stringProperty(
                            "The variable earning's name, for example Bonus. Leave out when the employee has only one.",
                            128));
            props.put("month", stringProperty("The payout month, as YYYY-MM, for example 2027-01.", 7));
            props.put(
                    "amount",
                    stringProperty(
                            "What that month should pay, in rupees, for example 30000. Leave out with backToPlan.",
                            20));
            props.put(
                    "backToPlan",
                    NODES.objectNode()
                            .put("type", "boolean")
                            .put("description", "True to undo an earlier change: the month pays its planned amount."));
            this.inputSchema = schema(props, "employee", "month");
        }

        @Override
        public String name() {
            return TOOL_BONUS_CHANGE;
        }

        @Override
        public String description() {
            return "Proposes changing what one payout month of a named employee's variable pay pays (for example pay"
                    + " 30000 in January 2027 instead of the planned 25000), or setting it back to the plan. Only that"
                    + " month changes; CTC and later years keep the plan; no new salary version is made. Nothing is"
                    + " changed until the user presses Confirm on the card. A month already paid, in an approved pay run,"
                    + " or in the past cannot be changed. It never changes the yearly plan: that is Revise salary.";
        }

        @Override
        public JsonNode inputSchema() {
            return inputSchema.deepCopy();
        }

        @Override
        public String requiredAction() {
            return MANAGE;
        }

        @Override
        public AiToolResult execute(AiToolContext ctx, JsonNode input) {
            return proposing(TOOL_BONUS_CHANGE, () -> {
                JsonNode args = object(input, inputSchema);
                EmployeeSummaryResponse employee = employee(args);
                YearMonth period = period(text(args, "month"));
                boolean back = booleanArg(args, "backToPlan");
                BigDecimal amount = back ? null : money(text(args, "amount"));
                if (!back && amount == null) {
                    throw new BadInput(
                            "amount is required: ask the user what the month should pay, or use backToPlan.");
                }
                BonusPayoutService.YearView view =
                        bonuses.year(employee.id(), BonusPayoutService.financialYearOf(period.atDay(1)));
                BonusPayoutService.Line line = line(view, text(args, "component"));
                BonusPayoutService.Month month = line.months().stream()
                        .filter(m -> m.period().equals(period.toString()))
                        .findFirst()
                        .orElseThrow(() -> new BadInput(line.componentName() + " is not paid in " + monthLabel(period)
                                + ". It is paid in "
                                + line.months().stream()
                                        .map(m -> monthLabel(m.period()))
                                        .collect(Collectors.joining(", "))
                                + "."));
                if (!month.editable()) {
                    throw new BadInput(cannotChange(line.componentName(), month));
                }
                if (back && !month.changed()) {
                    throw new BadInput(monthLabel(period) + " already pays the planned " + amount(month.planned())
                            + ". Nothing to undo.");
                }
                return card(proposals.propose(
                        ctx,
                        BonusPayoutSetExecutor.ACTION_CODE,
                        BonusPayoutSetExecutor.payload(employee.id(), line.componentId(), period, amount)));
            });
        }
    }

    static String cannotChange(String component, BonusPayoutService.Month month) {
        String when = monthLabel(month.period());
        return switch (month.status()) {
            case PAID -> component + " for " + when + " is already paid. A paid month cannot be changed.";
            case IN_RUN ->
                component + " for " + when + " is in a pay run that is approved or about to be paid, so it"
                        + " cannot be changed here.";
            case NOT_PAID -> when + " is past. A past month cannot be changed.";
            case UPCOMING -> component + " for " + when + " cannot be changed now.";
        };
    }

    private BonusPayoutService.Line line(BonusPayoutService.YearView view, String component) {
        if (view.lines().isEmpty()) {
            throw new BadInput(NO_VARIABLE);
        }
        if (component == null) {
            if (view.lines().size() > 1) {
                throw new BadInput("Which component? The employee has "
                        + view.lines().stream()
                                .map(BonusPayoutService.Line::componentName)
                                .collect(Collectors.joining(", "))
                        + ".");
            }
            return view.lines().get(0);
        }
        String wanted = component.trim().toLowerCase(Locale.ROOT);
        return view.lines().stream()
                .filter(l -> l.componentName().toLowerCase(Locale.ROOT).equals(wanted)
                        || (l.componentCode() != null
                                && l.componentCode().toLowerCase(Locale.ROOT).equals(wanted)))
                .findFirst()
                .orElseThrow(() -> new BadInput("No variable pay called " + component + ". The employee has "
                        + view.lines().stream()
                                .map(BonusPayoutService.Line::componentName)
                                .collect(Collectors.joining(", "))
                        + "."));
    }

    // ── payroll.propose_salary_letter

    private final class Letter implements AiTool {

        private final ObjectNode inputSchema;

        Letter() {
            Map<String, ObjectNode> props = new LinkedHashMap<>();
            props.put("employee", employeeProperty());
            props.put("effectiveFrom", effectiveFromProperty());
            props.put(
                    "template",
                    stringProperty("The template's name. Leave out for the default salary revision template.", 120));
            props.put(
                    "signatoryName",
                    stringProperty("Who signs, for this letter only. Leave out for the template's.", 120));
            props.put("signatoryTitle", stringProperty("The signatory's title, for this letter only.", 120));
            this.inputSchema = schema(props, "employee");
        }

        @Override
        public String name() {
            return TOOL_LETTER;
        }

        @Override
        public String description() {
            return "Proposes issuing the salary revision letter for a named employee's salary version (the latest"
                    + " unless a start date is given), from the default template unless one is named. Nothing is made"
                    + " until the user presses Confirm; then the letter is saved in the employee's documents, where the"
                    + " employee can see it. It is not emailed: that is a separate step.";
        }

        @Override
        public JsonNode inputSchema() {
            return inputSchema.deepCopy();
        }

        @Override
        public String requiredAction() {
            return LETTER_ISSUE;
        }

        @Override
        public AiToolResult execute(AiToolContext ctx, JsonNode input) {
            return proposing(TOOL_LETTER, () -> {
                JsonNode args = object(input, inputSchema);
                requireSalaryRead();
                EmployeeSummaryResponse employee = employee(args);
                SalaryVersionResponse version =
                        versions(employee.id(), date(args, "effectiveFrom")).version();
                UUID templateId = template(text(args, "template"));
                LetterIssueRequest request = new LetterIssueRequest(
                        templateId,
                        LetterType.SALARY_REVISION,
                        version.id(),
                        text(args, "signatoryName"),
                        text(args, "signatoryTitle"));
                try {
                    letters.plan(request);
                } catch (LetterErrors.Invalid | LetterErrors.NotFound | LetterErrors.Conflict e) {
                    throw new BadInput(e.getMessage());
                }
                return card(proposals.propose(
                        ctx,
                        LetterIssueExecutor.ACTION_CODE,
                        LetterIssueExecutor.payload(
                                request.templateId(),
                                request.letterType(),
                                request.subjectId(),
                                request.signatoryName(),
                                request.signatoryTitle())));
            });
        }
    }

    /** The named template's id, or null for the default; a name that is not there lists what is. */
    private UUID template(String name) {
        List<LetterTemplateResponse> list = letterTemplates.list(LetterType.SALARY_REVISION, false);
        if (list.isEmpty()) {
            throw new BadInput(NO_TEMPLATE);
        }
        if (name == null) {
            if (list.stream().noneMatch(LetterTemplateResponse::isDefault)) {
                throw new BadInput("No template is the default. Ask which one to use: "
                        + list.stream().map(LetterTemplateResponse::name).collect(Collectors.joining(", ")) + ".");
            }
            return null;
        }
        String wanted = name.trim().toLowerCase(Locale.ROOT);
        return list.stream()
                .filter(t -> t.name().toLowerCase(Locale.ROOT).equals(wanted))
                .findFirst()
                .map(LetterTemplateResponse::id)
                .orElseThrow(() -> new BadInput("No salary revision template called " + name + ". There are: "
                        + list.stream().map(LetterTemplateResponse::name).collect(Collectors.joining(", ")) + "."));
    }

    // ── payroll.propose_salary_letter_email

    private final class LetterEmail implements AiTool {

        private final ObjectNode inputSchema =
                schema(Map.of("employee", employeeProperty(), "effectiveFrom", effectiveFromProperty()), "employee");

        @Override
        public String name() {
            return TOOL_LETTER_EMAIL;
        }

        @Override
        public String description() {
            return "Proposes emailing a named employee the download link of the salary revision letter last issued for"
                    + " their salary version (the latest unless a start date is given). The email carries a link that"
                    + " works for seven days, not the file. Nothing is sent until the user presses Confirm.";
        }

        @Override
        public JsonNode inputSchema() {
            return inputSchema.deepCopy();
        }

        @Override
        public String requiredAction() {
            return LETTER_ISSUE;
        }

        @Override
        public AiToolResult execute(AiToolContext ctx, JsonNode input) {
            return proposing(TOOL_LETTER_EMAIL, () -> {
                JsonNode args = object(input, inputSchema);
                requireSalaryRead();
                EmployeeSummaryResponse employee = employee(args);
                SalaryVersionResponse version =
                        versions(employee.id(), date(args, "effectiveFrom")).version();
                List<LetterIssueResponse> issued = letters.list(LetterType.SALARY_REVISION, version.id());
                if (issued.isEmpty()) {
                    throw new BadInput(NO_LETTER);
                }
                return card(proposals.propose(
                        ctx,
                        LetterSendExecutor.ACTION_CODE,
                        LetterSendExecutor.payload(issued.get(0).id())));
            });
        }
    }

    // ── versions

    record Versions(SalaryVersionResponse version, SalaryVersionResponse previous) {}

    /** The version starting on that date, or the latest; the previous is the latest live one before it. */
    Versions versions(UUID employeeId, LocalDate effectiveFrom) {
        List<SalaryVersionResponse> live = salaries.listVersions(employeeId).stream()
                .filter(v -> !v.cancelled())
                .sorted((a, b) -> b.effectiveFrom().compareTo(a.effectiveFrom()))
                .toList();
        if (live.isEmpty()) {
            throw new BadInput(NO_SALARY);
        }
        SalaryVersionResponse version = effectiveFrom == null
                ? live.get(0)
                : live.stream()
                        .filter(v -> v.effectiveFrom().equals(effectiveFrom))
                        .findFirst()
                        .orElseThrow(() -> new BadInput(NO_VERSION_ON + effectiveFrom + ". Its versions start on "
                                + live.stream()
                                        .map(v -> v.effectiveFrom().toString())
                                        .collect(Collectors.joining(", "))
                                + "."));
        SalaryVersionResponse previous = live.stream()
                .filter(v -> v.effectiveFrom().isBefore(version.effectiveFrom()))
                .findFirst()
                .orElse(null);
        return new Versions(version, previous);
    }

    private static List<SalaryComponentItemResponse> components(SalaryVersionResponse v) {
        return Stream.of(v.earnings(), v.benefits(), v.reimbursements())
                .filter(Objects::nonNull)
                .flatMap(List::stream)
                .filter(SalaryComponentItemResponse::enabled)
                .toList();
    }

    // ── shared

    private interface Work {
        JsonNode run();
    }

    private static AiToolResult guarded(String tool, Work work) {
        try {
            JsonNode data = work.run();
            return AiToolResult.success(data == null ? NODES.nullNode() : data);
        } catch (BadInput e) {
            return AiToolResult.failure(e.getMessage());
        } catch (AccessDeniedException e) {
            return AiToolResult.failure(NOT_ALLOWED);
        } catch (RuntimeException e) {
            log.warn("AI tool {} failed: {}", tool, e.toString());
            return AiToolResult.failure(SERVICE_FAILED);
        }
    }

    /** As {@link #guarded}, and a second proposal in one message is told as one step at a time. */
    private static AiToolResult proposing(String tool, Work work) {
        try {
            return AiToolResult.success(work.run());
        } catch (BadInput e) {
            return AiToolResult.failure(e.getMessage());
        } catch (AccessDeniedException e) {
            return AiToolResult.failure(NOT_ALLOWED);
        } catch (IllegalArgumentException | IllegalStateException e) {
            return AiToolResult.failure(
                    e.getMessage() != null && e.getMessage().contains("already proposed")
                            ? "One step at a time. Ask the user about the next one."
                            : e.getMessage());
        } catch (RuntimeException e) {
            log.warn("AI tool {} failed: {}", tool, e.toString());
            return AiToolResult.failure(SERVICE_FAILED);
        }
    }

    private static JsonNode card(AiProposedAction card) {
        return SettlementAiToolProvider.answer(card);
    }

    /** The letter tools read salary versions, as the Salary tab does: not without salary read (W-124.5 review). */
    private void requireSalaryRead() {
        if (!permissions.holds(READ)) {
            throw new BadInput(NO_SALARY_READ);
        }
    }

    private EmployeeSummaryResponse employee(JsonNode args) {
        String who = text(args, "employee");
        if (who == null) {
            throw new BadInput("employee is required: an employee number or a full name");
        }
        return NamedEmployee.one(employees, who);
    }

    private static JsonNode object(JsonNode input, ObjectNode inputSchema) {
        JsonNode args = input == null || input.isNull() ? NODES.objectNode() : input;
        if (!args.isObject()) {
            throw new BadInput("input must be a JSON object");
        }
        rejectUnknown(args, inputSchema.path("properties"));
        return args;
    }

    private static boolean booleanArg(JsonNode args, String name) {
        JsonNode v = args.get(name);
        if (v == null || v.isNull()) {
            return false;
        }
        if (!v.isBoolean()) {
            throw new BadInput(name + " must be true or false");
        }
        return v.asBoolean();
    }

    /** "2026-27", "2026" or null; the starting year. */
    static Integer financialYear(String text) {
        if (text == null) {
            return null;
        }
        String t = text.trim();
        if (t.matches("\\d{4}(-\\d{2})?")) {
            int start = Integer.parseInt(t.substring(0, 4));
            if (t.length() == 7 && Integer.parseInt(t.substring(5)) != (start + 1) % 100) {
                throw new BadInput("financialYear " + t + " is not a financial year: use for example 2026-27");
            }
            return start;
        }
        throw new BadInput("financialYear must look like 2026-27 or 2026");
    }

    static YearMonth period(String text) {
        if (text == null) {
            throw new BadInput("month is required, as YYYY-MM");
        }
        try {
            return YearMonth.parse(text.trim());
        } catch (DateTimeParseException e) {
            throw new BadInput("month must look like 2027-01");
        }
    }

    static BigDecimal money(String text) {
        if (text == null) {
            return null;
        }
        String t = text.replace(",", "").replace("₹", "").trim();
        if (!t.matches("\\d{1,12}(\\.\\d{1,2})?")) {
            throw new BadInput("amount must be a rupee amount such as 30000 or 30000.50, not negative");
        }
        return new BigDecimal(t);
    }

    static String amount(BigDecimal value) {
        return value == null ? "0.00" : PayrollAiToolResults.amount(value);
    }

    static String months(List<PayoutMonth> payouts) {
        return payouts.stream()
                .sorted((a, b) -> Integer.compare(a.month(), b.month()))
                .map(p -> Month.of(p.month()).getDisplayName(TextStyle.FULL, Locale.ENGLISH) + " " + amount(p.amount()))
                .collect(Collectors.joining(", "));
    }

    static String monthLabel(String period) {
        return monthLabel(YearMonth.parse(period));
    }

    static String monthLabel(YearMonth period) {
        return period.getMonth().getDisplayName(TextStyle.FULL, Locale.ENGLISH) + " " + period.getYear();
    }

    static String statusWords(BonusPayoutService.Status status) {
        return switch (status) {
            case PAID -> "Paid";
            case IN_RUN -> "In a pay run, not paid yet";
            case NOT_PAID -> "Not paid: no pay run paid this past month";
            case UPCOMING -> "To be paid";
        };
    }
}
