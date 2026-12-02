package com.infinevo.payroll.ai;

import static com.infinevo.core.ai.AiToolInputs.date;
import static com.infinevo.core.ai.AiToolInputs.enumProperty;
import static com.infinevo.core.ai.AiToolInputs.enumValue;
import static com.infinevo.core.ai.AiToolInputs.rejectUnknown;
import static com.infinevo.core.ai.AiToolInputs.schema;
import static com.infinevo.core.ai.AiToolInputs.text;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.infinevo.core.ai.AiActionField;
import com.infinevo.core.ai.AiProposedAction;
import com.infinevo.core.ai.AiTool;
import com.infinevo.core.ai.AiToolContext;
import com.infinevo.core.ai.AiToolInputs;
import com.infinevo.core.ai.AiToolInputs.BadInput;
import com.infinevo.core.ai.AiToolProvider;
import com.infinevo.core.ai.AiToolResult;
import com.infinevo.core.ai.AiToolResults;
import com.infinevo.core.ai.action.AiActionProposals;
import com.infinevo.core.employee.EmployeeQueryService;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.core.employee.EmployeeSummaryResponse;
import com.infinevo.core.exit.ExitSummary;
import com.infinevo.payroll.payrun.PayRunService;
import com.infinevo.payroll.payrun.PayRunStatus;
import com.infinevo.payroll.settlement.SettlementConflictException;
import com.infinevo.payroll.settlement.SettlementListItem;
import com.infinevo.payroll.settlement.SettlementNotFoundException;
import com.infinevo.payroll.settlement.SettlementReader;
import com.infinevo.payroll.settlement.SettlementReason;
import com.infinevo.payroll.settlement.SettlementRequest;
import com.infinevo.payroll.settlement.SettlementResponse;
import com.infinevo.payroll.settlement.SettlementStatus;
import com.infinevo.payroll.settlement.SettlementValidationException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

/**
 * The AI helper's part of full and final settlement (W-90 §11): three tools.
 *
 * <ul>
 *   <li>{@code payroll.settlement_status} - where a named employee's settlement stands and who acts next,
 *       for whoever may read settlements ({@code payroll.settlement.read}).
 *   <li>{@code payroll.my_settlement} - the leaver's own settlement, through
 *       {@link SettlementReader#ownSettlement()}, so only once it is approved or paid
 *       ({@code payroll.settlement.read_own}).
 *   <li>{@code payroll.propose_settlement_start} - proposes starting a draft; nothing is started until the
 *       user presses Confirm ({@code payroll.settlement.manage}; {@link SettlementStartExecutor}).
 * </ul>
 *
 * <p>No tool here approves, cancels, pays or changes a line: there is no such tool and no such executor.
 * A person is found only with the employee search the screen's picker uses, and only by a caller who may
 * search employees. No answer carries an id: the link is the list screen, where the settlement is one
 * click away; the Confirm card links the settlement it made.
 */
@Component
public class SettlementAiToolProvider implements AiToolProvider {

    static final String TOOL_STATUS = "payroll.settlement_status";
    static final String TOOL_OWN = "payroll.my_settlement";
    static final String TOOL_START = "payroll.propose_settlement_start";

    static final String READ = "payroll.settlement.read";
    static final String READ_OWN = "payroll.settlement.read_own";
    static final String MANAGE = SettlementStartExecutor.MANAGE;

    static final String LIST_PATH = "/payroll/settlements";
    static final String START_PATH = "/payroll/settlements/new";
    static final String OWN_PATH = "/me/settlement";

    static final String NO_EMPLOYEE = "No employee with that number or name.";
    static final String MANY = "More than one employee has that name. Ask which one, by employee number.";
    static final String NO_SEARCH = "You cannot search employees, so this step cannot find a colleague here."
            + " Use the screen, or ask an administrator for employee access.";
    static final String NO_SETTLEMENT = "No final settlement has been started for this employee. A payroll officer"
            + " starts one on Final settlements with Start settlement.";
    static final String NO_OWN = "There is no final settlement for you to see. It shows here once it is approved.";
    static final String ALREADY = "A settlement already exists for this employee. Open it on Final settlements.";
    static final String SERVICE_FAILED = "The Payroll service could not answer just now. Try again later.";
    static final String NOT_ALLOWED = "Not available: the signed-in user is not allowed to see this";

    static final String NEXT_DRAFT = "The payroll officer finishes the draft: checks the lines, switches off or"
            + " changes what is needed. Then finance or the tenant admin approves it on the settlement's page.";
    static final String NEXT_APPROVED = "Approved. The payroll officer pays it through its pay run: ";
    static final String NEXT_CANCELLED = "This settlement was cancelled. A new one can be started.";

    /** The steps of the screens, carried by the tool so the model can answer "how do I" without guessing. */
    static final String HOW_TO = "How it is done on the screens: Payroll, Final settlements, Start settlement; pick"
            + " the employee, last working day and reason. To hold the last salary switch on 'Hold the last month's"
            + " salary' there: the monthly run then skips the employee and the settlement pays that month. Check the"
            + " drafted lines; switch a line off or change its amount with a reason (to leave out leave encashment,"
            + " switch the Leave encashment line off; to stop a leave type being encashed at all, switch off 'Can Be"
            + " Encashed on Exit' on the leave type). Finance approves; that creates a pay run for this employee,"
            + " which is locked, computed, approved and paid like any pay run. To take an approved settlement back,"
            + " cancel that pay run. When HR has confirmed an exit for the employee (HRMS, Exits), the start form"
            + " fills the last working day, notice date, reason and notice days from it.";

    static final int MAX_MATCHES = 10;
    static final int SEARCH_PAGE = 100;
    static final int MAX_SEARCH_PAGES = 50;

    private static final Logger log = LoggerFactory.getLogger(SettlementAiToolProvider.class);
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final SettlementReader settlements;
    private final EmployeeQueryService employees;
    private final PayRunService payRuns;
    private final AiActionProposals proposals;
    private final List<AiTool> tools;

    public SettlementAiToolProvider(
            SettlementReader settlements,
            EmployeeQueryService employees,
            PayRunService payRuns,
            AiActionProposals proposals) {
        this.settlements = Objects.requireNonNull(settlements, "settlements must not be null");
        this.employees = Objects.requireNonNull(employees, "employees must not be null");
        this.payRuns = Objects.requireNonNull(payRuns, "payRuns must not be null");
        this.proposals = Objects.requireNonNull(proposals, "proposals must not be null");
        this.tools = List.of(new Status(), new Own(), new ProposeStart());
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

    // ── payroll.settlement_status

    private final class Status implements AiTool {

        private final ObjectNode inputSchema = schema(Map.of("employee", employeeProperty()), "employee");

        @Override
        public String name() {
            return TOOL_STATUS;
        }

        @Override
        public String description() {
            return "Where a named employee's full and final settlement (exit settlement) stands: status, last"
                    + " working day, net payable or the amount to recover, and who acts next. Says so when none has"
                    + " been started. Use it also for 'how do I do full and final for <name>': the answer carries"
                    + " the steps. " + HOW_TO;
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
            return guarded(TOOL_STATUS, () -> {
                JsonNode args = object(input, inputSchema);
                String who = text(args, "employee");
                if (who == null) {
                    throw new BadInput("employee is required: an employee number or a full name");
                }
                EmployeeSummaryResponse employee = one(who);
                ObjectNode out = NODES.objectNode();
                out.put("name", fullName(employee));
                put(out, "employeeNumber", employee.employeeNumber());
                Optional<SettlementListItem> found = settlements.latestForEmployee(employee.id());
                if (found.isEmpty()) {
                    out.put("message", NO_SETTLEMENT);
                    out.put("screenPath", LIST_PATH);
                    out.put("startPath", START_PATH);
                    out.put("howTo", HOW_TO);
                    return out;
                }
                SettlementListItem s = found.get();
                out.put("status", statusWords(s.status()));
                put(
                        out,
                        "lastWorkingDay",
                        s.lastWorkingDay() == null ? null : s.lastWorkingDay().toString());
                out.put("reason", SettlementStartExecutor.words(s.reason()));
                out.put(
                        "lastMonthSalary",
                        s.salaryHeld() ? SettlementStartExecutor.HELD : SettlementStartExecutor.NOT_HELD);
                money(out, s.totals());
                out.put("whoActsNext", nextStep(s));
                if (s.status() == SettlementStatus.CANCELLED) {
                    out.put("startPath", START_PATH);
                }
                out.put("screenPath", LIST_PATH);
                out.put("screenNote", "Open Final settlements and click the employee's row to see the settlement.");
                return out;
            });
        }
    }

    /** Who presses what next, in words. An approved settlement follows its pay run. */
    private String nextStep(SettlementListItem s) {
        return switch (s.status()) {
            case DRAFT -> NEXT_DRAFT;
            case APPROVED -> NEXT_APPROVED + payRunStep(s);
            case PAID -> "Paid on " + day(s.paidAt()) + ". Nothing is left to do.";
            case CANCELLED -> NEXT_CANCELLED;
        };
    }

    private String payRunStep(SettlementListItem s) {
        PayRunStatus status = null;
        try {
            status = s.payRunId() == null ? null : payRuns.get(s.payRunId()).status();
        } catch (RuntimeException e) {
            log.debug("Pay run of settlement not read for the AI answer: {}", e.toString());
        }
        return status == null
                ? "lock, compute, approve and pay it."
                : PayRunNextStep.of(status).nextStep();
    }

    // ── payroll.my_settlement

    private final class Own implements AiTool {

        private final ObjectNode inputSchema = schema(Map.of());

        @Override
        public String name() {
            return TOOL_OWN;
        }

        @Override
        public String description() {
            return "The signed-in person's own final settlement, once it is approved or paid: status, last working"
                    + " day, net payable or the amount to recover, and when it is paid. For 'when do I get my final"
                    + " pay'. Takes no input.";
        }

        @Override
        public JsonNode inputSchema() {
            return inputSchema.deepCopy();
        }

        @Override
        public String requiredAction() {
            return READ_OWN;
        }

        @Override
        public boolean needsEmployee() {
            return true;
        }

        @Override
        public AiToolResult execute(AiToolContext ctx, JsonNode input) {
            return guarded(TOOL_OWN, () -> {
                object(input, inputSchema);
                SettlementResponse own;
                try {
                    own = settlements.ownSettlement();
                } catch (SettlementNotFoundException e) {
                    return NODES.objectNode().put("message", NO_OWN);
                }
                // Own data only: the settlement the service found must be the caller's.
                if (ctx.employeeId() == null
                        || own.employee() == null
                        || !ctx.employeeId().equals(own.employee().id())) {
                    return NODES.objectNode().put("message", NO_OWN);
                }
                ObjectNode out = NODES.objectNode();
                out.put("status", statusWords(own.status()));
                put(
                        out,
                        "lastWorkingDay",
                        own.lastWorkingDay() == null
                                ? null
                                : own.lastWorkingDay().toString());
                money(out, own.totals());
                out.put(
                        "whenPaid",
                        own.status() == SettlementStatus.PAID
                                ? "Paid on " + day(own.paidAt()) + ". The final payslip is under My Payslips."
                                : "Approved, not paid yet. It is paid with your final payslip; the date is not"
                                        + " fixed here. Ask payroll for the pay date.");
                put(out, "tax", own.taxNote());
                out.put("screenPath", OWN_PATH);
                return AiToolResults.withoutIds(out);
            });
        }
    }

    // ── payroll.propose_settlement_start

    private final class ProposeStart implements AiTool {

        private final ObjectNode inputSchema;

        ProposeStart() {
            Map<String, ObjectNode> props = new LinkedHashMap<>();
            props.put("employee", employeeProperty());
            props.put("lastWorkingDay", AiToolInputs.dateProperty("The last working day, as YYYY-MM-DD."));
            props.put(
                    "reason",
                    enumProperty(
                            "Why the employment ends. TERMINATION means the company ended it.",
                            AiToolInputs.constantNames(SettlementReason.values())));
            props.put(
                    "noticeGivenOn",
                    AiToolInputs.dateProperty("The resignation date, or the day the company gave notice, as YYYY-MM-DD."
                            + " Leave out when not known: no notice line is then worked out."));
            props.put(
                    "holdSalary",
                    NODES.objectNode()
                            .put("type", "boolean")
                            .put(
                                    "description",
                                    "True to hold the last month's salary and pay it inside the settlement. Leave out"
                                            + " for the monthly pay run to pay it."));
            this.inputSchema = schema(props, "employee");
        }

        @Override
        public String name() {
            return TOOL_START;
        }

        @Override
        public String description() {
            return "Proposes starting a full and final settlement (exit settlement) for a leaving employee. Nothing"
                    + " is started: the user sees a card with the preview - the drafted lines and the net - and must"
                    + " press Confirm, which makes a draft only. When HR has confirmed the employee's exit, the last"
                    + " working day, reason and notice date are taken from it if the user names none; otherwise ask"
                    + " for the last working day and the reason; ask whether to hold the last salary only if the user"
                    + " raised it. It never approves, pays, cancels or changes a line: those are done on the screen.";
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
            try {
                JsonNode args = object(input, inputSchema);
                String who = text(args, "employee");
                if (who == null) {
                    throw new BadInput("employee is required. Ask the user who is leaving.");
                }
                LocalDate lastDay = date(args, "lastWorkingDay");
                SettlementReason reason = enumValue(args, "reason", SettlementReason.class);
                LocalDate noticeGiven = date(args, "noticeGivenOn");
                JsonNode hold = args.get("holdSalary");
                if (hold != null && !hold.isNull() && !hold.isBoolean()) {
                    throw new BadInput("holdSalary must be true or false");
                }
                EmployeeSummaryResponse employee = one(who);
                // W-103.4: what the user did not name comes from the exit HR confirmed, when there is one.
                Optional<ExitSummary> exit = settlements.exitOf(employee.id());
                if (exit.isPresent()) {
                    ExitSummary e = exit.get();
                    boolean fillNotice = lastDay == null && reason == null;
                    lastDay = lastDay != null ? lastDay : e.lastWorkingDay();
                    reason = reason != null
                            ? reason
                            : e.reason() == null
                                    ? null
                                    : SettlementReason.valueOf(e.reason().name());
                    if (noticeGiven == null && fillNotice) {
                        noticeGiven = e.noticeDate();
                    }
                }
                if (lastDay == null) {
                    throw new BadInput("lastWorkingDay is required: no confirmed exit gives it. Ask the user for the"
                            + " last working day.");
                }
                if (reason == null) {
                    throw new BadInput("reason is required: no confirmed exit gives it. Ask the user why the employee"
                            + " is leaving.");
                }
                Optional<SettlementListItem> existing = settlements.latestForEmployee(employee.id());
                if (existing.isPresent() && existing.get().status() != SettlementStatus.CANCELLED) {
                    throw new BadInput(ALREADY);
                }
                SettlementRequest request = new SettlementRequest(
                        employee.id(), lastDay, noticeGiven, reason, null, hold != null && hold.asBoolean(false));
                // Worked out once here, so a missing salary or a bad date is told now and not on the card.
                try {
                    settlements.preview(request);
                } catch (SettlementValidationException
                        | SettlementConflictException
                        | EmployeeService.NotFoundException e) {
                    throw new BadInput(SettlementStartExecutor.reason(e));
                }
                AiProposedAction card = proposals.propose(
                        ctx, SettlementStartExecutor.ACTION_CODE, SettlementStartExecutor.payload(request));
                return AiToolResult.success(answer(card));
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
                log.warn("AI tool {} failed: {}", TOOL_START, e.toString());
                return AiToolResult.failure(SERVICE_FAILED);
            }
        }
    }

    /** What the model reads: the card, and that the user must confirm. No ids. */
    static JsonNode answer(AiProposedAction card) {
        ObjectNode out = NODES.objectNode();
        out.put("status", card.status().name());
        out.put("summary", card.summary());
        ArrayNode fields = out.putArray("fields");
        for (AiActionField field : card.fields()) {
            fields.addObject().put("label", field.label()).put("value", field.value());
        }
        out.put("note", "Nothing has been started yet. The user must press Confirm on the card.");
        return out;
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

    private static JsonNode object(JsonNode input, ObjectNode inputSchema) {
        JsonNode args = input == null || input.isNull() ? NODES.objectNode() : input;
        if (!args.isObject()) {
            throw new BadInput("input must be a JSON object");
        }
        rejectUnknown(args, inputSchema.path("properties"));
        return args;
    }

    /**
     * The one live employee with that number, or else that full name, as
     * {@code core/ai/action/NamedEmployee} finds one: only for a caller who may search employees, the
     * search the screen's picker needs. A leaver already marked terminated is still found; a deleted
     * employee answers like an unknown one.
     */
    private EmployeeSummaryResponse one(String who) {
        if (!employees.canSearch()) {
            throw new BadInput(NO_SEARCH);
        }
        String wanted = who.trim().toLowerCase(Locale.ROOT);
        String prefix = who.trim().split("\\s+")[0];
        List<EmployeeSummaryResponse> found = new ArrayList<>();
        for (int page = 0; page < MAX_SEARCH_PAGES; page++) {
            Page<EmployeeSummaryResponse> p = employees.search(
                    prefix, null, false, PageRequest.of(page, SEARCH_PAGE, Sort.by("employeeNumber", "id")));
            p.getContent().stream().filter(e -> !e.isDeleted()).forEach(found::add);
            if (!p.hasNext()) {
                break;
            }
        }
        List<EmployeeSummaryResponse> matches = found.stream()
                .filter(e -> e.employeeNumber() != null
                        && e.employeeNumber().toLowerCase(Locale.ROOT).equals(wanted))
                .toList();
        if (matches.isEmpty()) {
            matches = found.stream()
                    .filter(e -> fullName(e).toLowerCase(Locale.ROOT).equals(wanted)
                            || join(e.firstName(), null, e.lastName())
                                    .toLowerCase(Locale.ROOT)
                                    .equals(wanted))
                    .toList();
        }
        if (matches.isEmpty()) {
            throw new BadInput(NO_EMPLOYEE);
        }
        if (matches.size() > 1) {
            throw new BadInput(MANY + " "
                    + matches.stream()
                            .limit(MAX_MATCHES)
                            .map(e -> fullName(e) + " (" + e.employeeNumber() + ")")
                            .collect(Collectors.joining(", "))
                    + ".");
        }
        return matches.get(0);
    }

    private static String fullName(EmployeeSummaryResponse e) {
        return join(e.firstName(), e.middleName(), e.lastName());
    }

    private static String join(String first, String middle, String last) {
        return Stream.of(first, middle, last)
                .filter(p -> p != null && !p.isBlank())
                .map(String::trim)
                .collect(Collectors.joining(" "));
    }

    /** Net payable, or the amount to recover when recoveries are above dues: never both. */
    private static void money(ObjectNode out, SettlementResponse.Totals totals) {
        if (totals == null) {
            return;
        }
        out.put("currency", PayrollAiToolResults.CURRENCY);
        if (totals.recoverableFromEmployee() != null
                && totals.recoverableFromEmployee().signum() > 0) {
            out.put("amountToRecoverFromEmployee", PayrollAiToolResults.amount(totals.recoverableFromEmployee()));
            out.put("netPayable", "0.00");
        } else {
            put(out, "netPayable", PayrollAiToolResults.amount(totals.netPayable()));
        }
    }

    static String statusWords(SettlementStatus status) {
        return switch (status) {
            case DRAFT -> "Draft";
            case APPROVED -> "Approved";
            case PAID -> "Paid";
            case CANCELLED -> "Cancelled";
        };
    }

    private static String day(Instant at) {
        return at == null
                ? "a date not recorded"
                : at.atZone(ZoneOffset.UTC).toLocalDate().toString();
    }

    private static void put(ObjectNode out, String name, String value) {
        if (value != null && !value.isBlank()) {
            out.put(name, value);
        }
    }
}
