package com.infinevo.payroll.ai;

import static com.infinevo.core.ai.AiToolInputs.enumProperty;
import static com.infinevo.core.ai.AiToolInputs.rejectUnknown;
import static com.infinevo.core.ai.AiToolInputs.schema;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.infinevo.core.ai.AiTool;
import com.infinevo.core.ai.AiToolContext;
import com.infinevo.core.ai.AiToolInputs.BadInput;
import com.infinevo.core.ai.AiToolProvider;
import com.infinevo.core.ai.AiToolResult;
import com.infinevo.core.ai.AiUntrustedText;
import com.infinevo.core.tenant.TenantClock;
import com.infinevo.payroll.challan.TdsQuarter;
import com.infinevo.payroll.compliance.form131.Form131Controller;
import com.infinevo.payroll.compliance.form131.Form131Service;
import com.infinevo.payroll.compliance.form131.Form131Statement;
import com.infinevo.payroll.compliance.form131.Form131ValidationException;
import com.infinevo.payroll.form16.exception.DeductorNotSetException;
import com.infinevo.payroll.payee.PayeeNotFoundException;
import com.infinevo.payroll.payee.PayeeResponse;
import com.infinevo.payroll.payee.PayeeService;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@code payroll.payee_form131} (W-125.11 §7): for a payee named by the user and a quarter, the TDS deducted, deposited
 * through Form 140 challans, what is not covered, and why the Form 131 statement is still a draft - read from the same
 * statement the Form 131 screen shows. The payee is resolved by name; no id, PAN or token number goes to the model, and
 * payee names and invoice numbers go wrapped ({@link AiUntrustedText}). No action: what makes the statement final
 * (allocating challans, marking Form 140 filed) is done on the Quarterly TDS return screen.
 */
@Component
public class PayeeForm131ToolProvider implements AiToolProvider {

    static final String NAME = "payroll.payee_form131";
    static final String READ = Form131Controller.READ;
    static final String SCREEN_PATH = "/payroll/tax/form-131";
    static final int MAX_TEXT = 200;
    static final int MAX_ROWS = 20;
    static final String SERVICE_FAILED = "The Payroll service could not answer just now. Try again later.";
    static final String NOT_ALLOWED = "Not available: the signed-in user is not allowed to see this";
    static final String NO_DEDUCTOR = "The company's TDS deductor details are not set, so there is no Form 131 yet."
            + " Set them on Payroll › Settings › TDS deductor first.";

    private static final Logger log = LoggerFactory.getLogger(PayeeForm131ToolProvider.class);
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final PayeeService payees;
    private final Form131Service form131;
    private final TenantClock tenantClock;
    private final TransactionOperations readOnlyTx;
    private final List<AiTool> tools;

    @Autowired
    public PayeeForm131ToolProvider(
            PayeeService payees,
            Form131Service form131,
            TenantClock tenantClock,
            PlatformTransactionManager transactionManager) {
        this(payees, form131, tenantClock, readOnly(transactionManager));
    }

    PayeeForm131ToolProvider(
            PayeeService payees, Form131Service form131, TenantClock tenantClock, TransactionOperations readOnlyTx) {
        this.payees = Objects.requireNonNull(payees, "payees must not be null");
        this.form131 = Objects.requireNonNull(form131, "form131 must not be null");
        this.tenantClock = Objects.requireNonNull(tenantClock, "tenantClock must not be null");
        this.readOnlyTx = Objects.requireNonNull(readOnlyTx, "readOnlyTx must not be null");
        this.tools = List.of(new Tool());
    }

    private static TransactionOperations readOnly(PlatformTransactionManager transactionManager) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setReadOnly(true);
        return template;
    }

    @Override
    public List<AiTool> tools() {
        return tools;
    }

    private final class Tool implements AiTool {

        private final ObjectNode inputSchema = schema(
                Map.of(
                        "payee",
                        NODES.objectNode()
                                .put("type", "string")
                                .put("maxLength", MAX_TEXT)
                                .put("description", "The payee's name, or part of it, as the user gave it."),
                        "financialYear",
                        NODES.objectNode()
                                .put("type", "string")
                                .put("pattern", "^[0-9]{4}-[0-9]{4}$")
                                .put(
                                        "description",
                                        "The tax year, April to March, as YYYY-YYYY (2026-2027). Defaults to the"
                                                + " current quarter's."),
                        "quarter",
                        enumProperty(
                                "Q1 Apr-Jun, Q2 Jul-Sep, Q3 Oct-Dec, Q4 Jan-Mar. Defaults to the current one.",
                                List.of("Q1", "Q2", "Q3", "Q4"))),
                "payee");

        @Override
        public String name() {
            return NAME;
        }

        @Override
        public String description() {
            return "Form 131, the quarterly TDS statement for a consultant, contractor or director paid outside the"
                    + " pay run. For the payee named and a quarter: TDS deducted, TDS deposited through Form 140"
                    + " challans, what is not covered, each deduction with its rate reason, whether the statement is"
                    + " final or still a draft and why, and its due date. The statement itself is printed on the"
                    + " Form 131 screen. Quote the figures as given.";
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
            JsonNode args = input == null || input.isNull() ? NODES.objectNode() : input;
            try {
                if (!args.isObject()) {
                    throw new BadInput("input must be a JSON object");
                }
                rejectUnknown(args, inputSchema.path("properties"));
                String wanted = text(args, "payee");
                if (wanted == null) {
                    throw new BadInput("payee is required. Ask the user which payee.");
                }
                TdsQuarter quarter = quarter(args);
                JsonNode data = readOnlyTx.execute(s -> answer(wanted, quarter));
                return AiToolResult.success(data == null ? NODES.nullNode() : data);
            } catch (PayeeBillToolProvider.MoreThanOne e) {
                return PayeeBillToolProvider.moreThanOne(e);
            } catch (BadInput | Form131ValidationException | PayeeNotFoundException e) {
                return AiToolResult.failure(e.getMessage());
            } catch (DeductorNotSetException e) {
                return AiToolResult.failure(NO_DEDUCTOR);
            } catch (AccessDeniedException e) {
                return AiToolResult.failure(NOT_ALLOWED);
            } catch (RuntimeException e) {
                log.warn("AI tool {} failed: {}", NAME, e.toString());
                return AiToolResult.failure(SERVICE_FAILED);
            }
        }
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

    private TdsQuarter quarter(JsonNode args) {
        String fy = text(args, "financialYear");
        String q = text(args, "quarter");
        TdsQuarter today = TdsQuarter.of(tenantClock.today());
        try {
            return TdsQuarter.parse(fy == null ? today.financialYear().label() : fy, q == null ? today.quarter() : q);
        } catch (IllegalArgumentException e) {
            throw new BadInput(e.getMessage());
        }
    }

    private JsonNode answer(String wanted, TdsQuarter quarter) {
        PayeeResponse p = PayeeBillToolProvider.onePayee(payees, wanted);
        Form131Statement s = form131.statement(quarter.financialYear().label(), quarter.quarter(), p.id());
        ObjectNode out = NODES.objectNode();
        out.set("payee", AiUntrustedText.wrap(p.name()));
        out.put("pan", PayeeToolProvider.panText(p.panStatus()));
        out.put("financialYear", s.financialYear());
        out.put("quarter", s.quarter());
        out.put("currency", PayrollAiToolResults.CURRENCY);
        out.put("dueDate", s.dueDate().toString());
        out.put("form140MarkedFiled", s.summary().tokenNumber() != null);
        out.put("amountPaid", PayrollAiToolResults.amount(s.summary().amountPaid()));
        out.put("tdsDeducted", PayrollAiToolResults.amount(s.summary().tdsDeducted()));
        out.put("tdsDeposited", PayrollAiToolResults.amount(s.summary().tdsDeposited()));
        out.put("notCovered", PayrollAiToolResults.amount(s.summary().notCovered()));
        out.put("status", s.isFinal() ? "Final" : "Draft - not final");
        ArrayNode reasons = out.putArray("draftReasons");
        s.draftReasons().forEach(reasons::add);
        ArrayNode rows = out.putArray("deductions");
        for (Form131Statement.Row r : s.rows().stream().limit(MAX_ROWS).toList()) {
            ObjectNode o = rows.addObject();
            o.put("date", String.valueOf(r.deductionDate()));
            if (r.kindName() != null) {
                o.put("paymentKind", r.kindName());
            }
            ObjectNode invoice = AiUntrustedText.wrap(r.invoiceNumber());
            if (invoice != null) {
                o.set("invoiceNumber", invoice);
            }
            o.put("amount", PayrollAiToolResults.amount(r.amount()));
            o.put("tds", PayrollAiToolResults.amount(r.tdsAmount()));
            o.put("rateReason", r.reason());
            o.put("deposited", PayrollAiToolResults.amount(r.tdsDeposited()));
            o.put("notCovered", PayrollAiToolResults.amount(r.notCovered()));
            o.put("challans", r.challans().size());
        }
        if (s.rows().size() > MAX_ROWS) {
            out.put("note", "Only the first " + MAX_ROWS + " of " + s.rows().size() + " deductions are shown.");
        }
        out.put("screenPath", SCREEN_PATH);
        return out;
    }
}
