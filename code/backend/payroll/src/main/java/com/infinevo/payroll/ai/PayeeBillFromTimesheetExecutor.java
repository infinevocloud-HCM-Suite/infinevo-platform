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
import com.infinevo.payroll.payee.bill.PayeeBillResponse;
import com.infinevo.payroll.payee.bill.PayeeBillUnit;
import com.infinevo.payroll.payee.bill.TimesheetBillRequest;
import com.infinevo.payroll.payee.bill.TimesheetBillService;
import com.infinevo.payroll.payee.bill.TimesheetHoursPreview;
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
 * Saves a DRAFT payee bill from approved timesheet hours, as the AI helper proposed (W-125.9 §7). Confirm calls
 * {@link TimesheetBillService#create}, what {@code POST /api/v1/payroll/payee-bills/from-timesheet} calls, so the hours,
 * the rate and the overlap are read again and the caller's {@code payroll.payee_bill.manage} is asked. The card shows
 * the hours, rate, amount, GST and the TDS preview.
 *
 * <p>It takes {@link TimesheetBillService} - preview and make a draft - and nothing wider: approving, marking paid and
 * cancelling have no executor.
 */
@Component
public class PayeeBillFromTimesheetExecutor implements AiActionExecutor {

    public static final String ACTION_CODE = "payroll.payee_bill.from_timesheet";
    static final String MANAGE = PayeeBillController.MANAGE;

    static final String PAYEE_ID = "payeeId";
    static final String PAYEE_NAME = "payeeName";
    static final String FROM = "from";
    static final String TO = "to";
    static final String CREDIT_DATE = "creditDate";
    static final String GST = "gst";
    static final String GST_SHOWN = "gstShownSeparately";
    static final String INVOICE = "invoiceNumber";
    static final String DESCRIPTION = "description";

    static final String AFTER = "The bill is saved as a draft from the approved timesheet hours: no TDS is fixed and"
            + " nothing is paid. Approve it, mark it paid or cancel it on the screen Payroll, Payees and bills, Bills.";

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final TimesheetBillService bills;

    public PayeeBillFromTimesheetExecutor(TimesheetBillService bills) {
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
        TimesheetBillRequest request = request(payload);
        String payee = payload.path(PAYEE_NAME).asText("the payee");
        List<AiActionField> fields = new ArrayList<>();
        fields.add(new AiActionField("Payee", payee));
        fields.add(new AiActionField("Period", request.from() + " to " + request.to()));
        String summary = "Draft a bill from timesheet hours for " + payee;
        try {
            TimesheetHoursPreview h = bills.preview(request.payeeId(), request.from(), request.to());
            fields.addAll(hoursFields(h));
            summary = "Draft a bill of " + TdsRateText.rupees(h.amount()) + " from timesheet hours for " + payee;
        } catch (RuntimeException e) {
            fields.add(new AiActionField("Check", e.getMessage()));
        }
        fields.add(new AiActionField("Credit date", String.valueOf(request.creditDate())));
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
            fields.addAll(PayeeBillDraftExecutor.tdsFields(bills.previewBill(request)));
        } catch (RuntimeException e) {
            fields.add(new AiActionField("Check", e.getMessage()));
        }
        fields.add(new AiActionField("What happens", AFTER));
        return new AiActionDescription(summary, fields);
    }

    /** Hours, days, rate and amount, as the preview has them; project names stay off the card (other people's text). */
    static List<AiActionField> hoursFields(TimesheetHoursPreview h) {
        List<AiActionField> fields = new ArrayList<>();
        boolean hourly = h.unit() == PayeeBillUnit.HOUR;
        fields.add(new AiActionField(
                "Approved",
                h.approvedHours().toPlainString() + " hours on " + h.daysWorked() + " days, "
                        + h.byProject().size() + (h.byProject().size() == 1 ? " project" : " projects")));
        if (h.alreadyBilledHours().signum() > 0 || h.alreadyBilledDays().signum() > 0) {
            fields.add(new AiActionField(
                    "Already billed for this period",
                    (hourly ? h.alreadyBilledHours() + " hours" : h.alreadyBilledDays() + " days") + ", "
                            + TdsRateText.rupees(h.alreadyBilledAmount())));
        }
        fields.add(new AiActionField("To bill", h.quantity().toPlainString() + (hourly ? " hours" : " days")));
        fields.add(new AiActionField("Rate", TdsRateText.rupees(h.rate()) + (hourly ? " an hour" : " a day")));
        fields.add(new AiActionField("Amount (before GST)", TdsRateText.rupees(h.amount())));
        if (!h.warnings().isEmpty()) {
            fields.add(new AiActionField("Note", String.join(". ", h.warnings())));
        }
        return fields;
    }

    @Override
    public JsonNode execute(AiToolContext ctx, JsonNode payload) {
        TimesheetBillRequest request = request(payload);
        PayeeBillResponse saved;
        try {
            saved = bills.create(request);
        } catch (PayeeValidationException | PayeeConflictException | PayeeNotFoundException e) {
            throw new IllegalStateException(e.getMessage());
        }
        ObjectNode result = NODES.objectNode();
        result.put("payee", payload.path(PAYEE_NAME).asText());
        result.put("status", "Draft");
        result.put(
                "billed",
                saved.quantity().toPlainString() + (saved.unit() == PayeeBillUnit.HOUR ? " hours" : " days") + " at "
                        + TdsRateText.rupees(saved.rate()));
        result.put("amount", TdsRateText.rupees(saved.taxableAmount()));
        result.put("tdsPreviewed", TdsRateText.rupees(saved.tdsAmount()));
        result.put("netPayable", TdsRateText.rupees(saved.netPayable()));
        result.put("next", "Approve it on the screen Payroll, Payees and bills, Bills.");
        return result;
    }

    /** The payload a proposal stores: the payee id (never shown to the model) and name, the period and bill details. */
    static ObjectNode payload(TimesheetBillRequest request, String payeeName) {
        ObjectNode p = NODES.objectNode();
        p.put(PAYEE_ID, request.payeeId().toString());
        p.put(PAYEE_NAME, payeeName);
        p.put(FROM, request.from().toString());
        p.put(TO, request.to().toString());
        p.put(CREDIT_DATE, request.creditDate().toString());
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

    /** The stored payload as the screen's request. */
    static TimesheetBillRequest request(JsonNode p) {
        return new TimesheetBillRequest(
                UUID.fromString(p.path(PAYEE_ID).asText()),
                LocalDate.parse(p.path(FROM).asText()),
                LocalDate.parse(p.path(TO).asText()),
                LocalDate.parse(p.path(CREDIT_DATE).asText()),
                p.hasNonNull(INVOICE) ? p.path(INVOICE).asText() : null,
                new BigDecimal(p.path(GST).asText("0")),
                p.path(GST_SHOWN).asBoolean(true),
                p.hasNonNull(DESCRIPTION) ? p.path(DESCRIPTION).asText() : null);
    }
}
