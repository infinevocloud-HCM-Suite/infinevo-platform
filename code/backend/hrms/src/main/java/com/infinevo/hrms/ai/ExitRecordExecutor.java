package com.infinevo.hrms.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.infinevo.core.ai.AiActionField;
import com.infinevo.core.ai.AiToolContext;
import com.infinevo.core.ai.action.AiActionDescription;
import com.infinevo.core.ai.action.AiActionExecutor;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.core.exit.ExitReason;
import com.infinevo.hrms.exit.ExitConflictException;
import com.infinevo.hrms.exit.ExitNotFoundException;
import com.infinevo.hrms.exit.ExitRecordRequest;
import com.infinevo.hrms.exit.ExitResponse;
import com.infinevo.hrms.exit.ExitStarter;
import com.infinevo.hrms.exit.ExitValidationException;
import com.infinevo.shared.entitlement.PlatformModule;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Records the exit the AI helper proposed (W-103 §12, P4). Confirm calls {@link ExitStarter#recordForConfirmation},
 * the same checks as {@code POST /api/v1/hrms/exits}, but the exit is saved {@code WAITING_HR}: HR confirms it on the
 * exit page. A second open exit, or a bad date, ends {@code FAILED} with the reason.
 *
 * <p>It takes {@link ExitStarter} - resign and record only - and never the whole exit service, so it has no way to
 * agree, confirm, cancel, tick, mark as left or open a letter ({@code NoExitDecisionActionTest} holds this).
 */
@Component
public class ExitRecordExecutor implements AiActionExecutor {

    public static final String ACTION_CODE = "hrms.exit.record";
    static final String MANAGE = "hrms.exit.manage";

    static final String EMPLOYEE_ID = "employeeId";
    static final String EMPLOYEE_LABEL = "employeeLabel";
    static final String REASON = "reason";
    static final String NOTICE_DATE = "noticeDate";
    static final String LAST_DAY = "lastWorkingDay";

    static final String AFTER = "The exit is saved waiting for HR. HR confirms the last working day on the exit page;"
            + " the clearance list starts then.";

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final ExitStarter exits;

    public ExitRecordExecutor(ExitStarter exits) {
        this.exits = Objects.requireNonNull(exits, "exits must not be null");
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
        return PlatformModule.HRMS;
    }

    /** HR work on a colleague: the person need not be an employee. */
    @Override
    public boolean requiresEmployeeProfile() {
        return false;
    }

    @Override
    public AiActionDescription describe(AiToolContext ctx, JsonNode payload) {
        ExitRecordRequest request = request(payload);
        String who = payload.path(EMPLOYEE_LABEL).asText("the employee");
        List<AiActionField> fields = new ArrayList<>();
        fields.add(new AiActionField("Employee", who));
        fields.add(new AiActionField("Reason", ExitAiToolProvider.reasonWords(request.reason())));
        fields.add(new AiActionField(
                "Notice date",
                request.noticeDate() == null
                        ? "Not given"
                        : request.noticeDate().toString()));
        fields.add(new AiActionField("Last working day", String.valueOf(request.lastWorkingDay())));
        fields.add(new AiActionField("What happens", AFTER));
        return new AiActionDescription(
                "Record the exit of " + who + ", last working day " + request.lastWorkingDay(), fields);
    }

    @Override
    public JsonNode execute(AiToolContext ctx, JsonNode payload) {
        ExitResponse recorded;
        try {
            recorded = exits.recordForConfirmation(request(payload));
        } catch (ExitValidationException
                | ExitConflictException
                | ExitNotFoundException
                | EmployeeService.NotFoundException
                | EmployeeService.ValidationException e) {
            throw new IllegalStateException(reason(e));
        }
        ObjectNode result = NODES.objectNode();
        result.put("exitId", recorded.id().toString());
        result.put("status", recorded.status().name());
        return result;
    }

    /** The stored payload as the screen's request. Notice days and the note are never set from chat. */
    static ExitRecordRequest request(JsonNode p) {
        return new ExitRecordRequest(
                UUID.fromString(p.path(EMPLOYEE_ID).asText()),
                ExitReason.valueOf(p.path(REASON).asText()),
                p.hasNonNull(NOTICE_DATE) ? LocalDate.parse(p.path(NOTICE_DATE).asText()) : null,
                LocalDate.parse(p.path(LAST_DAY).asText()),
                null,
                null);
    }

    /** The payload, with the person's name and number as the search found them, for the card. */
    static ObjectNode payload(ExitRecordRequest request, String employeeLabel) {
        ObjectNode p = NODES.objectNode();
        p.put(EMPLOYEE_ID, request.employeeId().toString());
        p.put(EMPLOYEE_LABEL, employeeLabel);
        p.put(REASON, request.reason().name());
        if (request.noticeDate() != null) {
            p.put(NOTICE_DATE, request.noticeDate().toString());
        }
        p.put(LAST_DAY, request.lastWorkingDay().toString());
        return p;
    }

    /** The refusal in one sentence: the field messages of a validation error, else the message. */
    static String reason(RuntimeException e) {
        if (e instanceof ExitValidationException v && !v.getFieldErrors().isEmpty()) {
            return v.getFieldErrors().values().stream().collect(Collectors.joining("; "));
        }
        if (e instanceof EmployeeService.ValidationException v
                && !v.fieldErrors().isEmpty()) {
            return String.join("; ", v.fieldErrors().values());
        }
        if (e instanceof EmployeeService.NotFoundException || e instanceof ExitNotFoundException) {
            return "That employee is no longer there.";
        }
        return e.getMessage();
    }
}
