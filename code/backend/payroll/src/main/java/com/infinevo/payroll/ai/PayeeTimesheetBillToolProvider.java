package com.infinevo.payroll.ai;

import static com.infinevo.core.ai.AiToolInputs.rejectUnknown;
import static com.infinevo.core.ai.AiToolInputs.schema;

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
import com.infinevo.core.ai.AiUntrustedText;
import com.infinevo.core.ai.action.AiActionProposals;
import com.infinevo.payroll.payee.PayeeConflictException;
import com.infinevo.payroll.payee.PayeeNotFoundException;
import com.infinevo.payroll.payee.PayeeResponse;
import com.infinevo.payroll.payee.PayeeService;
import com.infinevo.payroll.payee.PayeeValidationException;
import com.infinevo.payroll.payee.bill.PayeeBillController;
import com.infinevo.payroll.payee.bill.PayeeBillUnit;
import com.infinevo.payroll.payee.bill.TimesheetBillRequest;
import com.infinevo.payroll.payee.bill.TimesheetBillService;
import com.infinevo.payroll.payee.bill.TimesheetHoursPreview;
import com.infinevo.payroll.tdsrate.TdsRateText;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * W-125.9 §7: the read tool {@code payroll.payee_timesheet_hours} (for a payee named by the user and a month: the
 * approved hours, days, pending hours and what a bill would come to) and
 * {@code payroll.propose_payee_bill_from_timesheet}, which checks the bill as the screen does and proposes it behind
 * Confirm ({@link PayeeBillFromTimesheetExecutor}) with hours, rate, amount, GST and TDS on the card.
 *
 * <p>Never to the model: an id. Payee and project names are other people's text and go wrapped
 * ({@link AiUntrustedText}). The helper makes a draft only; approving and paying stay on the screen.
 */
@Component
public class PayeeTimesheetBillToolProvider implements AiToolProvider {

    static final String TOOL_READ = "payroll.payee_timesheet_hours";
    static final String TOOL_PROPOSE = "payroll.propose_payee_bill_from_timesheet";
    static final String READ = PayeeBillController.READ;
    static final String MANAGE = PayeeBillController.MANAGE;

    static final String SCREEN = "Payroll, Payees and bills, Bills, New bill, From timesheet";
    static final int MAX_TEXT = 200;

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final PayeeService payees;
    private final TimesheetBillService timesheetBills;
    private final AiActionProposals proposals;
    private final Clock clock;

    @Autowired
    public PayeeTimesheetBillToolProvider(
            PayeeService payees, TimesheetBillService timesheetBills, AiActionProposals proposals) {
        this(payees, timesheetBills, proposals, Clock.system(INDIA));
    }

    PayeeTimesheetBillToolProvider(
            PayeeService payees, TimesheetBillService timesheetBills, AiActionProposals proposals, Clock clock) {
        this.payees = Objects.requireNonNull(payees, "payees must not be null");
        this.timesheetBills = Objects.requireNonNull(timesheetBills, "timesheetBills must not be null");
        this.proposals = Objects.requireNonNull(proposals, "proposals must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public List<AiTool> tools() {
        return List.of(new Read(), new Propose());
    }

    private static ObjectNode textProperty(int max, String description) {
        return NODES.objectNode().put("type", "string").put("maxLength", max).put("description", description);
    }

    private static ObjectNode monthProperty() {
        return NODES.objectNode()
                .put("type", "string")
                .put("pattern", "^\\d{4}-\\d{2}$")
                .put("description", "The month, YYYY-MM. Left out: last month.");
    }

    /** The month asked, or last month. */
    private YearMonth month(JsonNode args) {
        String m = text(args, "month");
        if (m == null) {
            return YearMonth.now(clock).minusMonths(1);
        }
        try {
            return YearMonth.parse(m);
        } catch (DateTimeParseException e) {
            throw new BadInput("month must be YYYY-MM");
        }
    }

    // ── payroll.payee_timesheet_hours

    private final class Read implements AiTool {

        private final ObjectNode inputSchema;

        Read() {
            Map<String, ObjectNode> props = new LinkedHashMap<>();
            props.put("payee", textProperty(MAX_TEXT, "The payee's name, or part of it, as the user gave it."));
            props.put("month", monthProperty());
            this.inputSchema = schema(props, "payee");
        }

        @Override
        public String name() {
            return TOOL_READ;
        }

        @Override
        public String description() {
            return "For a consultant payee paid by the hour or day and linked to a person who fills timesheets, and a"
                    + " month: the approved timesheet hours, days worked, hours per project, hours still waiting for"
                    + " approval, hours of the month already on a bill, the rate and what a bill would come to before"
                    + " GST and TDS. Bills are made on the screen " + SCREEN + ".";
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
            try {
                JsonNode args = object(input, inputSchema);
                String wanted = text(args, "payee");
                if (wanted == null) {
                    throw new BadInput("payee is required. Ask the user which payee.");
                }
                YearMonth month = month(args);
                PayeeResponse p = PayeeBillToolProvider.onePayee(payees, wanted);
                TimesheetHoursPreview h = timesheetBills.preview(p.id(), month.atDay(1), month.atEndOfMonth());
                return AiToolResult.success(hours(h, p.name()));
            } catch (PayeeBillToolProvider.MoreThanOne e) {
                return PayeeBillToolProvider.moreThanOne(e);
            } catch (BadInput | PayeeNotFoundException | PayeeConflictException | PayeeValidationException e) {
                return AiToolResult.failure(e.getMessage());
            }
        }
    }

    /** The preview for the model: no ids; payee and project names wrapped. */
    static ObjectNode hours(TimesheetHoursPreview h, String payeeName) {
        boolean hourly = h.unit() == PayeeBillUnit.HOUR;
        ObjectNode out = NODES.objectNode();
        out.put("currency", PayrollAiToolResults.CURRENCY);
        out.set("payee", AiUntrustedText.wrap(payeeName));
        out.put("period", h.from() + " to " + h.to());
        out.put("rate", TdsRateText.rupees(h.rate()) + (hourly ? " an hour" : " a day"));
        out.put("approvedHours", h.approvedHours().toPlainString());
        out.put("daysWorked", h.daysWorked());
        out.put("pendingHours", h.pendingHours().toPlainString());
        ArrayNode projects = out.putArray("byProject");
        for (TimesheetHoursPreview.ProjectRow r : h.byProject()) {
            ObjectNode o = projects.addObject();
            ObjectNode name = AiUntrustedText.wrap(r.projectName());
            if (name != null) {
                o.set("project", name);
            }
            o.put("hours", r.hours().toPlainString());
        }
        if (h.alreadyBilledHours().signum() > 0 || h.alreadyBilledDays().signum() > 0) {
            out.put(
                    "alreadyBilled",
                    (hourly ? h.alreadyBilledHours() + " hours" : h.alreadyBilledDays() + " days") + ", "
                            + TdsRateText.rupees(h.alreadyBilledAmount()));
        }
        out.put("toBill", h.quantity().toPlainString() + (hourly ? " hours" : " days"));
        out.put("amountBeforeGst", TdsRateText.rupees(h.amount()));
        if (!h.canBill()) {
            out.put("cannotBill", h.blockedReason());
        }
        if (!h.warnings().isEmpty()) {
            ArrayNode w = out.putArray("warnings");
            h.warnings().forEach(w::add);
        }
        out.put("note", "TDS is worked out when the bill is made; GST is added from the payee's invoice.");
        out.put("screen", SCREEN);
        return out;
    }

    // ── payroll.propose_payee_bill_from_timesheet

    private final class Propose implements AiTool {

        private final ObjectNode inputSchema;

        Propose() {
            Map<String, ObjectNode> props = new LinkedHashMap<>();
            props.put("payee", textProperty(MAX_TEXT, "The payee's name, as on the Payees screen."));
            props.put("month", monthProperty());
            props.put(
                    "gst",
                    NODES.objectNode()
                            .put("type", "number")
                            .put("minimum", 0)
                            .put("description", "The GST on the payee's invoice, in rupees. 0 or left out when none."));
            props.put(
                    "gstShownSeparately",
                    NODES.objectNode()
                            .put("type", "boolean")
                            .put(
                                    "description",
                                    "True (the default) when the invoice shows GST separately: TDS is then on the"
                                            + " amount before GST."));
            props.put(
                    "creditDate",
                    AiToolInputs.dateProperty("The day the expense is booked, YYYY-MM-DD. Left out: today."));
            props.put("invoiceNumber", textProperty(50, "The payee's invoice number, if the user gave it."));
            this.inputSchema = schema(props, "payee");
        }

        @Override
        public String name() {
            return TOOL_PROPOSE;
        }

        @Override
        public String description() {
            return "Proposes a draft bill for a consultant payee from the approved timesheet hours of a month, times"
                    + " the payee's hourly or daily rate. Nothing is saved: the user sees a card with the hours, rate,"
                    + " amount, GST and the TDS it would get, and must press Confirm, which saves a draft only."
                    + " Approving, marking paid and cancelling are done on the screen Payroll, Payees and bills, Bills, never"
                    + " here.";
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
                String wanted = text(args, "payee");
                if (wanted == null) {
                    throw new BadInput("payee is required. Ask the user which payee.");
                }
                YearMonth month = month(args);
                LocalDate creditDate = AiToolInputs.date(args, "creditDate");
                BigDecimal gst = number(args, "gst");
                JsonNode shown = args.get("gstShownSeparately");
                if (shown != null && !shown.isNull() && !shown.isBoolean()) {
                    throw new BadInput("gstShownSeparately must be true or false");
                }
                Boolean gstShown = shown == null || shown.isNull() ? Boolean.TRUE : shown.asBoolean();
                PayeeResponse p = PayeeBillToolProvider.onePayee(payees, wanted);
                TimesheetBillRequest request = new TimesheetBillRequest(
                        p.id(),
                        month.atDay(1),
                        month.atEndOfMonth(),
                        creditDate == null ? LocalDate.now(clock) : creditDate,
                        text(args, "invoiceNumber"),
                        gst == null ? BigDecimal.ZERO : gst,
                        gstShown,
                        null);
                // The screen's checks first: no linked person, no rate, overlap, nothing new are told, not proposed.
                timesheetBills.previewBill(request);
                AiProposedAction card = proposals.propose(
                        ctx,
                        PayeeBillFromTimesheetExecutor.ACTION_CODE,
                        PayeeBillFromTimesheetExecutor.payload(request, p.name()));
                return AiToolResult.success(BankFileTemplateToolProvider.answer(card));
            } catch (PayeeBillToolProvider.MoreThanOne e) {
                return PayeeBillToolProvider.moreThanOne(e);
            } catch (BadInput | PayeeNotFoundException | PayeeConflictException | PayeeValidationException e) {
                return AiToolResult.failure(e.getMessage());
            } catch (IllegalArgumentException | IllegalStateException e) {
                return AiToolResult.failure(
                        e.getMessage() != null && e.getMessage().contains("already proposed")
                                ? "One step at a time. Ask the user about the next one."
                                : e.getMessage());
            }
        }
    }

    // ── inputs

    private static JsonNode object(JsonNode input, ObjectNode schema) {
        JsonNode args = input == null || input.isNull() ? NODES.objectNode() : input;
        if (!args.isObject()) {
            throw new BadInput("input must be a JSON object");
        }
        rejectUnknown(args, schema.path("properties"));
        return args;
    }

    private static String text(JsonNode args, String name) {
        JsonNode v = args.get(name);
        if (v == null || v.isNull()) {
            return null;
        }
        if (!v.isTextual()) {
            throw new BadInput(name + " must be text");
        }
        String s = v.asText().trim();
        if (s.length() > MAX_TEXT) {
            throw new BadInput(name + " must be at most " + MAX_TEXT + " characters");
        }
        return s.isEmpty() ? null : s;
    }

    private static BigDecimal number(JsonNode args, String name) {
        JsonNode v = args.get(name);
        if (v == null || v.isNull()) {
            return null;
        }
        BigDecimal value;
        if (v.isNumber()) {
            value = v.decimalValue();
        } else if (v.isTextual()) {
            try {
                value = new BigDecimal(v.asText().trim().replace(",", ""));
            } catch (NumberFormatException e) {
                throw new BadInput(name + " must be a number of rupees");
            }
        } else {
            throw new BadInput(name + " must be a number of rupees");
        }
        if (value.signum() < 0) {
            throw new BadInput(name + " must not be negative");
        }
        return value.stripTrailingZeros().scale() < 0 ? value.setScale(0) : value;
    }
}
