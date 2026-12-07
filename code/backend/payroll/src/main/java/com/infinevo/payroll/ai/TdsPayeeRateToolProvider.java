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
import com.infinevo.payroll.tdsrate.TdsPayeeRateController;
import com.infinevo.payroll.tdsrate.TdsPayeeRateHistoryResponse;
import com.infinevo.payroll.tdsrate.TdsPayeeRateRequest;
import com.infinevo.payroll.tdsrate.TdsPayeeRateResponse;
import com.infinevo.payroll.tdsrate.TdsPayeeRateService;
import com.infinevo.payroll.tdsrate.TdsPayeeRateValues;
import com.infinevo.payroll.tdsrate.TdsRateNotFoundException;
import com.infinevo.payroll.tdsrate.TdsRateSource;
import com.infinevo.payroll.tdsrate.TdsRateText;
import com.infinevo.payroll.tdsrate.TdsRateValidationException;
import com.infinevo.payroll.tdsrate.TdsThresholdRule;
import java.math.BigDecimal;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * W-125.5 "AI helper": the read tool {@code payroll.tds_payee_rates} (per kind the company rate, the suggestion, the
 * thresholds and the last change) and {@code payroll.propose_tds_payee_rate}, which checks a change as the screen does
 * and proposes it behind Confirm ({@link TdsPayeeRateSetExecutor}). Reading takes what the screen's {@code GET} takes;
 * proposing takes {@code payroll.tds_rate.manage}.
 */
@Component
public class TdsPayeeRateToolProvider implements AiToolProvider {

    static final String TOOL_READ = "payroll.tds_payee_rates";
    static final String TOOL_PROPOSE = "payroll.propose_tds_payee_rate";
    static final String MANAGE = TdsPayeeRateController.MANAGE;
    static final List<String> READ_ANY_OF = List.of("payroll.settings.manage", "payroll.statutory_report.read");

    static final String SCREEN = "Payroll, Payroll settings, TDS, Consultant rates";
    static final String NO_KIND = "No payment kind matches. The kinds are: ";
    static final int MAX_REASON = 500;

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final TdsPayeeRateService rates;
    private final AiActionProposals proposals;

    public TdsPayeeRateToolProvider(TdsPayeeRateService rates, AiActionProposals proposals) {
        this.rates = Objects.requireNonNull(rates, "rates must not be null");
        this.proposals = Objects.requireNonNull(proposals, "proposals must not be null");
    }

    @Override
    public List<AiTool> tools() {
        return List.of(new Read(), new Propose());
    }

    private static ObjectNode kindProperty() {
        return NODES.objectNode()
                .put("type", "string")
                .put("maxLength", 128)
                .put(
                        "description",
                        "The payment kind: its code (PROFESSIONAL_FEES, TECHNICAL_FEES, CONTRACTOR_INDIVIDUAL,"
                                + " CONTRACTOR_OTHER, DIRECTOR_FEES) or its name, for example professional fees.");
    }

    private static ObjectNode numberProperty(String description) {
        return NODES.objectNode().put("type", "number").put("minimum", 0).put("description", description);
    }

    // ── payroll.tds_payee_rates

    private final class Read implements AiTool {

        private final ObjectNode inputSchema = schema(Map.of("kind", kindProperty()));

        @Override
        public String name() {
            return TOOL_READ;
        }

        @Override
        public String description() {
            return "Lists the company's TDS rates for payments that are not salary: professional fees, technical"
                    + " services, contractors and director sitting fees. Per kind: the suggested legal rate, the"
                    + " company's own rate if it set one, the single-bill and yearly thresholds, the no-PAN rate, any"
                    + " warning (a rate below the suggestion or a threshold above it) and the last change with its"
                    + " reason. One kind if named. Set on the screen " + SCREEN + ".";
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
        public List<String> requiredAnyOf() {
            return READ_ANY_OF;
        }

        @Override
        public AiToolResult execute(AiToolContext ctx, JsonNode input) {
            try {
                JsonNode args = object(input, inputSchema);
                List<TdsPayeeRateResponse> rows = rates.list();
                String wanted = text(args, "kind");
                if (wanted != null) {
                    rows = List.of(find(rows, wanted));
                }
                ObjectNode out = NODES.objectNode();
                out.put("currency", PayrollAiToolResults.CURRENCY);
                ArrayNode kinds = out.putArray("kinds");
                for (TdsPayeeRateResponse row : rows) {
                    kinds.add(kind(row, lastChange(row.kindCode())));
                }
                out.put("screen", SCREEN);
                return AiToolResult.success(out);
            } catch (BadInput | TdsRateNotFoundException e) {
                return AiToolResult.failure(e.getMessage());
            }
        }
    }

    private TdsPayeeRateHistoryResponse lastChange(String kindCode) {
        try {
            List<TdsPayeeRateHistoryResponse> history = rates.history(kindCode);
            return history.isEmpty() ? null : history.get(0);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** One kind for the model: words and formatted values, no ids; the reason wrapped as other people's text. */
    static ObjectNode kind(TdsPayeeRateResponse row, TdsPayeeRateHistoryResponse last) {
        ObjectNode k = NODES.objectNode();
        k.put("kind", row.name());
        k.put("code", row.kindCode());
        k.put(
                "actReference",
                "s." + row.actSection() + " Table Sl. No. " + row.tableSlNo()
                        + (row.subItem() == null ? "" : " " + row.subItem()));
        k.put("thresholdRule", ruleText(row.thresholdRule()));
        k.set("suggested", values(row.suggested()));
        if (row.source() == TdsRateSource.COMPANY) {
            k.set("company", values(row.company()));
            k.put("inForce", "The company's own values");
        } else {
            k.put("inForce", "The suggested values (the company has not set its own)");
        }
        if (!row.warnings().isEmpty()) {
            k.put(
                    "warning",
                    "Differs from the suggestion: "
                            + row.warnings().stream()
                                    .map(TdsPayeeRateToolProvider::fieldText)
                                    .collect(Collectors.joining(", ")));
        }
        if (last != null) {
            ObjectNode change = k.putObject("lastChange");
            change.put("date", last.changedAt().atZone(INDIA).toLocalDate().toString());
            change.put(
                    "what",
                    last.operation().name().equals("RESET") ? "Reset to the suggestion" : "Company values saved");
            // The changer's name is text people typed: wrapped as the reason is.
            ObjectNode by = AiUntrustedText.wrap(last.changedByName());
            if (by == null) {
                change.put("by", "Not known");
            } else {
                change.set("by", by);
            }
            ObjectNode reason = AiUntrustedText.wrap(last.reason());
            if (reason != null) {
                change.set("reason", reason);
            }
        }
        return k;
    }

    private static ObjectNode values(TdsPayeeRateValues v) {
        ObjectNode out = NODES.objectNode();
        out.put("rate", percent(v.ratePercent()));
        if (v.singleBillThreshold() != null) {
            out.put("singleBillThreshold", rupees(v.singleBillThreshold()));
        }
        if (v.annualThreshold() != null) {
            out.put("yearlyThreshold", rupees(v.annualThreshold()));
        }
        out.put("noPanRate", percent(v.noPanRatePercent()));
        return out;
    }

    static String ruleText(TdsThresholdRule rule) {
        return switch (rule) {
            case NONE -> "TDS on every payment, no threshold";
            case ANNUAL -> "TDS once the year's payments to the payee pass the yearly threshold";
            case SINGLE_OR_ANNUAL ->
                "TDS when one bill passes the single-bill threshold or the year's bills pass the yearly threshold";
        };
    }

    private static String fieldText(String field) {
        return switch (field) {
            case "rate_percent" -> "rate below the suggestion";
            case "no_pan_rate_percent" -> "no-PAN rate below the suggestion";
            case "single_bill_threshold" -> "single-bill threshold above the suggestion";
            case "annual_threshold" -> "yearly threshold above the suggestion";
            default -> field;
        };
    }

    // ── payroll.propose_tds_payee_rate

    private final class Propose implements AiTool {

        private final ObjectNode inputSchema;

        Propose() {
            Map<String, ObjectNode> props = new LinkedHashMap<>();
            props.put("kind", kindProperty());
            props.put(
                    "ratePercent", numberProperty("The company's TDS rate in per cent, 0 to 100. Leave out to keep."));
            props.put(
                    "singleBillThreshold",
                    numberProperty("Contractors only: the single-bill threshold in rupees. Leave out to keep."));
            props.put(
                    "annualThreshold",
                    numberProperty("The yearly threshold in rupees (not for director fees). Leave out to keep."));
            props.put(
                    "noPanRatePercent",
                    numberProperty("The rate when the payee has no PAN, in per cent. Leave out to keep."));
            props.put(
                    "reason",
                    NODES.objectNode()
                            .put("type", "string")
                            .put("maxLength", MAX_REASON)
                            .put(
                                    "description",
                                    "Why, in the user's words. Required when a rate is below the suggestion or a"
                                            + " threshold above it: ask the user, never invent it."));
            this.inputSchema = schema(props, "kind");
        }

        @Override
        public String name() {
            return TOOL_PROPOSE;
        }

        @Override
        public String description() {
            return "Proposes changing the company's TDS rate or threshold for one payment kind (" + SCREEN
                    + "). Nothing"
                    + " is saved: the user sees a card and must press Confirm. Values left out keep what is in force."
                    + " A rate below the suggested legal rate, or a threshold above the suggested one, needs the"
                    + " user's reason. To go back to the suggestion, tell the user to press Reset on the screen.";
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
                String wanted = text(args, "kind");
                if (wanted == null) {
                    throw new BadInput("kind is required. Ask the user which payment kind.");
                }
                TdsPayeeRateResponse row = find(rates.list(), wanted);
                TdsPayeeRateValues now = row.effective();
                TdsPayeeRateValues values = new TdsPayeeRateValues(
                        number(args, "ratePercent", now.ratePercent()),
                        number(args, "singleBillThreshold", now.singleBillThreshold()),
                        number(args, "annualThreshold", now.annualThreshold()),
                        number(args, "noPanRatePercent", now.noPanRatePercent()));
                String reason = text(args, "reason");
                if (reason != null && reason.trim().length() > MAX_REASON) {
                    throw new BadInput("reason must be at most " + MAX_REASON + " characters");
                }
                reason = reason == null ? null : reason.trim();
                if (row.source() == TdsRateSource.COMPANY && same(values, now)) {
                    throw new BadInput("Those are already the company's values for " + row.name() + ".");
                }
                rates.check(
                        row.kindCode(),
                        new TdsPayeeRateRequest(
                                values.ratePercent(),
                                values.singleBillThreshold(),
                                values.annualThreshold(),
                                values.noPanRatePercent(),
                                reason));
                AiProposedAction card = proposals.propose(
                        ctx,
                        TdsPayeeRateSetExecutor.ACTION_CODE,
                        TdsPayeeRateSetExecutor.payload(row.kindCode(), values, reason));
                return AiToolResult.success(BankFileTemplateToolProvider.answer(card));
            } catch (BadInput | TdsRateNotFoundException e) {
                return AiToolResult.failure(e.getMessage());
            } catch (TdsRateValidationException e) {
                return AiToolResult.failure(
                        e.getFieldErrors().containsKey("reason")
                                        && e.getMessage().startsWith("A reason is required")
                                ? e.getMessage() + ". Ask the user for the reason; never write one yourself."
                                : e.getMessage());
            } catch (IllegalArgumentException | IllegalStateException e) {
                return AiToolResult.failure(
                        e.getMessage() != null && e.getMessage().contains("already proposed")
                                ? "One step at a time. Ask the user about the next one."
                                : e.getMessage());
            }
        }
    }

    private static boolean same(TdsPayeeRateValues a, TdsPayeeRateValues b) {
        return equal(a.ratePercent(), b.ratePercent())
                && equal(a.singleBillThreshold(), b.singleBillThreshold())
                && equal(a.annualThreshold(), b.annualThreshold())
                && equal(a.noPanRatePercent(), b.noPanRatePercent());
    }

    private static boolean equal(BigDecimal a, BigDecimal b) {
        return a == null ? b == null : b != null && a.compareTo(b) == 0;
    }

    // ── inputs

    /** The kind by code or name, any case; a name may be given in part ("professional"). */
    static TdsPayeeRateResponse find(List<TdsPayeeRateResponse> rows, String wanted) {
        String w = wanted.trim().toLowerCase(Locale.ROOT);
        String asCode = w.replace(' ', '_').replace('-', '_');
        for (TdsPayeeRateResponse r : rows) {
            if (r.kindCode().toLowerCase(Locale.ROOT).equals(asCode)
                    || r.name().toLowerCase(Locale.ROOT).equals(w)) {
                return r;
            }
        }
        List<TdsPayeeRateResponse> partial = rows.stream()
                .filter(r -> r.name().toLowerCase(Locale.ROOT).contains(w))
                .toList();
        if (partial.size() == 1) {
            return partial.get(0);
        }
        String all = rows.stream().map(TdsPayeeRateResponse::name).collect(Collectors.joining("; "));
        throw new BadInput(
                partial.isEmpty()
                        ? NO_KIND + all + "."
                        : "More than one payment kind matches " + wanted + ". Ask the user which: "
                                + partial.stream()
                                        .map(TdsPayeeRateResponse::name)
                                        .collect(Collectors.joining("; "))
                                + ".");
    }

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
        return s.isEmpty() ? null : s;
    }

    /** A number given as a JSON number or as numeric text; {@code keep} when left out. */
    private static BigDecimal number(JsonNode args, String name, BigDecimal keep) {
        JsonNode v = args.get(name);
        if (v == null || v.isNull()) {
            return keep;
        }
        if (!v.isNumber() && !v.isTextual()) {
            throw new BadInput(name + " must be a number");
        }
        try {
            return new BigDecimal(v.asText().trim().replace(",", ""));
        } catch (NumberFormatException e) {
            throw new BadInput(name + " must be a number");
        }
    }

    static String percent(BigDecimal value) {
        return TdsRateText.percent(value);
    }

    static String rupees(BigDecimal value) {
        return TdsRateText.rupees(value);
    }
}
