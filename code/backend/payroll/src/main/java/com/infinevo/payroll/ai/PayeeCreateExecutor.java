package com.infinevo.payroll.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.infinevo.core.ai.AiActionField;
import com.infinevo.core.ai.AiToolContext;
import com.infinevo.core.ai.action.AiActionDescription;
import com.infinevo.core.ai.action.AiActionExecutor;
import com.infinevo.payroll.payee.PayeeConflictException;
import com.infinevo.payroll.payee.PayeeConstitution;
import com.infinevo.payroll.payee.PayeeController;
import com.infinevo.payroll.payee.PayeeNotFoundException;
import com.infinevo.payroll.payee.PayeeRequest;
import com.infinevo.payroll.payee.PayeeService;
import com.infinevo.payroll.payee.PayeeValidationException;
import com.infinevo.payroll.tds.PanCheck;
import com.infinevo.shared.entitlement.PlatformModule;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * Adds an outside payee, as the AI helper proposed (W-125.6 "AI helper"). Confirm calls {@link PayeeService#create},
 * what {@code POST /api/v1/payroll/payees} calls, so the screen's checks run again and the caller's
 * {@code payroll.payee.manage} is asked. Name, constitution, kind and PAN only: bank details are entered on the screen.
 * A master record: no pay run, no bill, no money.
 *
 * <p>The card never shows the PAN, because the card's fields go back to the model; it says whether one was given.
 */
@Component
public class PayeeCreateExecutor implements AiActionExecutor {

    public static final String ACTION_CODE = "payroll.payee.create";
    static final String MANAGE = PayeeController.MANAGE;

    static final String NAME = "name";
    static final String CONSTITUTION = "constitution";
    static final String KIND = "kind";
    static final String PAN = "pan";
    static final String KIND_NAME = "kindName";

    static final String AFTER = "The payee is added as an outside party, open from today. Add the bank details, a fee"
            + " rate, an own TDS rate or a lower-deduction certificate on the screen Payroll, Payees.";

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final PayeeService payees;

    public PayeeCreateExecutor(PayeeService payees) {
        this.payees = Objects.requireNonNull(payees, "payees must not be null");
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

    /** A master record: the caller need not be an employee. */
    @Override
    public boolean requiresEmployeeProfile() {
        return false;
    }

    @Override
    public AiActionDescription describe(AiToolContext ctx, JsonNode payload) {
        PayeeRequest request = request(payload);
        List<AiActionField> fields = new ArrayList<>();
        fields.add(new AiActionField("Name", request.legalName()));
        fields.add(new AiActionField("Type", "Outside party"));
        fields.add(new AiActionField("Constitution", constitution(request.constitution())));
        fields.add(new AiActionField(
                "Payment kind",
                payload.hasNonNull(KIND_NAME) ? payload.path(KIND_NAME).asText() : request.defaultKindCode()));
        fields.add(new AiActionField(
                "PAN",
                request.pan() == null
                        ? "Not given: TDS at the higher no-PAN rate until it is added"
                        : "Given, format checked (shown on the screen only)"));
        try {
            List<String> warnings = payees.check(request);
            if (!warnings.isEmpty()) {
                fields.add(new AiActionField("Warning", String.join(" ", warnings)));
            }
        } catch (RuntimeException e) {
            fields.add(new AiActionField("Check", e.getMessage()));
        }
        fields.add(new AiActionField("What happens", AFTER));
        return new AiActionDescription("Add the payee " + request.legalName(), fields);
    }

    @Override
    public JsonNode execute(AiToolContext ctx, JsonNode payload) {
        PayeeRequest request = request(payload);
        try {
            payees.create(request);
        } catch (PayeeValidationException | PayeeConflictException | PayeeNotFoundException e) {
            throw new IllegalStateException(e.getMessage());
        }
        ObjectNode result = NODES.objectNode();
        result.put(NAME, request.legalName());
        return result;
    }

    /** The payload a proposal stores: name, constitution, kind code and name, PAN. No ids, no bank. */
    static ObjectNode payload(PayeeRequest request, String kindName) {
        ObjectNode p = NODES.objectNode();
        p.put(NAME, request.legalName());
        p.put(CONSTITUTION, request.constitution());
        p.put(KIND, request.defaultKindCode());
        if (kindName != null) {
            p.put(KIND_NAME, kindName);
        }
        if (request.pan() != null) {
            p.put(PAN, request.pan());
        }
        return p;
    }

    /** The stored payload as the screen's request. */
    static PayeeRequest request(JsonNode p) {
        String pan = p.hasNonNull(PAN) ? PanCheck.normalised(p.path(PAN).asText()) : null;
        return PayeeRequest.outside(
                p.path(NAME).asText(),
                p.path(CONSTITUTION).asText(),
                p.path(KIND).asText(),
                pan);
    }

    private static String constitution(String value) {
        try {
            String w = PayeeConstitution.valueOf(value.trim().toUpperCase(Locale.ROOT))
                    .words();
            return Character.toUpperCase(w.charAt(0)) + w.substring(1);
        } catch (RuntimeException e) {
            return value;
        }
    }
}
