package com.infinevo.hrms.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.infinevo.core.ai.AiIntentStatus;
import com.infinevo.core.ai.AiProposedAction;
import com.infinevo.core.ai.AiTool;
import com.infinevo.core.ai.AiToolContext;
import com.infinevo.core.ai.AiToolResult;
import com.infinevo.core.ai.action.AiActionDescription;
import com.infinevo.core.ai.action.AiActionProposals;
import com.infinevo.core.employee.EmployeeQueryService;
import com.infinevo.core.employee.EmployeeSummaryResponse;
import com.infinevo.core.employee.EmploymentStatus;
import com.infinevo.core.exit.ExitReason;
import com.infinevo.core.exit.FinalSettlementFacts;
import com.infinevo.hrms.exit.ClearanceResponse;
import com.infinevo.hrms.exit.ClearanceStatus;
import com.infinevo.hrms.exit.ExitConflictException;
import com.infinevo.hrms.exit.ExitLetterKind;
import com.infinevo.hrms.exit.ExitLetterState;
import com.infinevo.hrms.exit.ExitReader;
import com.infinevo.hrms.exit.ExitRecordRequest;
import com.infinevo.hrms.exit.ExitResponse;
import com.infinevo.hrms.exit.ExitService;
import com.infinevo.hrms.exit.ExitSource;
import com.infinevo.hrms.exit.ExitStarter;
import com.infinevo.hrms.exit.ExitStatus;
import com.infinevo.hrms.exit.MyExitResponse;
import com.infinevo.hrms.exit.ResignRequest;
import com.infinevo.shared.entitlement.PlatformModule;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;

/**
 * W-103 §12: the exit tools answer in words with no ids, the two proposals make a card and nothing else, and the two
 * executors begin an exit through {@link ExitStarter} only.
 */
class ExitAiToolProviderTest {

    private static final Pattern UUID_TEXT =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private static final LocalDate LAST_DAY = LocalDate.of(2026, 12, 10);

    private final ObjectMapper json = new ObjectMapper();
    private final UUID asha = UUID.randomUUID();
    private final UUID exitId = UUID.randomUUID();
    private final AiToolContext hr = new AiToolContext(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    private final AiToolContext leaver = new AiToolContext(hr.tenantId(), UUID.randomUUID(), asha);

    private ExitService exits;
    private EmployeeQueryService employees;
    private AiActionProposals proposals;
    private List<JsonNode> proposed;
    private AiTool status;
    private AiTool own;
    private AiTool record;
    private AiTool resign;
    private ExitRecordExecutor recordExec;
    private ResignationSubmitExecutor resignExec;

    @BeforeEach
    void setUp() {
        exits = mock(ExitService.class);
        employees = mock(EmployeeQueryService.class);
        proposals = mock(AiActionProposals.class);
        proposed = new ArrayList<>();
        recordExec = new ExitRecordExecutor(exits);
        resignExec = new ResignationSubmitExecutor(exits);
        when(employees.canSearch()).thenReturn(true);
        when(employees.search(eq("Asha"), any(), anyBoolean(), any()))
                .thenReturn(new PageImpl<>(List.of(employee(asha, "E-001", "Asha", "Rao"))));
        when(employees.search(eq("Nobody"), any(), anyBoolean(), any())).thenReturn(new PageImpl<>(List.of()));
        when(proposals.propose(any(), any(), any())).thenAnswer(inv -> {
            String code = inv.getArgument(1);
            JsonNode payload = inv.getArgument(2);
            proposed.add(payload);
            AiActionDescription d = code.equals(ExitRecordExecutor.ACTION_CODE)
                    ? recordExec.describe(hr, payload)
                    : resignExec.describe(leaver, payload);
            return new AiProposedAction(
                    UUID.randomUUID(), code, d.summary(), d.fields(), AiIntentStatus.PROPOSED, Instant.now());
        });
        List<AiTool> tools = new ExitAiToolProvider(exits, employees, proposals).tools();
        status = tools.get(0);
        own = tools.get(1);
        record = tools.get(2);
        resign = tools.get(3);
    }

    private static EmployeeSummaryResponse employee(UUID id, String number, String first, String last) {
        return new EmployeeSummaryResponse(
                id,
                number,
                first,
                null,
                last,
                null,
                null,
                EmploymentStatus.ACTIVE,
                LocalDate.of(2020, 4, 1),
                null,
                null,
                null,
                null,
                true,
                null,
                false);
    }

    private ExitResponse exit(ExitStatus st, FinalSettlementFacts.FinalSettlement settlement, boolean payroll) {
        return new ExitResponse(
                exitId,
                asha,
                "Asha Rao",
                "E-001",
                LocalDate.of(2020, 4, 1),
                ExitReason.RESIGNATION,
                ExitSource.EMPLOYEE,
                st,
                LocalDate.of(2026, 11, 10),
                LAST_DAY,
                LAST_DAY,
                30,
                null,
                null,
                null,
                "Ravi Kumar",
                null,
                null,
                null,
                UUID.randomUUID(),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                2,
                1,
                List.of(
                        new ClearanceResponse(
                                UUID.randomUUID(),
                                "ID_CARD_RETURNED",
                                "ID card returned",
                                false,
                                1,
                                ClearanceStatus.DONE,
                                null,
                                "Neha",
                                Instant.now()),
                        new ClearanceResponse(
                                UUID.randomUUID(),
                                "HANDOVER_DONE",
                                "Work handed over",
                                true,
                                2,
                                ClearanceStatus.PENDING,
                                null,
                                null,
                                null)),
                false,
                LAST_DAY.plusDays(1),
                false,
                null,
                0,
                Instant.now(),
                settlement,
                payroll,
                List.of(
                        new ExitLetterState(ExitLetterKind.EXPERIENCE, true, null, null),
                        new ExitLetterState(
                                ExitLetterKind.RELIEVING,
                                false,
                                "The relieving letter is ready once the final settlement is paid.",
                                null)),
                false,
                true,
                false,
                true);
    }

    private AiToolResult run(AiTool tool, AiToolContext ctx, String input) throws Exception {
        return tool.execute(ctx, json.readTree(input));
    }

    @Test
    @DisplayName("names, actions and the licence prefix: status for HR or the manager, own for the employee")
    void namesAndActions() {
        assertThat(List.of(status.name(), own.name(), record.name(), resign.name()))
                .containsExactly(
                        "hrms.exit_status", "hrms.my_exit", "hrms.propose_exit_record", "hrms.propose_resignation");
        assertThat(status.requiredAction()).isEqualTo("hrms.exit.read");
        assertThat(status.requiredAnyOf()).containsExactly("hrms.exit.approve");
        assertThat(own.requiredAction()).isEqualTo("hrms.exit.read_own");
        assertThat(own.needsEmployee()).isTrue();
        assertThat(record.requiredAction()).isEqualTo("hrms.exit.manage");
        assertThat(resign.requiredAction()).isEqualTo("hrms.exit.submit_own");
        assertThat(resign.needsEmployee()).isTrue();
        assertThat(recordExec.actionCode()).isEqualTo("hrms.exit.record");
        assertThat(recordExec.requiredAction()).isEqualTo("hrms.exit.manage");
        assertThat(recordExec.requiredModule()).isEqualTo(PlatformModule.HRMS);
        assertThat(recordExec.requiresEmployeeProfile()).isFalse();
        assertThat(resignExec.actionCode()).isEqualTo("hrms.exit.resign");
        assertThat(resignExec.requiredAction()).isEqualTo("hrms.exit.submit_own");
        assertThat(resignExec.requiresEmployeeProfile()).isTrue();
        assertThat(status.description()).contains("Mark as left").contains("Start settlement");
    }

    @Test
    @DisplayName("status: stage, last day, who acts next, pending items, letters and the settlement, with no ids")
    void statusAnswers() throws Exception {
        when(exits.latestFor(asha))
                .thenReturn(Optional.of(exit(
                        ExitStatus.CONFIRMED,
                        new FinalSettlementFacts.FinalSettlement(FinalSettlementFacts.Status.DRAFT, LAST_DAY, null),
                        true)));

        AiToolResult result = run(status, hr, "{\"employee\":\"Asha Rao\"}");

        assertThat(result.ok()).as(String.valueOf(result.error())).isTrue();
        JsonNode d = result.data();
        assertThat(d.get("stage").asText()).isEqualTo("Confirmed");
        assertThat(d.get("lastWorkingDay").asText()).isEqualTo("2026-12-10");
        assertThat(d.get("whoActsNext").asText()).contains("marks the employee as left");
        assertThat(d.get("clearancePending").toString()).isEqualTo("[\"Work handed over\"]");
        assertThat(d.get("letters").get(0).get("ready").asText()).isEqualTo("Ready to open");
        assertThat(d.get("finalSettlement").asText()).startsWith("Draft");
        assertThat(UUID_TEXT.matcher(d.toString()).find()).isFalse();
    }

    @Test
    @DisplayName("status: none recorded gives the steps; unknown person and no search are told plainly")
    void statusWithoutExit() throws Exception {
        when(exits.latestFor(asha)).thenReturn(Optional.empty());
        JsonNode none = run(status, hr, "{\"employee\":\"Asha Rao\"}").data();
        assertThat(none.get("message").asText()).isEqualTo(ExitAiToolProvider.NO_EXIT);
        assertThat(none.get("howTo").asText()).contains("Record an exit");

        assertThat(run(status, hr, "{\"employee\":\"Nobody\"}").error()).isEqualTo(ExitAiToolProvider.NO_EMPLOYEE);
        when(employees.canSearch()).thenReturn(false);
        assertThat(run(status, hr, "{\"employee\":\"Asha Rao\"}").error()).isEqualTo(ExitAiToolProvider.NO_SEARCH);
        assertThat(run(status, hr, "{\"employee\":\"Asha Rao\",\"status\":\"LEFT\"}")
                        .error())
                .contains("unknown input");
    }

    @Test
    @DisplayName("my_exit: the employee's own stage without the settlement; none offers the suggested day")
    void ownAnswers() throws Exception {
        when(exits.mine()).thenReturn(new MyExitResponse(exit(ExitStatus.WAITING_HR, null, true), null, 30, false));
        JsonNode mine = run(own, leaver, "{}").data();
        assertThat(mine.get("stage").asText()).isEqualTo("Waiting for HR");
        assertThat(mine.get("whoActsNext").asText()).contains("You can withdraw");
        assertThat(mine.has("finalSettlement")).isFalse();
        assertThat(UUID_TEXT.matcher(mine.toString()).find()).isFalse();

        when(exits.mine()).thenReturn(new MyExitResponse(null, LAST_DAY, 30, true));
        JsonNode none = run(own, leaver, "{}").data();
        assertThat(none.get("message").asText()).isEqualTo(ExitAiToolProvider.NO_OWN);
        assertThat(none.get("suggestedLastWorkingDay").asText()).isEqualTo("2026-12-10");
    }

    @Test
    @DisplayName("propose_exit_record: a card, nothing saved; Confirm records it for HR to confirm")
    void proposeRecord() throws Exception {
        when(exits.latestFor(asha)).thenReturn(Optional.empty());

        AiToolResult result = run(
                record,
                hr,
                "{\"employee\":\"Asha Rao\",\"reason\":\"TERMINATION\",\"lastWorkingDay\":\"2026-12-10\","
                        + "\"noticeDate\":\"2026-11-10\"}");

        assertThat(result.ok()).as(String.valueOf(result.error())).isTrue();
        assertThat(result.data().get("summary").asText())
                .isEqualTo("Record the exit of Asha Rao (E-001), last working day 2026-12-10");
        assertThat(result.data().get("note").asText()).contains("Nothing has been recorded yet");
        verify(exits, never()).recordForConfirmation(any());
        ExitRecordRequest request = ExitRecordExecutor.request(proposed.get(0));
        assertThat(request)
                .isEqualTo(new ExitRecordRequest(
                        asha, ExitReason.TERMINATION, LocalDate.of(2026, 11, 10), LAST_DAY, null, null));

        when(exits.recordForConfirmation(request)).thenReturn(exit(ExitStatus.WAITING_HR, null, false));
        JsonNode done = recordExec.execute(hr, proposed.get(0));
        assertThat(done.get("exitId").asText()).isEqualTo(exitId.toString());
        assertThat(done.get("status").asText()).isEqualTo("WAITING_HR");

        when(exits.recordForConfirmation(request)).thenThrow(new ExitConflictException("already open"));
        assertThatThrownBy(() -> recordExec.execute(hr, proposed.get(0)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("already open");
    }

    @Test
    @DisplayName("propose_exit_record refusals: missing notice date, an open exit, a last day before the notice")
    void proposeRecordRefusals() throws Exception {
        when(exits.latestFor(asha)).thenReturn(Optional.empty());
        assertThat(run(
                                record,
                                hr,
                                "{\"employee\":\"Asha Rao\",\"reason\":\"RESIGNATION\",\"lastWorkingDay\":\"2026-12-10\"}")
                        .error())
                .contains("noticeDate is required");
        assertThat(run(
                                record,
                                hr,
                                "{\"employee\":\"Asha Rao\",\"reason\":\"RETIREMENT\",\"lastWorkingDay\":\"2026-11-01\","
                                        + "\"noticeDate\":\"2026-11-10\"}")
                        .error())
                .contains("must not be before the notice date");
        // Death needs no notice date; one given is dropped.
        assertThat(run(
                                record,
                                hr,
                                "{\"employee\":\"Asha Rao\",\"reason\":\"DEATH\",\"lastWorkingDay\":\"2026-12-10\","
                                        + "\"noticeDate\":\"2026-11-10\"}")
                        .ok())
                .isTrue();
        assertThat(ExitRecordExecutor.request(proposed.get(0)).noticeDate()).isNull();

        when(exits.latestFor(asha)).thenReturn(Optional.of(exit(ExitStatus.SUBMITTED, null, false)));
        assertThat(run(record, hr, "{\"employee\":\"Asha Rao\",\"reason\":\"DEATH\",\"lastWorkingDay\":\"2026-12-10\"}")
                        .error())
                .isEqualTo(ExitAiToolProvider.ALREADY);
    }

    @Test
    @DisplayName("propose_resignation: the suggested day when none is named; Confirm resigns; refused when one is open")
    void proposeResignation() throws Exception {
        when(exits.mine()).thenReturn(new MyExitResponse(null, LAST_DAY, 30, true));

        AiToolResult result = run(resign, leaver, "{\"note\":\"Moving city\"}");
        assertThat(result.ok()).as(String.valueOf(result.error())).isTrue();
        Map<String, String> fields = new LinkedHashMap<>();
        result.data()
                .get("fields")
                .forEach(f -> fields.put(f.get("label").asText(), f.get("value").asText()));
        assertThat(fields).containsEntry("Last working day", "2026-12-10").containsEntry("Note", "Moving city");
        verify(exits, never()).resign(any());

        ResignRequest request = ResignationSubmitExecutor.request(proposed.get(0));
        assertThat(request).isEqualTo(new ResignRequest(LAST_DAY, "Moving city"));
        when(exits.resign(request)).thenReturn(exit(ExitStatus.SUBMITTED, null, false));
        assertThat(resignExec.execute(leaver, proposed.get(0)).get("status").asText())
                .isEqualTo("SUBMITTED");

        when(exits.mine()).thenReturn(new MyExitResponse(exit(ExitStatus.SUBMITTED, null, false), null, 30, false));
        assertThat(run(resign, leaver, "{}").error()).isEqualTo(ExitAiToolProvider.ALREADY_OWN);
        when(exits.mine()).thenReturn(new MyExitResponse(null, null, null, false));
        assertThat(run(resign, leaver, "{}").error()).isEqualTo(ExitAiToolProvider.CANNOT_RESIGN);
        when(exits.mine()).thenReturn(new MyExitResponse(null, null, null, true));
        assertThat(run(resign, leaver, "{}").error()).contains("lastWorkingDay is required");
    }

    @Test
    @DisplayName("the executors take ExitStarter only: nothing that could agree, confirm or terminate")
    void executorsAreNarrow() {
        for (Class<?> c : List.of(ExitRecordExecutor.class, ResignationSubmitExecutor.class)) {
            assertThat(c.getDeclaredConstructors()).hasSize(1);
            assertThat(c.getDeclaredConstructors()[0].getParameterTypes()).containsExactly(ExitStarter.class);
        }
        assertThat(ExitReader.class.getDeclaredMethods()).hasSize(2);
        assertThat(ExitStarter.class.getDeclaredMethods()).hasSize(2);
    }
}
