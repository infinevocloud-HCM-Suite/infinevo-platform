package com.infinevo.core.letter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.infinevo.core.ai.AiActionField;
import com.infinevo.core.ai.AiToolContext;
import com.infinevo.core.ai.action.AiActionDescription;
import com.infinevo.core.ai.action.AiActionExecutor;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Issues the letter the AI helper proposed (W-124.5). Confirm calls {@link LetterIssueService#issue}, what
 * {@code POST /api/v1/letters} calls, so the screen's checks run again: a retired template, a cancelled salary
 * version or an employee no longer there ends {@code FAILED} with the reason. A caller who has meanwhile lost the
 * subject's read right is refused with 403 and the intent stays proposed, as for any action whose right is gone.
 *
 * <p>It stores the file in the employee's documents and nothing more: it sends no email. Emailing is its own step
 * ({@link LetterSendExecutor}), confirmed separately.
 */
@Component
public class LetterIssueExecutor implements AiActionExecutor {

    public static final String ACTION_CODE = "core.letter.issue";
    static final String ISSUE = "core.letter.issue";

    static final String TEMPLATE_ID = "templateId";
    static final String LETTER_TYPE = "letterType";
    static final String SUBJECT_ID = "subjectId";
    static final String SIGNATORY_NAME = "signatoryName";
    static final String SIGNATORY_TITLE = "signatoryTitle";

    static final String GONE = "That employee is no longer there.";
    static final String AFTER = "The letter is saved in the employee's documents, where the employee can see it."
            + " It is not emailed: ask to email it, or use Send on the Salary tab.";

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final LetterIssueService letters;

    public LetterIssueExecutor(LetterIssueService letters) {
        this.letters = Objects.requireNonNull(letters, "letters must not be null");
    }

    @Override
    public String actionCode() {
        return ACTION_CODE;
    }

    @Override
    public String requiredAction() {
        return ISSUE;
    }

    /** HR work about another person: the caller need not be an employee. */
    @Override
    public boolean requiresEmployeeProfile() {
        return false;
    }

    @Override
    public AiActionDescription describe(AiToolContext ctx, JsonNode payload) {
        LetterIssueRequest request = request(payload);
        List<AiActionField> fields = new ArrayList<>();
        LetterIssuePlan plan;
        try {
            plan = letters.plan(request);
        } catch (RuntimeException e) {
            fields.add(new AiActionField("Letter", request.letterType().label()));
            fields.add(new AiActionField("Check", "Could not be prepared: " + reason(e)));
            return new AiActionDescription(
                    "Issue a " + request.letterType().label().toLowerCase(), fields);
        }
        fields.add(new AiActionField("Employee", plan.employeeLabel()));
        fields.add(new AiActionField("Letter", plan.fileTitle()));
        fields.add(new AiActionField("Template", plan.templateName()));
        fields.add(new AiActionField("Signatory", signatory(plan)));
        fields.add(new AiActionField("What happens", AFTER));
        return new AiActionDescription(
                "Issue the " + plan.letterType().label().toLowerCase() + " for " + plan.employeeLabel(), fields);
    }

    @Override
    public JsonNode execute(AiToolContext ctx, JsonNode payload) {
        LetterIssueResponse issued;
        try {
            issued = letters.issue(request(payload));
        } catch (LetterErrors.Invalid | LetterErrors.NotFound | LetterErrors.Conflict e) {
            throw new IllegalStateException(e.getMessage());
        } catch (com.infinevo.core.employee.EmployeeService.NotFoundException e) {
            throw new IllegalStateException(GONE);
        }
        ObjectNode result = NODES.objectNode();
        result.put("letterIssueId", issued.id().toString());
        result.put("employeeId", issued.employeeId().toString());
        result.put("fileName", issued.fileName());
        return result;
    }

    /** The payload the tool stores: the screen's request, the signatory only when the user named one. */
    public static ObjectNode payload(
            UUID templateId, LetterType type, UUID subjectId, String signatoryName, String signatoryTitle) {
        ObjectNode p = NODES.objectNode();
        if (templateId != null) {
            p.put(TEMPLATE_ID, templateId.toString());
        }
        p.put(LETTER_TYPE, type.name());
        p.put(SUBJECT_ID, subjectId.toString());
        if (signatoryName != null) {
            p.put(SIGNATORY_NAME, signatoryName);
        }
        if (signatoryTitle != null) {
            p.put(SIGNATORY_TITLE, signatoryTitle);
        }
        return p;
    }

    static LetterIssueRequest request(JsonNode p) {
        return new LetterIssueRequest(
                p.hasNonNull(TEMPLATE_ID) ? UUID.fromString(p.path(TEMPLATE_ID).asText()) : null,
                LetterType.valueOf(p.path(LETTER_TYPE).asText()),
                UUID.fromString(p.path(SUBJECT_ID).asText()),
                p.hasNonNull(SIGNATORY_NAME) ? p.path(SIGNATORY_NAME).asText() : null,
                p.hasNonNull(SIGNATORY_TITLE) ? p.path(SIGNATORY_TITLE).asText() : null);
    }

    static String signatory(LetterIssuePlan plan) {
        String name = plan.signatoryName() == null ? "" : plan.signatoryName();
        String title = plan.signatoryTitle() == null ? "" : plan.signatoryTitle();
        if (name.isEmpty() && title.isEmpty()) {
            return "None on the template";
        }
        return title.isEmpty() ? name : name.isEmpty() ? title : name + ", " + title;
    }

    static String reason(RuntimeException e) {
        if (e instanceof org.springframework.security.access.AccessDeniedException) {
            return "you may not read what this letter is about";
        }
        return e.getMessage() == null ? "the service refused it" : e.getMessage();
    }
}
