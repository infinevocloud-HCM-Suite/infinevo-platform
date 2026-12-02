package com.infinevo.payroll.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.infinevo.core.ai.AiActionField;
import com.infinevo.core.ai.AiToolContext;
import com.infinevo.core.ai.action.AiActionDescription;
import com.infinevo.core.ai.action.AiActionExecutor;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.payroll.settlement.SettlementConflictException;
import com.infinevo.payroll.settlement.SettlementLineKind;
import com.infinevo.payroll.settlement.SettlementReason;
import com.infinevo.payroll.settlement.SettlementRequest;
import com.infinevo.payroll.settlement.SettlementResponse;
import com.infinevo.payroll.settlement.SettlementStarter;
import com.infinevo.payroll.settlement.SettlementValidationException;
import com.infinevo.shared.entitlement.PlatformModule;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Starts the draft final settlement the AI helper proposed (W-90 §11). Confirm calls
 * {@link SettlementStarter#start}, what {@code POST /api/v1/payroll/settlements} calls
 * ({@code settlement/SettlementController.java}), so every check of the screen runs again: a settlement
 * started in between, or a monthly run that has meanwhile included the employee, ends {@code FAILED} with
 * the reason.
 *
 * <p>It makes a {@code DRAFT} and nothing else: no pay run exists until finance approves the settlement
 * on its screen, and nothing is paid. The card shows the preview - the drafted lines and the net - worked
 * out again from the stored payload each time it is shown, never from text the model wrote.
 *
 * <p>It takes {@link SettlementStarter} - preview and start only - and never the whole settlement
 * service, so it has no way to approve, pay or cancel ({@code NoPayRunActionTest} holds this).
 */
@Component
public class SettlementStartExecutor implements AiActionExecutor {

    public static final String ACTION_CODE = "payroll.settlement.start";
    static final String MANAGE = "payroll.settlement.manage";

    static final String EMPLOYEE_ID = "employeeId";
    static final String LAST_DAY = "lastWorkingDay";
    static final String REASON = "reason";
    static final String NOTICE_GIVEN = "noticeGivenOn";
    static final String HOLD_SALARY = "salaryHeld";

    static final String HELD = "Held: paid inside this settlement, not by the monthly pay run";
    static final String NOT_HELD = "Not held: the monthly pay run pays it";
    static final String AFTER = "A draft is made. You check its lines on the settlement's page; finance approves it"
            + " there, and it is paid through its own pay run.";

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final SettlementStarter settlements;

    public SettlementStartExecutor(SettlementStarter settlements) {
        this.settlements = Objects.requireNonNull(settlements, "settlements must not be null");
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

    /** Payroll work on a leaver: the officer need not be an employee. */
    @Override
    public boolean requiresEmployeeProfile() {
        return false;
    }

    @Override
    public AiActionDescription describe(AiToolContext ctx, JsonNode payload) {
        SettlementRequest request = request(payload);
        List<AiActionField> fields = new ArrayList<>();
        SettlementResponse preview;
        try {
            preview = settlements.preview(request);
        } catch (SettlementValidationException | SettlementConflictException | EmployeeService.NotFoundException e) {
            // The card still says what would be sent; Confirm will be refused with the same reason.
            header(fields, null, request);
            fields.add(new AiActionField("Preview", "Could not be worked out: " + reason(e)));
            return new AiActionDescription("Start a final settlement", fields);
        }
        String who = label(preview.employee());
        header(fields, who, request);
        for (SettlementResponse.Line line : preview.lines()) {
            fields.add(new AiActionField(
                    line.label() + (line.kind() == SettlementLineKind.DEDUCTION ? " (deduction)" : ""),
                    money(line.amount())));
        }
        if (preview.lines().isEmpty()) {
            fields.add(new AiActionField("Lines", "None worked out. Lines can be added on the settlement's page."));
        }
        SettlementResponse.Totals totals = preview.totals();
        boolean toRecover = totals.recoverableFromEmployee() != null
                && totals.recoverableFromEmployee().signum() > 0;
        fields.add(new AiActionField("Total earnings", money(totals.totalEarnings())));
        fields.add(new AiActionField("Total deductions", money(totals.totalDeductions())));
        fields.add(
                toRecover
                        ? new AiActionField("Amount to recover from employee", money(totals.recoverableFromEmployee()))
                        : new AiActionField("Net payable", money(totals.netPayable())));
        if (preview.taxNote() != null && !preview.taxNote().isBlank()) {
            fields.add(new AiActionField("Tax", preview.taxNote()));
        }
        for (String note : preview.notes()) {
            fields.add(new AiActionField("Note", note));
        }
        fields.add(new AiActionField("What happens", AFTER));
        return new AiActionDescription(
                "Start a final settlement for " + who + ", last working day " + request.lastWorkingDay() + ": "
                        + (toRecover
                                ? "to recover " + money(totals.recoverableFromEmployee())
                                : "net payable " + money(totals.netPayable())),
                fields);
    }

    @Override
    public JsonNode execute(AiToolContext ctx, JsonNode payload) {
        SettlementResponse started;
        try {
            started = settlements.start(request(payload));
        } catch (SettlementValidationException | SettlementConflictException | EmployeeService.NotFoundException e) {
            throw new IllegalStateException(reason(e));
        }
        ObjectNode result = NODES.objectNode();
        result.put("settlementId", started.id().toString());
        result.put("status", started.status().name());
        return result;
    }

    private static void header(List<AiActionField> fields, String who, SettlementRequest request) {
        if (who != null) {
            fields.add(new AiActionField("Employee", who));
        }
        fields.add(new AiActionField("Last working day", String.valueOf(request.lastWorkingDay())));
        fields.add(new AiActionField("Reason", words(request.reason())));
        fields.add(new AiActionField(
                "Notice given on",
                request.noticeGivenOn() == null
                        ? "Not known"
                        : request.noticeGivenOn().toString()));
        fields.add(
                new AiActionField("Last month's salary", Boolean.TRUE.equals(request.salaryHeld()) ? HELD : NOT_HELD));
    }

    /** The stored payload as the screen's request. The notice days are never set from chat. */
    static SettlementRequest request(JsonNode p) {
        return new SettlementRequest(
                UUID.fromString(p.path(EMPLOYEE_ID).asText()),
                LocalDate.parse(p.path(LAST_DAY).asText()),
                p.hasNonNull(NOTICE_GIVEN)
                        ? LocalDate.parse(p.path(NOTICE_GIVEN).asText())
                        : null,
                SettlementReason.valueOf(p.path(REASON).asText()),
                null,
                p.path(HOLD_SALARY).asBoolean(false));
    }

    static ObjectNode payload(SettlementRequest request) {
        ObjectNode p = NODES.objectNode();
        p.put(EMPLOYEE_ID, request.employeeId().toString());
        p.put(LAST_DAY, request.lastWorkingDay().toString());
        p.put(REASON, request.reason().name());
        if (request.noticeGivenOn() != null) {
            p.put(NOTICE_GIVEN, request.noticeGivenOn().toString());
        }
        p.put(HOLD_SALARY, Boolean.TRUE.equals(request.salaryHeld()));
        return p;
    }

    /** "Asha Rao (E-001)". */
    static String label(SettlementResponse.Employee employee) {
        if (employee == null) {
            return "the employee";
        }
        String name = employee.name() == null || employee.name().isBlank() ? null : employee.name();
        String number = employee.number() == null || employee.number().isBlank() ? null : employee.number();
        if (name == null || name.equals(number)) {
            return number == null ? "the employee" : number;
        }
        return number == null ? name : name + " (" + number + ")";
    }

    /** The refusal in one sentence: the field messages of a validation error, else the message. */
    static String reason(RuntimeException e) {
        if (e instanceof SettlementValidationException v && !v.getFieldErrors().isEmpty()) {
            return v.getFieldErrors().entrySet().stream()
                    .map(entry -> entry.getKey() + " " + entry.getValue())
                    .collect(Collectors.joining("; "));
        }
        if (e instanceof EmployeeService.NotFoundException) {
            return "That employee is no longer there.";
        }
        return e.getMessage();
    }

    static String words(SettlementReason reason) {
        if (reason == null) {
            return "";
        }
        String lower = reason.name().toLowerCase(java.util.Locale.ROOT);
        return Character.toUpperCase(lower.charAt(0)) + lower.substring(1);
    }

    static String money(BigDecimal value) {
        return PayrollAiToolResults.CURRENCY + " "
                + PayrollAiToolResults.amount(value == null ? BigDecimal.ZERO : value);
    }
}
