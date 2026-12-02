package com.infinevo.hrms.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.infinevo.core.ai.AiActionField;
import com.infinevo.core.ai.AiToolContext;
import com.infinevo.core.ai.action.AiActionDescription;
import com.infinevo.core.ai.action.AiActionExecutor;
import com.infinevo.hrms.exit.ExitConflictException;
import com.infinevo.hrms.exit.ExitResponse;
import com.infinevo.hrms.exit.ExitStarter;
import com.infinevo.hrms.exit.ExitValidationException;
import com.infinevo.hrms.exit.ResignRequest;
import com.infinevo.shared.entitlement.PlatformModule;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * Submits the resignation the AI helper proposed to the signed-in employee (W-103 §12). Confirm calls
 * {@link ExitStarter#resign}, what {@code POST /api/v1/me/exit} calls, so every check of the screen runs again: an
 * exit opened in between, or a last day in the past, ends {@code FAILED} with the reason.
 *
 * <p>It takes {@link ExitStarter} only, so it cannot withdraw, agree or confirm ({@code NoExitDecisionActionTest}).
 */
@Component
public class ResignationSubmitExecutor implements AiActionExecutor {

    public static final String ACTION_CODE = "hrms.exit.resign";
    static final String SUBMIT_OWN = "hrms.exit.submit_own";

    static final String LAST_DAY = "lastWorkingDay";
    static final String NOTE = "note";

    static final String AFTER = "Your resignation goes to your reporting manager, who agrees the last working day, and"
            + " then to HR, who confirms it. With no manager it goes straight to HR. You can withdraw it on My"
            + " portal, Resignation until HR confirms it.";

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final ExitStarter exits;

    public ResignationSubmitExecutor(ExitStarter exits) {
        this.exits = Objects.requireNonNull(exits, "exits must not be null");
    }

    @Override
    public String actionCode() {
        return ACTION_CODE;
    }

    @Override
    public String requiredAction() {
        return SUBMIT_OWN;
    }

    @Override
    public PlatformModule requiredModule() {
        return PlatformModule.HRMS;
    }

    @Override
    public AiActionDescription describe(AiToolContext ctx, JsonNode payload) {
        ResignRequest request = request(payload);
        List<AiActionField> fields = new ArrayList<>();
        fields.add(new AiActionField("Last working day", String.valueOf(request.lastWorkingDay())));
        if (request.note() != null) {
            fields.add(new AiActionField("Note", request.note()));
        }
        fields.add(new AiActionField("What happens", AFTER));
        return new AiActionDescription("Submit your resignation, last working day " + request.lastWorkingDay(), fields);
    }

    @Override
    public JsonNode execute(AiToolContext ctx, JsonNode payload) {
        ExitResponse submitted;
        try {
            submitted = exits.resign(request(payload));
        } catch (ExitValidationException | ExitConflictException e) {
            throw new IllegalStateException(ExitRecordExecutor.reason(e));
        }
        ObjectNode result = NODES.objectNode();
        result.put("exitId", submitted.id().toString());
        result.put("status", submitted.status().name());
        return result;
    }

    static ResignRequest request(JsonNode p) {
        return new ResignRequest(
                LocalDate.parse(p.path(LAST_DAY).asText()),
                p.hasNonNull(NOTE) ? p.path(NOTE).asText() : null);
    }

    static ObjectNode payload(ResignRequest request) {
        ObjectNode p = NODES.objectNode();
        p.put(LAST_DAY, request.lastWorkingDay().toString());
        if (request.note() != null) {
            p.put(NOTE, request.note());
        }
        return p;
    }
}
