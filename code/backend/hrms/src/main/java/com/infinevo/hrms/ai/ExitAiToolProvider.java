package com.infinevo.hrms.ai;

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
import com.infinevo.core.employee.EmployeeSummaryResponse;
import com.infinevo.core.exit.ExitReason;
import com.infinevo.core.exit.FinalSettlementFacts;
import com.infinevo.hrms.exit.ClearanceResponse;
import com.infinevo.hrms.exit.ClearanceStatus;
import com.infinevo.hrms.exit.ExitLetterState;
import com.infinevo.hrms.exit.ExitReader;
import com.infinevo.hrms.exit.ExitRecordRequest;
import com.infinevo.hrms.exit.ExitResponse;
import com.infinevo.hrms.exit.ExitStatus;
import com.infinevo.hrms.exit.MyExitResponse;
import com.infinevo.hrms.exit.ResignRequest;
import java.time.LocalDate;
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
 * The AI helper's part of the exit process (W-103 §12): four tools.
 *
 * <ul>
 *   <li>{@code hrms.exit_status} - where a named employee's exit stands and who acts next, for HR or the leaver's
 *       manager ({@code hrms.exit.read} or {@code hrms.exit.approve}). Also answers "how do I" with the steps.
 *   <li>{@code hrms.my_exit} - the signed-in employee's own exit ({@code hrms.exit.read_own}).
 *   <li>{@code hrms.propose_exit_record} - proposes recording an exit; Confirm saves it waiting for HR to confirm on
 *       the screen (P4; {@link ExitRecordExecutor}).
 *   <li>{@code hrms.propose_resignation} - proposes the employee's own resignation; Confirm submits it
 *       ({@link ResignationSubmitExecutor}).
 * </ul>
 *
 * <p>The helper never agrees, confirms, withdraws, cancels, ticks, waives, marks as left or opens a letter: there is
 * no such tool and no such executor. A person is found only with the employee search the screen's picker uses, and no
 * answer carries an id.
 */
@Component
public class ExitAiToolProvider implements AiToolProvider {

    static final String TOOL_STATUS = "hrms.exit_status";
    static final String TOOL_OWN = "hrms.my_exit";
    static final String TOOL_RECORD = "hrms.propose_exit_record";
    static final String TOOL_RESIGN = "hrms.propose_resignation";

    static final String READ = "hrms.exit.read";
    static final String APPROVE = "hrms.exit.approve";
    static final String READ_OWN = "hrms.exit.read_own";
    static final String MANAGE = ExitRecordExecutor.MANAGE;
    static final String SUBMIT_OWN = ResignationSubmitExecutor.SUBMIT_OWN;

    static final String LIST_PATH = "/hrms/exits";
    static final String RECORD_PATH = "/hrms/exits/new";
    static final String OWN_PATH = "/me/exit";

    static final String NO_EMPLOYEE = "No employee with that number or name.";
    static final String MANY = "More than one employee has that name. Ask which one, by employee number.";
    static final String NO_SEARCH = "You cannot search employees, so this step cannot find a colleague here."
            + " Use the screen, or ask an administrator for employee access.";
    static final String NO_EXIT = "No exit has been recorded for this employee.";
    static final String NO_OWN = "You have no resignation or exit in progress.";
    static final String ALREADY = "An exit is already open for this employee. Open it on HRMS, Exits.";
    static final String ALREADY_OWN = "You already have a resignation in progress. See it on My portal, Resignation.";
    static final String CANNOT_RESIGN = "You cannot resign online. Ask HR.";
    static final String SERVICE_FAILED = "The HRMS service could not answer just now. Try again later.";
    static final String NOT_ALLOWED = "Not available: the signed-in user is not allowed to see this";

    /** The steps of the screens, carried by the tools so the model can answer "how do I" without guessing. */
    static final String HOW_TO = "How it is done on the screens: an employee resigns on My portal, Resignation; their"
            + " reporting manager agrees the last working day on the exit page or in Approvals; HR confirms it on"
            + " HRMS, Exits. HR records any other exit (termination, retirement, death, disablement, or a resignation"
            + " on paper) with Record an exit on HRMS, Exits; it is confirmed at once. After confirming, HR, the"
            + " tenant admin and the manager tick the clearance items on the exit page (a waiver needs a reason). From"
            + " the day after the last working day HR presses Mark as left: the employee becomes Terminated. Full and"
            + " final: Payroll, Final settlements, Start settlement; the form fills from the confirmed exit, and a"
            + " settlement can be started for someone already Terminated. Letters: the experience letter opens from"
            + " the last working day; the relieving letter once the employee is marked as left and the final"
            + " settlement is paid (without Payroll: once the clearance is complete). HR opens them on the exit page;"
            + " the leaver on My portal, Resignation. The exit settings screen holds the checklist and the signatory.";

    static final int MAX_MATCHES = 10;
    static final int SEARCH_PAGE = 100;
    static final int MAX_SEARCH_PAGES = 50;

    private static final Logger log = LoggerFactory.getLogger(ExitAiToolProvider.class);
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final ExitReader exits;
    private final EmployeeQueryService employees;
    private final AiActionProposals proposals;
    private final List<AiTool> tools;

    public ExitAiToolProvider(ExitReader exits, EmployeeQueryService employees, AiActionProposals proposals) {
        this.exits = Objects.requireNonNull(exits, "exits must not be null");
        this.employees = Objects.requireNonNull(employees, "employees must not be null");
        this.proposals = Objects.requireNonNull(proposals, "proposals must not be null");
        this.tools = List.of(new Status(), new Own(), new ProposeRecord(), new ProposeResignation());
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

    // ── hrms.exit_status

    private final class Status implements AiTool {

        private final ObjectNode inputSchema = schema(Map.of("employee", employeeProperty()), "employee");

        @Override
        public String name() {
            return TOOL_STATUS;
        }

        @Override
        public String description() {
            return "Where a named employee's exit (resignation, termination, retirement) stands: stage, last working"
                    + " day, who acts next, clearance items still pending, which letters are ready, and the final"
                    + " settlement's state. Says so when there is none. Use it also for 'how do I start an exit for"
                    + " <name>' and 'how do I do full and final for a terminated employee': the answer carries the"
                    + " steps. " + HOW_TO;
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
        public List<String> requiredAnyOf() {
            return List.of(APPROVE);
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
                Optional<ExitResponse> found = exits.latestFor(employee.id());
                if (found.isEmpty()) {
                    out.put("message", NO_EXIT);
                    out.put("screenPath", LIST_PATH);
                    out.put("recordPath", RECORD_PATH);
                    out.put("howTo", HOW_TO);
                    return out;
                }
                describeExit(out, found.get(), false);
                out.put("screenPath", LIST_PATH);
                out.put("screenNote", "Open HRMS, Exits and click the employee's row to see the exit.");
                return AiToolResults.withoutIds(out);
            });
        }
    }

    // ── hrms.my_exit

    private final class Own implements AiTool {

        private final ObjectNode inputSchema = schema(Map.of());

        @Override
        public String name() {
            return TOOL_OWN;
        }

        @Override
        public String description() {
            return "The signed-in person's own resignation or exit: stage, last working day, what happens next,"
                    + " clearance items pending and which letters are ready. For 'where is my resignation'. Takes no"
                    + " input.";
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
                MyExitResponse mine = exits.mine();
                ObjectNode out = NODES.objectNode();
                if (mine.exit() == null
                        || ctx.employeeId() == null
                        || !ctx.employeeId().equals(mine.exit().employeeId())) {
                    out.put("message", NO_OWN);
                    if (mine.canResign()) {
                        put(
                                out,
                                "suggestedLastWorkingDay",
                                mine.suggestedLastWorkingDay() == null
                                        ? null
                                        : mine.suggestedLastWorkingDay().toString());
                        out.put("howToResign", "On My portal, Resignation: pick the last working day and submit.");
                    }
                    out.put("screenPath", OWN_PATH);
                    return out;
                }
                describeExit(out, mine.exit(), true);
                out.put("screenPath", OWN_PATH);
                return AiToolResults.withoutIds(out);
            });
        }
    }

    // ── hrms.propose_exit_record

    private final class ProposeRecord implements AiTool {

        private final ObjectNode inputSchema;

        ProposeRecord() {
            Map<String, ObjectNode> props = new LinkedHashMap<>();
            props.put("employee", employeeProperty());
            props.put(
                    "reason",
                    enumProperty(
                            "Why the employment ends. TERMINATION means the company ended it.",
                            AiToolInputs.constantNames(ExitReason.values())));
            props.put("lastWorkingDay", AiToolInputs.dateProperty("The last working day, as YYYY-MM-DD."));
            props.put(
                    "noticeDate",
                    AiToolInputs.dateProperty("The resignation date, or the day the company gave notice, as"
                            + " YYYY-MM-DD. Required for RESIGNATION and TERMINATION; optional for RETIREMENT; left"
                            + " out for DEATH and DISABLEMENT."));
            this.inputSchema = schema(props, "employee", "reason", "lastWorkingDay");
        }

        @Override
        public String name() {
            return TOOL_RECORD;
        }

        @Override
        public String description() {
            return "Proposes recording an exit for an employee (a resignation received on paper, termination,"
                    + " retirement, death or disablement). Nothing is saved: the user sees a card and must press"
                    + " Confirm. The exit is then saved waiting for HR, who confirms it on the exit page; the helper"
                    + " never confirms, agrees, cancels or marks anyone as left. Ask for the reason, the last working"
                    + " day and, for a resignation or termination, the notice date, if not given.";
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
                ExitReason reason = enumValue(args, "reason", ExitReason.class);
                if (reason == null) {
                    throw new BadInput("reason is required. Ask the user why the employee is leaving.");
                }
                LocalDate lastDay = date(args, "lastWorkingDay");
                if (lastDay == null) {
                    throw new BadInput("lastWorkingDay is required. Ask the user for the last working day.");
                }
                LocalDate noticeDate = date(args, "noticeDate");
                if (reason == ExitReason.DEATH || reason == ExitReason.DISABLEMENT) {
                    noticeDate = null;
                } else if (noticeDate == null
                        && (reason == ExitReason.RESIGNATION || reason == ExitReason.TERMINATION)) {
                    throw new BadInput("noticeDate is required for a resignation or a termination. Ask the user for"
                            + " the date of the resignation or of the notice.");
                }
                if (noticeDate != null && lastDay.isBefore(noticeDate)) {
                    throw new BadInput("The last working day must not be before the notice date.");
                }
                EmployeeSummaryResponse employee = one(who);
                Optional<ExitResponse> existing = exits.latestFor(employee.id());
                if (existing.isPresent() && existing.get().status().isLive()) {
                    throw new BadInput(ALREADY);
                }
                ExitRecordRequest request =
                        new ExitRecordRequest(employee.id(), reason, noticeDate, lastDay, null, null);
                String label = fullName(employee)
                        + (employee.employeeNumber() == null ? "" : " (" + employee.employeeNumber() + ")");
                AiProposedAction card = proposals.propose(
                        ctx, ExitRecordExecutor.ACTION_CODE, ExitRecordExecutor.payload(request, label));
                return AiToolResult.success(answer(card, "Nothing has been recorded yet."));
            } catch (BadInput e) {
                return AiToolResult.failure(e.getMessage());
            } catch (AccessDeniedException e) {
                return AiToolResult.failure(NOT_ALLOWED);
            } catch (IllegalArgumentException | IllegalStateException e) {
                return AiToolResult.failure(oneStep(e));
            } catch (RuntimeException e) {
                log.warn("AI tool {} failed: {}", TOOL_RECORD, e.toString());
                return AiToolResult.failure(SERVICE_FAILED);
            }
        }
    }

    // ── hrms.propose_resignation

    private final class ProposeResignation implements AiTool {

        private final ObjectNode inputSchema;

        ProposeResignation() {
            Map<String, ObjectNode> props = new LinkedHashMap<>();
            props.put(
                    "lastWorkingDay",
                    AiToolInputs.dateProperty("The last working day the employee asks for, as YYYY-MM-DD. Leave out to"
                            + " use the suggested day: today plus the notice period."));
            props.put(
                    "note",
                    NODES.objectNode()
                            .put("type", "string")
                            .put("maxLength", 2000)
                            .put("description", "An optional note to the manager and HR."));
            this.inputSchema = schema(props);
        }

        @Override
        public String name() {
            return TOOL_RESIGN;
        }

        @Override
        public String description() {
            return "Proposes the signed-in employee's own resignation. Nothing is sent: the user sees a card with the"
                    + " last working day and must press Confirm. Ask for the last working day, offering the suggested"
                    + " one (today plus the notice period), if not given. The manager then agrees the last day and HR"
                    + " confirms; the employee can withdraw until HR confirms.";
        }

        @Override
        public JsonNode inputSchema() {
            return inputSchema.deepCopy();
        }

        @Override
        public String requiredAction() {
            return SUBMIT_OWN;
        }

        @Override
        public boolean needsEmployee() {
            return true;
        }

        @Override
        public AiToolResult execute(AiToolContext ctx, JsonNode input) {
            try {
                JsonNode args = object(input, inputSchema);
                LocalDate lastDay = date(args, "lastWorkingDay");
                String note = text(args, "note");
                if (note != null && note.length() > 2000) {
                    throw new BadInput("note must be at most 2000 characters");
                }
                MyExitResponse mine = exits.mine();
                if (mine.exit() != null) {
                    throw new BadInput(ALREADY_OWN);
                }
                if (!mine.canResign()) {
                    throw new BadInput(CANNOT_RESIGN);
                }
                if (lastDay == null) {
                    lastDay = mine.suggestedLastWorkingDay();
                }
                if (lastDay == null) {
                    throw new BadInput("lastWorkingDay is required: no notice period is on record. Ask the user for"
                            + " the last working day.");
                }
                ResignRequest request = new ResignRequest(lastDay, note);
                AiProposedAction card = proposals.propose(
                        ctx, ResignationSubmitExecutor.ACTION_CODE, ResignationSubmitExecutor.payload(request));
                return AiToolResult.success(answer(card, "Nothing has been sent yet."));
            } catch (BadInput e) {
                return AiToolResult.failure(e.getMessage());
            } catch (AccessDeniedException e) {
                return AiToolResult.failure(NOT_ALLOWED);
            } catch (IllegalArgumentException | IllegalStateException e) {
                return AiToolResult.failure(oneStep(e));
            } catch (RuntimeException e) {
                log.warn("AI tool {} failed: {}", TOOL_RESIGN, e.toString());
                return AiToolResult.failure(SERVICE_FAILED);
            }
        }
    }

    // ── shared

    /** The exit in words: stage, dates, who acts next, pending clearance, letters and the settlement. */
    private static void describeExit(ObjectNode out, ExitResponse exit, boolean own) {
        out.put("stage", stageWords(exit.status()));
        put(out, "reason", reasonWords(exit.reason()));
        put(
                out,
                "lastWorkingDay",
                exit.lastWorkingDay() == null ? null : exit.lastWorkingDay().toString());
        put(
                out,
                "noticeDate",
                exit.noticeDate() == null ? null : exit.noticeDate().toString());
        out.put("whoActsNext", nextStep(exit, own));
        List<String> pending = exit.clearance() == null
                ? List.of()
                : exit.clearance().stream()
                        .filter(c -> c.status() == ClearanceStatus.PENDING)
                        .map(ClearanceResponse::title)
                        .toList();
        if (!pending.isEmpty()) {
            ArrayNode items = out.putArray("clearancePending");
            pending.forEach(items::add);
        }
        if (exit.letters() != null) {
            ArrayNode letters = out.putArray("letters");
            for (ExitLetterState letter : exit.letters()) {
                letters.addObject()
                        .put("letter", letter.kind().name().toLowerCase(Locale.ROOT) + " letter")
                        .put("ready", letter.available() ? "Ready to open" : String.valueOf(letter.notReadyReason()));
            }
        }
        if (!own) {
            FinalSettlementFacts.FinalSettlement settlement = exit.settlement();
            out.put(
                    "finalSettlement",
                    settlement == null
                            ? (exit.payrollModule()
                                    ? "Not started. Payroll starts it on Final settlements; the form fills from this"
                                            + " exit."
                                    : "The company does not use Payroll here.")
                            : settlementWords(settlement));
        }
    }

    static String nextStep(ExitResponse exit, boolean own) {
        return switch (exit.status()) {
            case SUBMITTED ->
                own
                        ? "Your manager agrees the last working day, then HR confirms. You can withdraw until then."
                        : "The reporting manager agrees the last working day, then HR confirms on the exit page. HR can"
                                + " also confirm now.";
            case WAITING_HR ->
                own
                        ? "HR confirms the last working day. You can withdraw until then."
                        : "HR confirms the last working day on the exit page.";
            case CONFIRMED ->
                exit.lastWorkingDay() == null
                        ? "Confirmed."
                        : "Confirmed. The last working day is " + exit.lastWorkingDay()
                                + ". From the day after, HR marks" + " the employee as left on the exit page.";
            case LEFT -> "Marked as left. Nothing is left to do on the exit itself.";
            case WITHDRAWN -> "Withdrawn by the employee.";
            case CANCELLED -> "Cancelled by HR.";
        };
    }

    static String stageWords(ExitStatus status) {
        return switch (status) {
            case SUBMITTED -> "Waiting for the manager";
            case WAITING_HR -> "Waiting for HR";
            case CONFIRMED -> "Confirmed";
            case LEFT -> "Left";
            case WITHDRAWN -> "Withdrawn";
            case CANCELLED -> "Cancelled";
        };
    }

    static String reasonWords(ExitReason reason) {
        if (reason == null) {
            return null;
        }
        return switch (reason) {
            case RESIGNATION -> "Resignation";
            case RETIREMENT -> "Retirement";
            case TERMINATION -> "Termination by the company";
            case DEATH -> "Death";
            case DISABLEMENT -> "Disablement";
        };
    }

    private static String settlementWords(FinalSettlementFacts.FinalSettlement s) {
        return switch (s.status()) {
            case DRAFT -> "Draft: payroll is preparing it.";
            case APPROVED -> "Approved, not paid yet.";
            case PAID -> s.paidOn() == null ? "Paid." : "Paid on " + s.paidOn() + ".";
        };
    }

    /** What the model reads: the card, and that the user must confirm. No ids. */
    static JsonNode answer(AiProposedAction card, String nothingYet) {
        ObjectNode out = NODES.objectNode();
        out.put("status", card.status().name());
        out.put("summary", card.summary());
        ArrayNode fields = out.putArray("fields");
        for (AiActionField field : card.fields()) {
            fields.addObject().put("label", field.label()).put("value", field.value());
        }
        out.put("note", nothingYet + " The user must press Confirm on the card.");
        return out;
    }

    private static String oneStep(RuntimeException e) {
        return e.getMessage() != null && e.getMessage().contains("already proposed")
                ? "One step at a time. Ask the user about the next one."
                : e.getMessage();
    }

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
     * The one live employee with that number, or else that full name, as {@code SettlementAiToolProvider} finds one:
     * only for a caller who may search employees. A leaver already terminated is still found; a deleted employee
     * answers like an unknown one.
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

    private static void put(ObjectNode out, String name, String value) {
        if (value != null && !value.isBlank()) {
            out.put(name, value);
        }
    }
}
