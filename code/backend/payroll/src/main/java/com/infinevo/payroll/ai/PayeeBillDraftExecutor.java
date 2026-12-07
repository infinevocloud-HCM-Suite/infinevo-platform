package com.infinevo.payroll.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.infinevo.core.ai.AiActionField;
import com.infinevo.core.ai.AiToolContext;
import com.infinevo.core.ai.action.AiActionDescription;
import com.infinevo.core.ai.action.AiActionExecutor;
import com.infinevo.payroll.payee.PayeeConflictException;
import com.infinevo.payroll.payee.PayeeNotFoundException;
import com.infinevo.payroll.payee.PayeeValidationException;
import com.infinevo.payroll.payee.bill.PayeeBillController;
import com.infinevo.payroll.payee.bill.PayeeBillDrafter;
import com.infinevo.payroll.payee.bill.PayeeBillPreview;
import com.infinevo.payroll.payee.bill.PayeeBillRequest;
import com.infinevo.payroll.payee.bill.PayeeBillResponse;
import com.infinevo.payroll.payee.bill.PayeeTdsRateReason;
import com.infinevo.payroll.tdsrate.TdsRateText;
import com.infinevo.shared.entitlement.PlatformModule;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Saves a DRAFT payee bill, as the AI helper proposed (W-125.7 "AI helper"). Confirm calls
 * {@link PayeeBillDrafter#create}, what {@code POST /api/v1/payroll/payee-bills} calls, so the screen's checks run again
 * and the caller's {@code payroll.payee_bill.manage} is asked. The card shows the TDS preview.
 *
 * <p>It takes {@link PayeeBillDrafter} - preview and create a draft - and nothing wider: approving (which fixes the
 * TDS), marking paid and cancelling have no executor. Money leaves the company there; the screen does it.
 */
@Component
public class PayeeBillDraftExecutor implements AiActionExecutor {

    public static final String ACTION_CODE = "payroll.payee_bill.draft";
    static final String MANAGE = PayeeBillController.MANAGE;

    static final String PAYEE_ID = "payeeId";
    static final String PAYEE_NAME = "payeeName";
    static final String KIND = "kind";
    static final String CREDIT_DATE = "creditDate";
    static final String AMOUNT = "amount";
    static final String GST = "gst";
    static final String GST_SHOWN = "gstShownSeparately";
    static final String INVOICE = "invoiceNumber";
    static final String DESCRIPTION = "description";

    static final String AFTER = "The bill is saved as a draft: no TDS is fixed and nothing is paid. Approve it, mark it"
            + " paid or cancel it on the screen Payroll, Payees and bills, Bills.";

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final PayeeBillDrafter bills;

    public PayeeBillDraftExecutor(PayeeBillDrafter bills) {
        this.bills = Objects.requireNonNull(bills, "bills must not be null");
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

    /** A bill for a payee: the caller need not be an employee. */
    @Override
    public boolean requiresEmployeeProfile() {
        return false;
    }

    @Override
    public AiActionDescription describe(AiToolContext ctx, JsonNode payload) {
        PayeeBillRequest request = request(payload);
        String payee = payload.path(PAYEE_NAME).asText("the payee");
        List<AiActionField> fields = new ArrayList<>();
        fields.add(new AiActionField("Payee", payee));
        fields.add(new AiActionField("Credit date", String.valueOf(request.creditDate())));
        fields.add(new AiActionField("Amount (before GST)", TdsRateText.rupees(request.taxableAmount())));
        BigDecimal gst = request.gstAmount() == null ? BigDecimal.ZERO : request.gstAmount();
        fields.add(new AiActionField(
                "GST",
                TdsRateText.rupees(gst)
                        + (Boolean.FALSE.equals(request.gstShownSeparately())
                                ? ", not shown separately: TDS on the amount with GST"
                                : ", shown separately: TDS on the amount before GST")));
        if (request.invoiceNumber() != null) {
            fields.add(new AiActionField("Invoice number", request.invoiceNumber()));
        }
        try {
            PayeeBillPreview p = bills.preview(request);
            fields.add(new AiActionField("Payment kind", p.kindName()));
            fields.addAll(tdsFields(p));
        } catch (RuntimeException e) {
            fields.add(new AiActionField("Check", e.getMessage()));
        }
        fields.add(new AiActionField("What happens", AFTER));
        return new AiActionDescription(
                "Draft a bill of " + TdsRateText.rupees(request.taxableAmount()) + " for " + payee, fields);
    }

    /** The preview on the card: TDS and why, the threshold position, catch-up, net payable. */
    static List<AiActionField> tdsFields(PayeeBillPreview p) {
        List<AiActionField> fields = new ArrayList<>();
        if (p.annualThreshold() != null) {
            fields.add(new AiActionField(
                    "Threshold",
                    TdsRateText.rupees(p.yearToDateAfter()) + " of " + TdsRateText.rupees(p.annualThreshold())
                            + " a year with this bill" + (p.taxed() ? ": crossed" : ": not crossed")));
        }
        List<String> own = new ArrayList<>();
        List<String> catchUp = new ArrayList<>();
        for (PayeeBillPreview.Row r : p.rows()) {
            String piece = TdsRateText.rupees(r.tdsAmount()) + " on " + TdsRateText.rupees(r.amount()) + " at "
                    + TdsRateText.percent(r.ratePercent()) + " (" + reasonText(r.rateReason()) + ")";
            if (r.catchUp()) {
                catchUp.add(piece + " for the bill of " + r.taxedBillCreditDate());
            } else {
                own.add(piece);
            }
        }
        fields.add(new AiActionField("TDS on this bill", String.join("; ", own)));
        if (!catchUp.isEmpty()) {
            fields.add(new AiActionField("Catch-up of earlier bills", String.join("; ", catchUp)));
        }
        fields.add(new AiActionField("Total TDS", TdsRateText.rupees(p.totalTds())));
        if (p.recoveryApplied().signum() > 0) {
            fields.add(new AiActionField("Recovered from an earlier bill", TdsRateText.rupees(p.recoveryApplied())));
        }
        fields.add(new AiActionField("Net payable", TdsRateText.rupees(p.netPayable())));
        if (!p.warnings().isEmpty()) {
            fields.add(new AiActionField("Warning", String.join(" ", p.warnings())));
        }
        return fields;
    }

    static String reasonText(PayeeTdsRateReason reason) {
        return switch (reason) {
            case COMPANY -> "company rate for the kind";
            case PAYEE -> "payee's own rate";
            case CERTIFICATE -> "lower-deduction certificate";
            case NO_PAN -> "no valid PAN, the higher no-PAN rate";
            case BELOW_THRESHOLD -> "below the threshold, nothing deducted";
        };
    }

    @Override
    public JsonNode execute(AiToolContext ctx, JsonNode payload) {
        PayeeBillRequest request = request(payload);
        PayeeBillResponse saved;
        try {
            saved = bills.create(request);
        } catch (PayeeValidationException | PayeeConflictException | PayeeNotFoundException e) {
            throw new IllegalStateException(e.getMessage());
        }
        ObjectNode result = NODES.objectNode();
        result.put("payee", payload.path(PAYEE_NAME).asText());
        result.put("status", "Draft");
        result.put("tdsPreviewed", TdsRateText.rupees(saved.tdsAmount()));
        result.put("netPayable", TdsRateText.rupees(saved.netPayable()));
        result.put("next", "Approve it on the screen Payroll, Payees and bills, Bills.");
        return result;
    }

    /** The payload a proposal stores: the payee id (never shown to the model) and name, and the bill's values. */
    static ObjectNode payload(PayeeBillRequest request, String payeeName) {
        ObjectNode p = NODES.objectNode();
        p.put(PAYEE_ID, request.payeeId().toString());
        p.put(PAYEE_NAME, payeeName);
        if (request.kindCode() != null) {
            p.put(KIND, request.kindCode());
        }
        p.put(CREDIT_DATE, request.creditDate().toString());
        p.put(AMOUNT, request.taxableAmount().toPlainString());
        p.put(GST, (request.gstAmount() == null ? BigDecimal.ZERO : request.gstAmount()).toPlainString());
        p.put(GST_SHOWN, request.gstShownSeparately() == null || request.gstShownSeparately());
        if (request.invoiceNumber() != null) {
            p.put(INVOICE, request.invoiceNumber());
        }
        if (request.description() != null) {
            p.put(DESCRIPTION, request.description());
        }
        return p;
    }

    /** The stored payload as the screen's request: a fixed-fee bill. */
    static PayeeBillRequest request(JsonNode p) {
        return PayeeBillRequest.fixedFee(
                UUID.fromString(p.path(PAYEE_ID).asText()),
                p.hasNonNull(KIND) ? p.path(KIND).asText() : null,
                p.hasNonNull(INVOICE) ? p.path(INVOICE).asText() : null,
                LocalDate.parse(p.path(CREDIT_DATE).asText()),
                p.hasNonNull(DESCRIPTION) ? p.path(DESCRIPTION).asText() : null,
                new BigDecimal(p.path(AMOUNT).asText()),
                new BigDecimal(p.path(GST).asText("0")),
                p.path(GST_SHOWN).asBoolean(true));
    }
}
