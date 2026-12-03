package com.infinevo.core.letter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.infinevo.core.ai.AiTool;
import com.infinevo.core.ai.AiToolContext;
import com.infinevo.core.ai.AiToolResult;
import com.infinevo.core.ai.action.AiActionDescription;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** W-124.5: the letter fields tool and the issue and email Confirm steps, with the services mocked. */
class LetterAiTest {

    private final ObjectMapper json = new ObjectMapper();
    private final AiToolContext hr = new AiToolContext(UUID.randomUUID(), UUID.randomUUID(), null);
    private final UUID versionId = UUID.randomUUID();
    private final UUID employeeId = UUID.randomUUID();
    private final UUID issueId = UUID.randomUUID();

    private LetterIssueService letters;
    private LetterTemplateService templates;
    private LetterIssueExecutor issue;
    private LetterSendExecutor send;
    private AiTool fields;

    @BeforeEach
    void setUp() {
        letters = mock(LetterIssueService.class);
        templates = mock(LetterTemplateService.class);
        issue = new LetterIssueExecutor(letters);
        send = new LetterSendExecutor(letters);
        fields = new LetterAiToolProvider(templates).tools().get(0);
        when(templates.types())
                .thenReturn(List.of(new LetterTypeResponse(
                        LetterType.SALARY_REVISION,
                        "Salary revision letter",
                        List.of(
                                LetterField.text("employee_name", "Employee name", "Asha Rao"),
                                LetterField.table("salary_table", "Salary table", "Each component")))));
    }

    private LetterIssueResponse issued(Instant emailedAt) {
        return new LetterIssueResponse(
                issueId,
                UUID.randomUUID(),
                "Standard",
                LetterType.SALARY_REVISION,
                versionId,
                employeeId,
                UUID.randomUUID(),
                "Salary revision 2026-10-01 - E-001 Asha Rao.pdf",
                "Priya Nair",
                "Head of HR",
                Instant.parse("2026-12-03T10:00:00Z"),
                "hr",
                emailedAt,
                emailedAt == null ? null : "hr");
    }

    @Test
    @DisplayName("fields: each field written as {{name}}, a table marked, with the how-to")
    void listsFields() throws Exception {
        AiToolResult result = fields.execute(hr, json.readTree("{\"letterType\":\"SALARY_REVISION\"}"));

        assertThat(result.ok()).isTrue();
        JsonNode type = result.data().path("letterTypes").get(0);
        assertThat(type.path("letterType").asText()).isEqualTo("Salary revision letter");
        assertThat(type.path("fields").get(0).path("write").asText()).isEqualTo("{{employee_name}}");
        assertThat(type.path("fields").get(1).path("kind").asText()).startsWith("table");
        assertThat(result.data().path("howTo").asText()).contains("Upload Word template", "letterhead");
        assertThat(fields.requiredAction()).isEqualTo("core.letter_template.manage");
        assertThat(fields.requiredAnyOf()).containsExactly("core.letter.issue");
    }

    @Test
    @DisplayName("fields: an unknown input is refused")
    void unknownInput() throws Exception {
        AiToolResult result = fields.execute(hr, json.readTree("{\"employee\":\"E-001\"}"));
        assertThat(result.ok()).isFalse();
    }

    @Test
    @DisplayName("issue card: employee, letter, template and signatory, from the plan; says it is not emailed")
    void issueCard() {
        when(letters.plan(any()))
                .thenReturn(new LetterIssuePlan(
                        UUID.randomUUID(),
                        "Standard",
                        LetterType.SALARY_REVISION,
                        employeeId,
                        "Asha Rao (E-001)",
                        "Salary revision 2026-10-01",
                        "Priya Nair",
                        "Head of HR"));
        JsonNode payload = LetterIssueExecutor.payload(null, LetterType.SALARY_REVISION, versionId, null, null);

        AiActionDescription card = issue.describe(hr, payload);

        assertThat(card.summary()).isEqualTo("Issue the salary revision letter for Asha Rao (E-001)");
        assertThat(card.fields())
                .extracting(f -> f.label() + ": " + f.value())
                .contains("Template: Standard", "Signatory: Priya Nair, Head of HR");
        assertThat(card.fields().get(card.fields().size() - 1).value()).contains("not emailed");
    }

    @Test
    @DisplayName("issue card: a refusal is shown on the card; Confirm then fails with the same reason")
    void issueRefused() {
        when(letters.plan(any())).thenThrow(new LetterErrors.Conflict("The template Standard is retired"));
        when(letters.issue(any())).thenThrow(new LetterErrors.Conflict("The template Standard is retired"));
        JsonNode payload =
                LetterIssueExecutor.payload(UUID.randomUUID(), LetterType.SALARY_REVISION, versionId, null, null);

        assertThat(issue.describe(hr, payload).fields().toString()).contains("retired");
        assertThatThrownBy(() -> issue.execute(hr, payload))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The template Standard is retired");
    }

    @Test
    @DisplayName("issue Confirm: the screen's request, and the employee for the link")
    void issueRuns() {
        when(letters.issue(any())).thenReturn(issued(null));
        JsonNode payload = LetterIssueExecutor.payload(null, LetterType.SALARY_REVISION, versionId, "Priya Nair", null);

        JsonNode result = issue.execute(hr, payload);

        verify(letters).issue(new LetterIssueRequest(null, LetterType.SALARY_REVISION, versionId, "Priya Nair", null));
        assertThat(result.path("employeeId").asText()).isEqualTo(employeeId.toString());
        assertThat(issue.requiredAction()).isEqualTo("core.letter.issue");
        assertThat(issue.requiresEmployeeProfile()).isFalse();
    }

    @Test
    @DisplayName("issue Confirm: an employee no longer there is a refusal, not a server error")
    void issueEmployeeGone() {
        when(letters.issue(any()))
                .thenThrow(new com.infinevo.core.employee.EmployeeService.NotFoundException(employeeId));
        JsonNode payload = LetterIssueExecutor.payload(null, LetterType.SALARY_REVISION, versionId, null, null);

        assertThatThrownBy(() -> issue.execute(hr, payload))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage(LetterIssueExecutor.GONE);
    }

    @Test
    @DisplayName("email card: says a link is sent, not the file, and when it was sent before")
    void sendCard() {
        when(letters.get(issueId)).thenReturn(issued(Instant.parse("2026-12-03T11:00:00Z")));

        AiActionDescription card = send.describe(hr, LetterSendExecutor.payload(issueId));

        assertThat(card.summary()).startsWith("Email Salary revision 2026-10-01");
        assertThat(card.fields().toString()).contains("Yes, on 3 December 2026", "seven days", "not attached");
    }

    @Test
    @DisplayName("email Confirm: no work email ends with the service's reason")
    void sendRefused() {
        when(letters.send(issueId))
                .thenThrow(new LetterErrors.Conflict(
                        "The employee has no work email; download the letter and send it" + " yourself"));

        assertThatThrownBy(() -> send.execute(hr, LetterSendExecutor.payload(issueId)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no work email");
        verify(letters, never()).issue(any());
    }
}
