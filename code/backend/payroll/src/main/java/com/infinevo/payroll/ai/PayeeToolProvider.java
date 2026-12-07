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
import com.infinevo.core.ai.AiToolInputs.BadInput;
import com.infinevo.core.ai.AiToolProvider;
import com.infinevo.core.ai.AiToolResult;
import com.infinevo.core.ai.AiUntrustedText;
import com.infinevo.core.ai.action.AiActionProposals;
import com.infinevo.payroll.payee.PanStatus;
import com.infinevo.payroll.payee.PayeeCertificateResponse;
import com.infinevo.payroll.payee.PayeeConflictException;
import com.infinevo.payroll.payee.PayeeConstitution;
import com.infinevo.payroll.payee.PayeeController;
import com.infinevo.payroll.payee.PayeeFilter;
import com.infinevo.payroll.payee.PayeeNotFoundException;
import com.infinevo.payroll.payee.PayeeRequest;
import com.infinevo.payroll.payee.PayeeResponse;
import com.infinevo.payroll.payee.PayeeService;
import com.infinevo.payroll.payee.PayeeStatus;
import com.infinevo.payroll.payee.PayeeType;
import com.infinevo.payroll.payee.PayeeValidationException;
import com.infinevo.payroll.tds.PanCheck;
import com.infinevo.payroll.tdsrate.TdsPayeeRateResponse;
import com.infinevo.payroll.tdsrate.TdsPayeeRateService;
import com.infinevo.payroll.tdsrate.TdsRateNotFoundException;
import com.infinevo.payroll.tdsrate.TdsRateText;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * W-125.6 "AI helper": the read tool {@code payroll.payee_lookup} (a payee by name: type, kind, PAN status, own rate
 * against the company rate, certificates in force) and {@code payroll.propose_payee_create}, which checks an outside
 * payee as the screen does and proposes it behind Confirm ({@link PayeeCreateExecutor}).
 *
 * <p>Never to the model: an id, a PAN, a bank detail. Names and addresses are other people's text and go wrapped
 * ({@link AiUntrustedText}). Bank details are entered on the screen only.
 */
@Component
public class PayeeToolProvider implements AiToolProvider {

    static final String TOOL_LOOKUP = "payroll.payee_lookup";
    static final String TOOL_PROPOSE = "payroll.propose_payee_create";
    static final String READ = PayeeController.READ;
    static final String MANAGE = PayeeController.MANAGE;

    static final String SCREEN = "Payroll, Payees and bills";
    static final int MAX_RESULTS = 10;
    static final int MAX_NAME = 200;

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final PayeeService payees;
    private final TdsPayeeRateService rates;
    private final AiActionProposals proposals;

    public PayeeToolProvider(PayeeService payees, TdsPayeeRateService rates, AiActionProposals proposals) {
        this.payees = Objects.requireNonNull(payees, "payees must not be null");
        this.rates = Objects.requireNonNull(rates, "rates must not be null");
        this.proposals = Objects.requireNonNull(proposals, "proposals must not be null");
    }

    @Override
    public List<AiTool> tools() {
        return List.of(new Lookup(), new Propose());
    }

    private static ObjectNode textProperty(int max, String description) {
        return NODES.objectNode().put("type", "string").put("maxLength", max).put("description", description);
    }

    // ── payroll.payee_lookup

    private final class Lookup implements AiTool {

        private final ObjectNode inputSchema = schema(Map.of(
                "name",
                textProperty(
                        MAX_NAME,
                        "Part of the payee's name, for example a consultant's name or a firm such as ABC Caterers."
                                + " Leave out to list the payees.")));

        @Override
        public String name() {
            return TOOL_LOOKUP;
        }

        @Override
        public String description() {
            return "Finds consultants, contractors and directors paid outside the pay run (payees) by name. Per payee:"
                    + " linked to a person record or an outside party, the constitution, the default payment kind,"
                    + " whether a valid PAN is held (never the PAN), the payee's own TDS rate beside the company's"
                    + " rate, the fee rate, open or closed, and lower-deduction certificates in force today. At most "
                    + MAX_RESULTS + " payees. Managed on the screen " + SCREEN + ".";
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
                String wanted = text(args, "name");
                String needle = wanted == null ? null : wanted.toLowerCase(Locale.ROOT);
                List<PayeeResponse> found = payees.list(PayeeFilter.all()).stream()
                        .filter(p -> needle == null
                                || (p.name() != null
                                        && p.name().toLowerCase(Locale.ROOT).contains(needle)))
                        .toList();
                ObjectNode out = NODES.objectNode();
                out.put("currency", PayrollAiToolResults.CURRENCY);
                out.put("matches", found.size());
                ArrayNode list = out.putArray("payees");
                for (PayeeResponse p : found.stream().limit(MAX_RESULTS).toList()) {
                    list.add(payee(p, inForce(p)));
                }
                if (found.size() > MAX_RESULTS) {
                    out.put("note", "Only the first " + MAX_RESULTS + " are shown. Ask the user for more of the name.");
                }
                if (found.isEmpty()) {
                    out.put("note", wanted == null ? "There are no payees yet." : "No payee matches that name.");
                }
                out.put("screen", SCREEN);
                return AiToolResult.success(out);
            } catch (BadInput e) {
                return AiToolResult.failure(e.getMessage());
            }
        }
    }

    private List<PayeeCertificateResponse> inForce(PayeeResponse p) {
        try {
            return payees.certificates(p.id()).stream()
                    .filter(PayeeCertificateResponse::inForceToday)
                    .toList();
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    /** One payee for the model: words and formatted values; no id, no PAN, no bank; name and address wrapped. */
    static ObjectNode payee(PayeeResponse p, List<PayeeCertificateResponse> certificates) {
        ObjectNode o = NODES.objectNode();
        o.set("name", AiUntrustedText.wrap(p.name() == null ? "Name not known" : p.name()));
        o.put(
                "type",
                p.payeeType() == PayeeType.LINKED
                        ? "Linked to a person record (a consultant or director with their own login)"
                        : "Outside party (not on the people list)");
        o.put("constitution", p.constitution() == null ? "Not known" : constitutionText(p.constitution()));
        o.put("paymentKind", p.defaultKindName());
        o.put("pan", panText(p.panStatus()));
        if (p.ownRatePercent() != null) {
            o.put("ownRate", TdsRateText.percent(p.ownRatePercent()));
            ObjectNode reason = AiUntrustedText.wrap(p.ownRateReason());
            if (reason != null) {
                o.set("ownRateReason", reason);
            }
        } else {
            o.put("ownRate", "None: the company rate applies");
        }
        if (p.companyRatePercent() != null) {
            o.put("companyRate", TdsRateText.percent(p.companyRatePercent()));
        }
        if (p.feeBasis() != null && p.feeRate() != null) {
            o.put(
                    "feeRate",
                    TdsRateText.rupees(p.feeRate()) + " " + p.feeBasis().name().toLowerCase(Locale.ROOT));
        }
        o.put(
                "status",
                p.status() == PayeeStatus.ACTIVE
                        ? "Open"
                        : "Closed from " + p.closedOn() + "; bills dated up to that day are still allowed");
        ArrayNode certs = o.putArray("certificatesInForce");
        for (PayeeCertificateResponse c : certificates) {
            certs.addObject()
                    .put("paymentKind", c.kindName())
                    .put("rate", TdsRateText.percent(c.ratePercent()))
                    .put("validTo", c.validTo().toString())
                    .put("amountLimit", TdsRateText.rupees(c.amountLimit()));
        }
        ObjectNode address = AiUntrustedText.wrap(p.address());
        if (address != null) {
            o.set("address", address);
        }
        if (!p.warnings().isEmpty()) {
            o.put("warning", String.join(" ", p.warnings()));
        }
        return o;
    }

    static String panText(PanStatus status) {
        return switch (status) {
            case VALID -> "Valid PAN held";
            case MISSING -> "No valid PAN: TDS at the higher no-PAN rate";
            case INOPERATIVE -> "PAN not linked with Aadhaar: TDS at the higher no-PAN rate";
        };
    }

    static String constitutionText(PayeeConstitution c) {
        String w = c.words();
        return Character.toUpperCase(w.charAt(0)) + w.substring(1);
    }

    // ── payroll.propose_payee_create

    private final class Propose implements AiTool {

        private final ObjectNode inputSchema;

        Propose() {
            Map<String, ObjectNode> props = new LinkedHashMap<>();
            props.put("name", textProperty(MAX_NAME, "The payee's legal name, as on the PAN."));
            ObjectNode constitution = textProperty(
                    16, "INDIVIDUAL, HUF, FIRM (also an LLP), COMPANY or OTHER (trust, AOP, BOI, government).");
            ArrayNode values = constitution.putArray("enum");
            for (PayeeConstitution c : PayeeConstitution.values()) {
                values.add(c.name());
            }
            props.put("constitution", constitution);
            props.put(
                    "kind",
                    textProperty(
                            128,
                            "The default payment kind: its code (PROFESSIONAL_FEES, TECHNICAL_FEES,"
                                    + " CONTRACTOR_INDIVIDUAL, CONTRACTOR_OTHER, DIRECTOR_FEES) or its name."));
            props.put(
                    "pan",
                    textProperty(
                            10,
                            "The PAN, ten characters, if the user gave it. Leave out when not known; never invent."));
            this.inputSchema = schema(props, "name", "constitution", "kind");
        }

        @Override
        public String name() {
            return TOOL_PROPOSE;
        }

        @Override
        public String description() {
            return "Proposes adding an outside payee (a contractor firm, a professional, an outside director) with its"
                    + " name, constitution, default payment kind and PAN. Nothing is saved: the user sees a card and"
                    + " must press Confirm. Bank details, a fee rate and an own TDS rate are entered on the screen "
                    + SCREEN + ", never here. A consultant with a person record is linked on the screen.";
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
                String name = text(args, "name");
                String constitution = text(args, "constitution");
                String kind = text(args, "kind");
                if (name == null || constitution == null || kind == null) {
                    throw new BadInput("name, constitution and kind are required. Ask the user.");
                }
                String pan = text(args, "pan");
                if (pan != null && PanCheck.normalised(pan) == null) {
                    throw new BadInput("That PAN is not ten characters in the form AAAAA9999A. Ask the user again.");
                }
                TdsPayeeRateResponse kindRow = TdsPayeeRateToolProvider.find(rates.list(), kind);
                boolean exists = payees.list(PayeeFilter.all()).stream()
                        .anyMatch(p -> p.payeeType() == PayeeType.OUTSIDE
                                && p.status() == PayeeStatus.ACTIVE
                                && p.name() != null
                                && p.name().equalsIgnoreCase(name));
                if (exists) {
                    throw new BadInput("An open payee with that name already exists. Use " + TOOL_LOOKUP + ".");
                }
                PayeeRequest request = PayeeRequest.outside(
                        name, constitution, kindRow.kindCode(), pan == null ? null : PanCheck.normalised(pan));
                payees.check(request);
                AiProposedAction card = proposals.propose(
                        ctx, PayeeCreateExecutor.ACTION_CODE, PayeeCreateExecutor.payload(request, kindRow.name()));
                return AiToolResult.success(BankFileTemplateToolProvider.answer(card));
            } catch (BadInput
                    | TdsRateNotFoundException
                    | PayeeNotFoundException
                    | PayeeConflictException
                    | PayeeValidationException e) {
                // No refusal sentence repeats the PAN (PayeeServiceImpl#checked).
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
        if (s.length() > MAX_NAME) {
            throw new BadInput(name + " must be at most " + MAX_NAME + " characters");
        }
        return s.isEmpty() ? null : s;
    }
}
