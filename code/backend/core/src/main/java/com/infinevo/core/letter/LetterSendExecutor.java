package com.infinevo.core.letter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.infinevo.core.ai.AiActionField;
import com.infinevo.core.ai.AiToolContext;
import com.infinevo.core.ai.action.AiActionDescription;
import com.infinevo.core.ai.action.AiActionExecutor;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Emails an issued letter's download link to the employee (W-124.5), what Send on the Salary tab does
 * ({@link LetterIssueService#send}): a seven-day link, never the file, to the work email. No work email ends
 * {@code FAILED} with the reason.
 */
@Component
public class LetterSendExecutor implements AiActionExecutor {

    public static final String ACTION_CODE = "core.letter.send";
    static final String ISSUE = "core.letter.issue";
    static final String ISSUE_ID = "letterIssueId";

    static final String AFTER = "The employee gets an email with a link to download the letter. The link works for"
            + " seven days. The file itself is not attached.";

    private static final DateTimeFormatter DAY =
            DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH).withZone(java.time.ZoneOffset.UTC);
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final LetterIssueService letters;

    public LetterSendExecutor(LetterIssueService letters) {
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

    @Override
    public boolean requiresEmployeeProfile() {
        return false;
    }

    @Override
    public AiActionDescription describe(AiToolContext ctx, JsonNode payload) {
        List<AiActionField> fields = new ArrayList<>();
        LetterIssueResponse letter;
        try {
            letter = letters.get(issueId(payload));
        } catch (RuntimeException e) {
            fields.add(new AiActionField("Check", "The letter could not be found: " + LetterIssueExecutor.reason(e)));
            return new AiActionDescription("Email a letter", fields);
        }
        fields.add(new AiActionField("Letter", letter.fileName()));
        fields.add(new AiActionField("Issued", DAY.format(letter.issuedAt())));
        fields.add(new AiActionField(
                "Emailed before",
                letter.emailedAt() == null
                        ? "No"
                        : "Yes, on " + DAY.format(letter.emailedAt()) + ". It is sent again."));
        fields.add(new AiActionField("What happens", AFTER));
        return new AiActionDescription("Email " + letter.fileName() + " to the employee", fields);
    }

    @Override
    public JsonNode execute(AiToolContext ctx, JsonNode payload) {
        LetterIssueResponse sent;
        try {
            sent = letters.send(issueId(payload));
        } catch (LetterErrors.Invalid | LetterErrors.NotFound | LetterErrors.Conflict e) {
            throw new IllegalStateException(e.getMessage());
        } catch (com.infinevo.core.employee.EmployeeService.NotFoundException e) {
            throw new IllegalStateException(LetterIssueExecutor.GONE);
        }
        ObjectNode result = NODES.objectNode();
        result.put("letterIssueId", sent.id().toString());
        result.put("employeeId", sent.employeeId().toString());
        return result;
    }

    public static ObjectNode payload(UUID issueId) {
        return NODES.objectNode().put(ISSUE_ID, issueId.toString());
    }

    private static UUID issueId(JsonNode p) {
        return UUID.fromString(p.path(ISSUE_ID).asText());
    }
}
