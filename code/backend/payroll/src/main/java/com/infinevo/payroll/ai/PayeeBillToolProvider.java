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
import com.infinevo.payroll.challan.TdsQuarter;
import com.infinevo.payroll.payee.PayeeConflictException;
import com.infinevo.payroll.payee.PayeeFilter;
import com.infinevo.payroll.payee.PayeeNotFoundException;
import com.infinevo.payroll.payee.PayeeResponse;
import com.infinevo.payroll.payee.PayeeService;
import com.infinevo.payroll.payee.PayeeValidationException;
import com.infinevo.payroll.payee.bill.PayeeBillController;
import com.infinevo.payroll.payee.bill.PayeeBillFilter;
import com.infinevo.payroll.payee.bill.PayeeBillRequest;
import com.infinevo.payroll.payee.bill.PayeeBillResponse;
import com.infinevo.payroll.payee.bill.PayeeBillService;
import com.infinevo.payroll.payee.bill.PayeeBillSource;
import com.infinevo.payroll.payee.bill.PayeeBillStatus;
import com.infinevo.payroll.payee.bill.PayeeTdsLedgerRow;
import com.infinevo.payroll.tdsrate.TdsPayeeRateEffective;
import com.infinevo.payroll.tdsrate.TdsPayeeRateService;
import com.infinevo.payroll.tdsrate.TdsRateNotFoundException;
import com.infinevo.payroll.tdsrate.TdsRateText;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * W-125.7 "AI helper": the read tool {@code payroll.payee_bill_tds} (for a payee named by the user: the last bills,
 * the rate used and why, the threshold position, catch-up and recovery carried) and
 * {@code payroll.propose_payee_bill_draft}, which checks a fixed-fee bill as the screen does and proposes it behind
 * Confirm ({@link PayeeBillDraftExecutor}) with the TDS preview on the card.
 *
 * <p>Never to the model: an id or a PAN (only its status). Payee names, invoice numbers and descriptions are other
 * people's text and go wrapped ({@link AiUntrustedText}). The helper never approves, cancels or marks a bill paid.
 */
@Component
public class PayeeBillToolProvider implements AiToolProvider {

    static final String TOOL_READ = "payroll.payee_bill_tds";
    static final String TOOL_PROPOSE = "payroll.propose_payee_bill_draft";
    static final String READ = PayeeBillController.READ;
    static final String MANAGE = PayeeBillController.MANAGE;

    static final String SCREEN = "Payroll, Payees and bills, Bills";
    static final int MAX_BILLS = 5;
    static final int MAX_MATCHES = 10;
    static final int MAX_TEXT = 200;

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final PayeeService payees;
    private final PayeeBillService bills;
    private final TdsPayeeRateService rates;
    private final AiActionProposals proposals;
    private final Clock clock;

    @Autowired
    public PayeeBillToolProvider(
            PayeeService payees, PayeeBillService bills, TdsPayeeRateService rates, AiActionProposals proposals) {
        this(payees, bills, rates, proposals, Clock.system(INDIA));
    }

    PayeeBillToolProvider(
            PayeeService payees,
            PayeeBillService bills,
            TdsPayeeRateService rates,
            AiActionProposals proposals,
            Clock clock) {
        this.payees = Objects.requireNonNull(payees, "payees must not be null");
        this.bills = Objects.requireNonNull(bills, "bills must not be null");
        this.rates = Objects.requireNonNull(rates, "rates must not be null");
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

    private static ObjectNode numberProperty(String description) {
        return NODES.objectNode().put("type", "number").put("minimum", 0).put("description", description);
    }

    /** The one payee whose name matches: exactly first, else the only one containing it. */
    private PayeeResponse onePayee(String wanted) {
        return onePayee(payees, wanted);
    }

    /** As {@link #onePayee(String)}, for W-125.9's timesheet tools. */
    static PayeeResponse onePayee(PayeeService payees, String wanted) {
        String w = wanted.trim().toLowerCase(Locale.ROOT);
        List<PayeeResponse> all = payees.list(PayeeFilter.all());
        List<PayeeResponse> exact = all.stream()
                .filter(p ->
                        p.name() != null && p.name().toLowerCase(Locale.ROOT).equals(w))
                .toList();
        if (exact.size() == 1) {
            return exact.get(0);
        }
        List<PayeeResponse> partial = all.stream()
                .filter(p ->
                        p.name() != null && p.name().toLowerCase(Locale.ROOT).contains(w))
                .toList();
        if (partial.size() == 1) {
            return partial.get(0);
        }
        if (partial.isEmpty()) {
            throw new BadInput(
                    "No payee matches that name. Ask the user for the payee's name as on the Payees screen.");
        }
        throw new MoreThanOne(partial);
    }

    /** More than one payee matches: their names go back to the model, wrapped. */
    static final class MoreThanOne extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final transient List<PayeeResponse> matches;

        MoreThanOne(List<PayeeResponse> matches) {
            super("More than one payee matches that name. Ask the user which one.");
            this.matches = List.copyOf(matches);
        }
    }

    static AiToolResult moreThanOne(MoreThanOne e) {
        ObjectNode out = NODES.objectNode();
        out.put("note", e.getMessage());
        ArrayNode names = out.putArray("matches");
        e.matches.stream().limit(MAX_MATCHES).forEach(p -> names.add(AiUntrustedText.wrap(p.name())));
        return AiToolResult.success(out);
    }

    // ── payroll.payee_bill_tds

    private final class Read implements AiTool {

        private final ObjectNode inputSchema = schema(
                Map.of("payee", textProperty(MAX_TEXT, "The payee's name, or part of it, as the user gave it.")),
                "payee");

        @Override
        public String name() {
            return TOOL_READ;
        }

        @Override
        public String description() {
            return "Explains the TDS on a payee's bills (consultants, contractors and directors paid outside the pay"
                    + " run). For the payee named: whether a valid PAN is held (never the PAN), the threshold position"
                    + " this tax year per payment kind, any TDS carried to recover from the next bill, and the last "
                    + MAX_BILLS + " bills with amount, GST, status, TDS, the rate used and why (company rate, the"
                    + " payee's own rate, a lower-deduction certificate, no PAN, or below the threshold) and any"
                    + " catch-up of earlier bills. Bills are made and approved on the screen " + SCREEN + ".";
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
                PayeeResponse p = onePayee(wanted);
                List<PayeeBillResponse> all = bills.list(new PayeeBillFilter(p.id(), null, null, null, null));
                ObjectNode out = NODES.objectNode();
                out.put("currency", PayrollAiToolResults.CURRENCY);
                out.set("payee", AiUntrustedText.wrap(p.name()));
                out.put("pan", PayeeToolProvider.panText(p.panStatus()));
                if (p.ownRatePercent() != null) {
                    out.put("ownRate", TdsRateText.percent(p.ownRatePercent()));
                }
                out.set("thresholds", thresholds(p, all));
                all.stream()
                        .filter(b -> b.status().approved() && b.source() != PayeeBillSource.OPENING)
                        .filter(b -> b.approvedAt() != null)
                        .max(java.util.Comparator.comparing(PayeeBillResponse::approvedAt))
                        .filter(b -> b.recoveryCarried().signum() > 0)
                        .ifPresent(b -> out.put(
                                "recoveryCarried",
                                TdsRateText.rupees(b.recoveryCarried())
                                        + " of TDS was more than the last bill; it is recovered from the next one"));
                ArrayNode list = out.putArray("bills");
                for (PayeeBillResponse b : all.stream().limit(MAX_BILLS).toList()) {
                    list.add(bill(b));
                }
                if (all.isEmpty()) {
                    out.put("note", "This payee has no bills yet.");
                } else if (all.size() > MAX_BILLS) {
                    out.put("note", "Only the last " + MAX_BILLS + " of " + all.size() + " bills are shown.");
                }
                out.put("screen", SCREEN);
                return AiToolResult.success(out);
            } catch (MoreThanOne e) {
                return moreThanOne(e);
            } catch (BadInput | PayeeNotFoundException e) {
                return AiToolResult.failure(e.getMessage());
            }
        }
    }

    /** Per kind with a bill this tax year (and the payee's default kind): "₹40,000 of ₹50,000 used". */
    private ArrayNode thresholds(PayeeResponse p, List<PayeeBillResponse> all) {
        LocalDate today = LocalDate.now(clock);
        String fy = TdsQuarter.of(today).financialYear().label();
        Set<String> kinds = new LinkedHashSet<>();
        if (p.defaultKindCode() != null) {
            kinds.add(p.defaultKindCode());
        }
        all.stream().filter(b -> fy.equals(b.financialYear())).forEach(b -> kinds.add(b.kindCode()));
        ArrayNode out = NODES.arrayNode();
        for (String kind : kinds) {
            BigDecimal used = all.stream()
                    .filter(b -> fy.equals(b.financialYear())
                            && kind.equals(b.kindCode())
                            && b.status().approved())
                    .map(PayeeBillResponse::tdsBase)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            ObjectNode o = out.addObject();
            o.put("taxYear", fy);
            try {
                TdsPayeeRateEffective e = rates.effective(kind, today);
                o.put("paymentKind", e.name());
                o.put("companyRate", TdsRateText.percent(e.ratePercent()));
                switch (e.thresholdRule()) {
                    case NONE -> o.put("threshold", "None: TDS from the first rupee");
                    case ANNUAL ->
                        o.put(
                                "threshold",
                                TdsRateText.rupees(used) + " of " + TdsRateText.rupees(e.annualThreshold())
                                        + " a year used");
                    case SINGLE_OR_ANNUAL ->
                        o.put(
                                "threshold",
                                TdsRateText.rupees(used) + " of " + TdsRateText.rupees(e.annualThreshold())
                                        + " a year used; also taxed when one bill is more than "
                                        + TdsRateText.rupees(e.singleBillThreshold()));
                    default -> o.put("threshold", e.thresholdRule().name());
                }
            } catch (TdsRateNotFoundException ex) {
                o.put("paymentKind", kind);
                o.put("threshold", TdsRateText.rupees(used) + " used; no rule in force today");
            }
        }
        return out;
    }

    /** One bill for the model: no id; invoice number and description wrapped. */
    static ObjectNode bill(PayeeBillResponse b) {
        ObjectNode o = NODES.objectNode();
        o.put("paymentKind", b.kindName());
        o.put("creditDate", String.valueOf(b.creditDate()));
        o.put("status", statusText(b));
        if (b.source() == PayeeBillSource.OPENING) {
            o.put("source", "Opening entry: paid and taxed before the company used the app");
        } else if (b.source() == PayeeBillSource.TIMESHEET) {
            o.put("source", "From approved timesheet hours");
        }
        ObjectNode invoice = AiUntrustedText.wrap(b.invoiceNumber());
        if (invoice != null) {
            o.set("invoiceNumber", invoice);
        }
        ObjectNode description = AiUntrustedText.wrap(b.description());
        if (description != null) {
            o.set("description", description);
        }
        o.put("amount", TdsRateText.rupees(b.taxableAmount()));
        o.put(
                "gst",
                TdsRateText.rupees(b.gstAmount())
                        + (b.gstShownSeparately() ? ", shown separately" : ", not shown separately (TDS on it too)"));
        o.put("tdsBase", TdsRateText.rupees(b.tdsBase()));
        o.put(
                "tds",
                TdsRateText.rupees(b.tdsAmount())
                        + (b.status() == PayeeBillStatus.DRAFT ? " (preview: fixed on approval)" : ""));
        o.put("netPayable", TdsRateText.rupees(b.netPayable()));
        if (b.recoveryApplied().signum() > 0) {
            o.put("recovered", TdsRateText.rupees(b.recoveryApplied()) + " carried from an earlier bill");
        }
        if (b.recoveryCarried().signum() > 0) {
            o.put("recoveryCarried", TdsRateText.rupees(b.recoveryCarried()) + " carried to the next bill");
        }
        if (b.caughtUpByBillId() != null) {
            o.put("caughtUp", "Below the threshold when approved; taxed later by a catch-up on a later bill");
        }
        ArrayNode rows = o.putArray("deductions");
        for (PayeeTdsLedgerRow r : b.deductions()) {
            ObjectNode row = rows.addObject();
            row.put("amount", TdsRateText.rupees(r.amount()));
            row.put("rate", TdsRateText.percent(r.ratePercent()));
            row.put("why", PayeeBillDraftExecutor.reasonText(r.rateReason()));
            row.put("tds", TdsRateText.rupees(r.tdsAmount()));
            if (r.catchUp()) {
                row.put("catchUp", "Catch-up of an earlier bill below the threshold");
            }
            if (r.supersededBy() != null) {
                row.put("superseded", "Later taxed by a catch-up");
            }
            row.put("depositDue", String.valueOf(r.depositDueDate()));
        }
        return o;
    }

    private static String statusText(PayeeBillResponse b) {
        return switch (b.status()) {
            case DRAFT -> "Draft";
            case APPROVED -> "Approved, not paid";
            case PAID -> "Paid on " + b.paidOn();
            case CANCELLED -> "Cancelled";
        };
    }

    // ── payroll.propose_payee_bill_draft

    private final class Propose implements AiTool {

        private final ObjectNode inputSchema;

        Propose() {
            Map<String, ObjectNode> props = new LinkedHashMap<>();
            props.put("payee", textProperty(MAX_TEXT, "The payee's name, as on the Payees screen."));
            props.put("amount", numberProperty("The bill amount before GST, in rupees."));
            props.put("gst", numberProperty("The GST on the invoice, in rupees. 0 or left out when none."));
            props.put(
                    "gstShownSeparately",
                    NODES.objectNode()
                            .put("type", "boolean")
                            .put(
                                    "description",
                                    "True (the default) when the invoice shows GST separately: TDS is then on the"
                                            + " amount before GST."));
            props.put("creditDate", AiToolInputs.dateProperty("The day the expense is booked, YYYY-MM-DD."));
            props.put(
                    "kind",
                    textProperty(
                            128,
                            "The payment kind, only if not the payee's default: its code (PROFESSIONAL_FEES,"
                                    + " TECHNICAL_FEES, CONTRACTOR_INDIVIDUAL, CONTRACTOR_OTHER, DIRECTOR_FEES) or"
                                    + " its name."));
            props.put("invoiceNumber", textProperty(50, "The payee's invoice number, if the user gave it."));
            props.put("description", textProperty(MAX_TEXT, "What the bill is for, if the user said."));
            this.inputSchema = schema(props, "payee", "amount", "creditDate");
        }

        @Override
        public String name() {
            return TOOL_PROPOSE;
        }

        @Override
        public String description() {
            return "Proposes a draft fixed-fee bill for a payee (a consultant, contractor or director paid outside the"
                    + " pay run): amount, GST, credit date, invoice number. Nothing is saved: the user sees a card with"
                    + " the TDS it would get and must press Confirm, which saves a draft only. Approving, marking paid"
                    + " and cancelling are done on the screen " + SCREEN + ", never here.";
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
                BigDecimal amount = number(args, "amount");
                LocalDate creditDate = AiToolInputs.date(args, "creditDate");
                if (wanted == null || amount == null || creditDate == null) {
                    throw new BadInput("payee, amount and creditDate are required. Ask the user.");
                }
                BigDecimal gst = number(args, "gst");
                JsonNode shown = args.get("gstShownSeparately");
                if (shown != null && !shown.isNull() && !shown.isBoolean()) {
                    throw new BadInput("gstShownSeparately must be true or false");
                }
                Boolean gstShown = shown == null || shown.isNull() ? Boolean.TRUE : shown.asBoolean();
                String kind = text(args, "kind");
                String kindCode = kind == null
                        ? null
                        : TdsPayeeRateToolProvider.find(rates.list(), kind).kindCode();
                PayeeResponse p = onePayee(wanted);
                PayeeBillRequest request = PayeeBillRequest.fixedFee(
                        p.id(),
                        kindCode,
                        text(args, "invoiceNumber"),
                        creditDate,
                        text(args, "description"),
                        amount,
                        gst == null ? BigDecimal.ZERO : gst,
                        gstShown);
                bills.preview(request);
                AiProposedAction card = proposals.propose(
                        ctx, PayeeBillDraftExecutor.ACTION_CODE, PayeeBillDraftExecutor.payload(request, p.name()));
                return AiToolResult.success(BankFileTemplateToolProvider.answer(card));
            } catch (MoreThanOne e) {
                return moreThanOne(e);
            } catch (BadInput
                    | TdsRateNotFoundException
                    | PayeeNotFoundException
                    | PayeeConflictException
                    | PayeeValidationException e) {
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
