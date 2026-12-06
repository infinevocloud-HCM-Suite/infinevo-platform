package com.infinevo.payroll.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.infinevo.core.ai.AiActionField;
import com.infinevo.core.ai.AiToolContext;
import com.infinevo.core.ai.action.AiActionDescription;
import com.infinevo.core.ai.action.AiActionExecutor;
import com.infinevo.payroll.tdsrate.TdsPayeeRateController;
import com.infinevo.payroll.tdsrate.TdsPayeeRateRequest;
import com.infinevo.payroll.tdsrate.TdsPayeeRateResponse;
import com.infinevo.payroll.tdsrate.TdsPayeeRateService;
import com.infinevo.payroll.tdsrate.TdsPayeeRateValues;
import com.infinevo.payroll.tdsrate.TdsRateNotFoundException;
import com.infinevo.payroll.tdsrate.TdsRateValidationException;
import com.infinevo.payroll.tdsrate.TdsThresholdRule;
import com.infinevo.shared.entitlement.PlatformModule;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * Saves a company's TDS rate for one payment kind, as the AI helper proposed (W-125.5 "AI helper"). Confirm calls
 * {@link TdsPayeeRateService#save}, what {@code PUT /api/v1/payroll/settings/tds-rates/{kind}} calls, so the screen's
 * checks run again: a rate below the suggestion or a threshold above it with no reason ends {@code FAILED}, and the
 * history row records who confirmed. A settings step: it touches no pay run and no money already paid.
 */
@Component
public class TdsPayeeRateSetExecutor implements AiActionExecutor {

    public static final String ACTION_CODE = "payroll.tds_payee_rate.set";
    static final String MANAGE = TdsPayeeRateController.MANAGE;

    static final String KIND = "kind";
    static final String RATE = "ratePercent";
    static final String SINGLE_BILL = "singleBillThreshold";
    static final String ANNUAL = "annualThreshold";
    static final String NO_PAN = "noPanRatePercent";
    static final String REASON = "reason";

    static final String AFTER = "Only bills recorded from now on use the new values. Bills already recorded keep the"
            + " rate they used. Salary TDS does not change.";

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final TdsPayeeRateService rates;

    public TdsPayeeRateSetExecutor(TdsPayeeRateService rates) {
        this.rates = Objects.requireNonNull(rates, "rates must not be null");
    }

    @Override
    public String actionCode() {
        return ACTION_CODE;
    }

    @Override
    public String requiredAction() {
        return MANAGE;
    }

    @Override
    public PlatformModule requiredModule() {
        return PlatformModule.PAYROLL;
    }

    /** A company setting: the caller need not be an employee. */
    @Override
    public boolean requiresEmployeeProfile() {
        return false;
    }

    @Override
    public AiActionDescription describe(AiToolContext ctx, JsonNode payload) {
        String code = payload.path(KIND).asText();
        TdsPayeeRateRequest request = request(payload);
        TdsPayeeRateResponse row = null;
        try {
            row = rates.list().stream()
                    .filter(r -> r.kindCode().equals(code))
                    .findFirst()
                    .orElse(null);
        } catch (RuntimeException e) {
            // The card still shows what will be saved.
        }
        String name = row == null ? code : row.name();
        List<AiActionField> fields = new ArrayList<>();
        fields.add(new AiActionField("Payment kind", name));
        TdsPayeeRateValues now = row == null ? null : row.effective();
        TdsPayeeRateValues suggested = row == null ? null : row.suggested();
        fields.add(new AiActionField(
                "Rate",
                change(
                        TdsPayeeRateToolProvider.percent(request.ratePercent()),
                        now == null ? null : TdsPayeeRateToolProvider.percent(now.ratePercent()),
                        suggested == null ? null : TdsPayeeRateToolProvider.percent(suggested.ratePercent()))));
        TdsThresholdRule rule = row == null ? null : row.thresholdRule();
        if (request.singleBillThreshold() != null || rule == TdsThresholdRule.SINGLE_OR_ANNUAL) {
            fields.add(new AiActionField(
                    "Single-bill threshold",
                    change(
                            TdsPayeeRateToolProvider.rupees(request.singleBillThreshold()),
                            now == null ? null : TdsPayeeRateToolProvider.rupees(now.singleBillThreshold()),
                            suggested == null
                                    ? null
                                    : TdsPayeeRateToolProvider.rupees(suggested.singleBillThreshold()))));
        }
        if (request.annualThreshold() != null || (rule != null && rule != TdsThresholdRule.NONE)) {
            fields.add(new AiActionField(
                    "Yearly threshold",
                    change(
                            TdsPayeeRateToolProvider.rupees(request.annualThreshold()),
                            now == null ? null : TdsPayeeRateToolProvider.rupees(now.annualThreshold()),
                            suggested == null ? null : TdsPayeeRateToolProvider.rupees(suggested.annualThreshold()))));
        }
        fields.add(new AiActionField(
                "No-PAN rate",
                change(
                        TdsPayeeRateToolProvider.percent(request.noPanRatePercent()),
                        now == null ? null : TdsPayeeRateToolProvider.percent(now.noPanRatePercent()),
                        suggested == null ? null : TdsPayeeRateToolProvider.percent(suggested.noPanRatePercent()))));
        try {
            List<String> warnings = rates.check(code, request);
            if (!warnings.isEmpty()) {
                fields.add(new AiActionField("Warning", capitalise(String.join("; ", warnings))));
            }
        } catch (RuntimeException e) {
            fields.add(new AiActionField("Check", e.getMessage()));
        }
        fields.add(new AiActionField("Reason", request.reason() == null ? "None given" : request.reason()));
        fields.add(new AiActionField("What happens", AFTER));
        return new AiActionDescription("Set the company's TDS values for " + name, fields);
    }

    @Override
    public JsonNode execute(AiToolContext ctx, JsonNode payload) {
        String code = payload.path(KIND).asText();
        try {
            rates.save(code, request(payload));
        } catch (TdsRateValidationException | TdsRateNotFoundException e) {
            throw new IllegalStateException(e.getMessage());
        }
        ObjectNode result = NODES.objectNode();
        result.put(KIND, code);
        return result;
    }

    /** The payload a proposal stores: the kind code, the four values as plain text, the reason. No ids. */
    static ObjectNode payload(String kind, TdsPayeeRateValues values, String reason) {
        ObjectNode p = NODES.objectNode();
        p.put(KIND, kind);
        putDecimal(p, RATE, values.ratePercent());
        putDecimal(p, SINGLE_BILL, values.singleBillThreshold());
        putDecimal(p, ANNUAL, values.annualThreshold());
        putDecimal(p, NO_PAN, values.noPanRatePercent());
        if (reason != null) {
            p.put(REASON, reason);
        }
        return p;
    }

    /** The stored payload as the screen's request. */
    static TdsPayeeRateRequest request(JsonNode p) {
        return new TdsPayeeRateRequest(
                decimal(p, RATE),
                decimal(p, SINGLE_BILL),
                decimal(p, ANNUAL),
                decimal(p, NO_PAN),
                p.hasNonNull(REASON) ? p.path(REASON).asText() : null);
    }

    private static void putDecimal(ObjectNode p, String name, BigDecimal value) {
        if (value != null) {
            p.put(name, value.toPlainString());
        }
    }

    private static BigDecimal decimal(JsonNode p, String name) {
        return p.hasNonNull(name) ? new BigDecimal(p.path(name).asText()) : null;
    }

    /** "5.00% (now 10.00%, suggested 10.00%)". */
    private static String change(String will, String now, String suggested) {
        StringBuilder out = new StringBuilder(will == null ? "None" : will);
        List<String> beside = new ArrayList<>();
        if (now != null) {
            beside.add("now " + now);
        }
        if (suggested != null) {
            beside.add("suggested " + suggested);
        }
        if (!beside.isEmpty()) {
            out.append(" (").append(String.join(", ", beside)).append(')');
        }
        return out.toString();
    }

    private static String capitalise(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
