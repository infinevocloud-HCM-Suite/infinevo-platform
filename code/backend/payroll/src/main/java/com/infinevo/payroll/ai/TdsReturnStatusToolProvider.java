package com.infinevo.payroll.ai;

import static com.infinevo.core.ai.AiToolInputs.enumProperty;
import static com.infinevo.core.ai.AiToolInputs.rejectUnknown;
import static com.infinevo.core.ai.AiToolInputs.schema;
import static com.infinevo.core.ai.AiToolInputs.text;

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
import com.infinevo.payroll.challan.TdsChallanService;
import com.infinevo.payroll.challan.TdsForm;
import com.infinevo.payroll.challan.TdsQuarter;
import com.infinevo.payroll.challan.TdsReturnResponse;
import com.infinevo.payroll.compliance.form140.Form140PreviewResponse;
import com.infinevo.payroll.compliance.form140.Form140StatementService;
import com.infinevo.payroll.compliance.form140.Form140ValidationException;
import com.infinevo.payroll.compliance.form24q.Annexure1PreviewResponse;
import com.infinevo.payroll.compliance.form24q.DeducteeDetailRecord;
import com.infinevo.payroll.compliance.form24q.Form24QAnnexure1Service;
import com.infinevo.payroll.compliance.form24q.Form24QValidationException;
import com.infinevo.payroll.payee.PanStatus;
import java.math.BigDecimal;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@code payroll.tds_return_status} (W-125.10 §7): where one quarter's TDS return stands, for Form 138 (salary) or Form
 * 140 (payees) - TDS deducted, covered by challans, not covered, the people without a PAN and the problems list, read
 * from the same statement the Quarterly TDS return screen shows. Names are other people's text and go wrapped
 * ({@link AiUntrustedText}); no id, PAN or token number is returned. No action: challans and filing are typed on the
 * screen.
 */
@Component
public class TdsReturnStatusToolProvider implements AiToolProvider {

    static final String NAME = "payroll.tds_return_status";
    static final String VIEW = "payroll.tax.view";
    static final String MANAGE = "payroll.tax.manage";
    static final String SCREEN_PATH = "/payroll/tax/tds-return";
    static final int MAX_NAMES = 10;
    static final String SERVICE_FAILED = "The Payroll service could not answer just now. Try again later.";
    static final String NOT_ALLOWED = "Not available: the signed-in user is not allowed to see this";

    private static final Logger log = LoggerFactory.getLogger(TdsReturnStatusToolProvider.class);
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final Form24QAnnexure1Service form138;
    private final Form140StatementService form140;
    private final TdsChallanService challans;
    private final TenantClock tenantClock;
    private final TransactionOperations readOnlyTx;
    private final List<AiTool> tools;

    @Autowired
    public TdsReturnStatusToolProvider(
            Form24QAnnexure1Service form138,
            Form140StatementService form140,
            TdsChallanService challans,
            TenantClock tenantClock,
            PlatformTransactionManager transactionManager) {
        this(form138, form140, challans, tenantClock, readOnly(transactionManager));
    }

    TdsReturnStatusToolProvider(
            Form24QAnnexure1Service form138,
            Form140StatementService form140,
            TdsChallanService challans,
            TenantClock tenantClock,
            TransactionOperations readOnlyTx) {
        this.form138 = Objects.requireNonNull(form138, "form138 must not be null");
        this.form140 = Objects.requireNonNull(form140, "form140 must not be null");
        this.challans = Objects.requireNonNull(challans, "challans must not be null");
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
                        "form",
                        enumProperty(
                                "138 for salary TDS (employees), 140 for consultant, contractor and director fees"
                                        + " (payees).",
                                List.of("138", "140")),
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
                "form");

        @Override
        public String name() {
            return NAME;
        }

        @Override
        public String description() {
            return "Where a quarter's TDS return stands, for Form 138 (salary) or Form 140 (consultants and"
                    + " contractors): TDS deducted, covered by challans, not covered, who has no PAN, whether it is"
                    + " marked filed, and the problems to fix before the portal file. Quote the figures as given.";
        }

        @Override
        public JsonNode inputSchema() {
            return inputSchema.deepCopy();
        }

        @Override
        public String requiredAction() {
            return VIEW;
        }

        @Override
        public List<String> requiredAnyOf() {
            return List.of(MANAGE);
        }

        @Override
        public AiToolResult execute(AiToolContext ctx, JsonNode input) {
            JsonNode args = input == null || input.isNull() ? NODES.objectNode() : input;
            try {
                if (!args.isObject()) {
                    throw new BadInput("input must be a JSON object");
                }
                rejectUnknown(args, inputSchema.path("properties"));
                String formText = text(args, "form");
                if (formText == null || !List.of("138", "140").contains(formText.trim())) {
                    throw new BadInput("form must be 138 or 140");
                }
                TdsForm form = TdsForm.parse(formText);
                TdsQuarter quarter = quarter(args);
                JsonNode data = readOnlyTx.execute(s -> answer(form, quarter));
                return AiToolResult.success(data == null ? NODES.nullNode() : data);
            } catch (BadInput e) {
                return AiToolResult.failure(e.getMessage());
            } catch (Form140ValidationException | Form24QValidationException e) {
                return AiToolResult.failure(e.getMessage());
            } catch (AccessDeniedException e) {
                return AiToolResult.failure(NOT_ALLOWED);
            } catch (RuntimeException e) {
                log.warn("AI tool {} failed: {}", NAME, e.toString());
                return AiToolResult.failure(SERVICE_FAILED);
            }
        }
    }

    private TdsQuarter quarter(JsonNode args) {
        String fy = text(args, "financialYear");
        String q = text(args, "quarter");
        TdsQuarter today = TdsQuarter.of(tenantClock.today());
        try {
            return TdsQuarter.parse(
                    fy == null ? today.financialYear().label() : fy.trim(), q == null ? today.quarter() : q.trim());
        } catch (IllegalArgumentException e) {
            throw new BadInput(e.getMessage());
        }
    }

    private JsonNode answer(TdsForm form, TdsQuarter quarter) {
        String fy = quarter.financialYear().label();
        ObjectNode out = NODES.objectNode();
        out.put("form", form.label());
        out.put("financialYear", fy);
        out.put("quarter", quarter.quarter());
        out.put("currency", PayrollAiToolResults.CURRENCY);
        out.put("screenPath", SCREEN_PATH);
        Optional<TdsReturnResponse> filed = challans.returns(form, fy).stream()
                .filter(r -> quarter.quarter().equals(r.quarter()))
                .findFirst();
        out.put("markedFiled", filed.isPresent());
        filed.ifPresent(r -> out.put("filedOn", r.filedOn().toString()));
        BigDecimal deducted;
        BigDecimal covered;
        BigDecimal notCovered;
        Set<String> withoutPan = new LinkedHashSet<>();
        List<String> problems;
        if (form == TdsForm.F140) {
            Form140PreviewResponse p = form140.preview(fy, quarter.quarter());
            deducted = p.totals().tdsDeducted();
            covered = p.totals().covered();
            notCovered = p.totals().notCovered();
            p.rows().stream()
                    .filter(r -> r.panStatus() == PanStatus.MISSING)
                    .map(Form140PreviewResponse.Row::payeeName)
                    .filter(Objects::nonNull)
                    .forEach(withoutPan::add);
            out.put("payeeBills", p.totals().bills());
            out.put("challans", p.challans().size());
            problems = p.portalFileProblems();
        } else {
            Annexure1PreviewResponse p = form138.previewAnnexure1(fy, quarter.quarter());
            deducted = p.totalTdsDeducted();
            covered = p.totalTdsDeposited();
            notCovered = p.unallocatedTds();
            p.deductees().stream()
                    .filter(d -> "PANNOTAVBL".equals(d.pan()))
                    .map(DeducteeDetailRecord::employeeName)
                    .filter(Objects::nonNull)
                    .forEach(withoutPan::add);
            out.put("challans", p.totalChallans());
            problems = p.portalFileProblems();
        }
        put(out, "tdsDeducted", PayrollAiToolResults.amount(deducted));
        put(out, "coveredByChallans", PayrollAiToolResults.amount(covered));
        put(out, "notCovered", PayrollAiToolResults.amount(notCovered));
        String who = form == TdsForm.F140 ? "payeesWithoutPan" : "employeesWithoutPan";
        out.put(who + "Count", withoutPan.size());
        ArrayNode names = out.putArray(who);
        withoutPan.stream()
                .limit(MAX_NAMES)
                .map(AiUntrustedText::wrap)
                .filter(Objects::nonNull)
                .forEach(names::add);
        ArrayNode list = out.putArray("problems");
        problems.forEach(list::add);
        out.put("portalFileReady", problems.isEmpty());
        return out;
    }

    private static void put(ObjectNode out, String name, String value) {
        if (value != null) {
            out.put(name, value);
        }
    }
}
