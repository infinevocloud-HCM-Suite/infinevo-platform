package com.infinevo.payroll.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.infinevo.core.ai.AiActionField;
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
import com.infinevo.payroll.payrun.PayRunResponse;
import com.infinevo.payroll.payrun.PayRunService;
import com.infinevo.payroll.payrun.PayRunStatus;
import com.infinevo.payroll.settlement.SettlementConflictException;
import com.infinevo.payroll.settlement.SettlementLineCode;
import com.infinevo.payroll.settlement.SettlementLineKind;
import com.infinevo.payroll.settlement.SettlementLineOrigin;
import com.infinevo.payroll.settlement.SettlementListItem;
import com.infinevo.payroll.settlement.SettlementNotFoundException;
import com.infinevo.payroll.settlement.SettlementReason;
import com.infinevo.payroll.settlement.SettlementRequest;
import com.infinevo.payroll.settlement.SettlementResponse;
import com.infinevo.payroll.settlement.SettlementService;
import com.infinevo.payroll.settlement.SettlementStatus;
import com.infinevo.payroll.settlement.SettlementValidationException;
import com.infinevo.shared.entitlement.PlatformModule;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;

/** W-90 §11: the helper's three settlement tools and the one Confirm step, with the services mocked. */
class SettlementAiToolProviderTest {

    private static final Pattern UUID_TEXT =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private static final LocalDate LAST_DAY = LocalDate.of(2026, 11, 30);

    private final ObjectMapper json = new ObjectMapper();
    private final UUID asha = UUID.randomUUID();
    private final UUID settlementId = UUID.randomUUID();
    private final UUID runId = UUID.randomUUID();
    private final AiToolContext officer = new AiToolContext(UUID.randomUUID(), UUID.randomUUID(), null);
    private final List<JsonNode> proposed = new ArrayList<>();

    private SettlementService settlements;
    private EmployeeQueryService employees;
    private PayRunService payRuns;
    private AiActionProposals proposals;
    private SettlementStartExecutor exec;
    private AiTool status;
    private AiTool own;
    private AiTool start;

    @BeforeEach
    void setUp() {
        settlements = mock(SettlementService.class);
        employees = mock(EmployeeQueryService.class);
        payRuns = mock(PayRunService.class);
        proposals = mock(AiActionProposals.class);
        exec = new SettlementStartExecutor(settlements);
        when(employees.canSearch()).thenReturn(true);
        when(employees.search(eq("Asha"), any(), anyBoolean(), any()))
                .thenReturn(new PageImpl<>(List.of(employee(asha, "E-001", "Asha", "Rao"))));
        when(employees.search(eq("E-001"), any(), anyBoolean(), any()))
                .thenReturn(new PageImpl<>(List.of(employee(asha, "E-001", "Asha", "Rao"))));
        when(employees.search(eq("Nobody"), any(), anyBoolean(), any())).thenReturn(new PageImpl<>(List.of()));
        when(settlements.preview(any())).thenAnswer(inv -> preview(inv.getArgument(0)));
        when(proposals.propose(any(), eq(SettlementStartExecutor.ACTION_CODE), any()))
                .thenAnswer(inv -> {
                    JsonNode payload = inv.getArgument(2);
                    proposed.add(payload);
                    AiActionDescription d = exec.describe(officer, payload);
                    return new AiProposedAction(
                            UUID.randomUUID(),
                            SettlementStartExecutor.ACTION_CODE,
                            d.summary(),
                            d.fields(),
                            AiIntentStatus.PROPOSED,
                            Instant.now());
                });
        List<AiTool> tools = new SettlementAiToolProvider(settlements, employees, payRuns, proposals).tools();
        status = tools.get(0);
        own = tools.get(1);
        start = tools.get(2);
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

    private SettlementResponse.Totals totals(String net, String recover) {
        return new SettlementResponse.Totals(
                new BigDecimal("212000.00"), new BigDecimal("7000.00"), new BigDecimal(net), new BigDecimal(recover));
    }

    private SettlementListItem item(SettlementStatus s, UUID payRun, Instant paidAt, String net, String recover) {
        return new SettlementListItem(
                settlementId,
                new SettlementResponse.Employee(asha, "E-001", "Asha Rao", LocalDate.of(2020, 4, 1)),
                LAST_DAY,
                SettlementReason.RESIGNATION,
                false,
                s,
                totals(net, recover),
                payRun,
                null,
                paidAt,
                Instant.now(),
                null);
    }

    private SettlementResponse response(SettlementRequest r, UUID id, SettlementStatus s, Instant paidAt) {
        List<SettlementResponse.Line> lines = List.of(
                line(SettlementLineCode.LEAVE_ENCASHMENT, SettlementLineKind.EARNING, "Leave encashment", "12000.00"),
                line(SettlementLineCode.GRATUITY, SettlementLineKind.EARNING, "Gratuity", "200000.00"),
                line(SettlementLineCode.FINAL_TDS, SettlementLineKind.DEDUCTION, "Income tax (TDS)", "7000.00"));
        return new SettlementResponse(
                id,
                new SettlementResponse.Employee(r.employeeId(), "E-001", "Asha Rao", LocalDate.of(2020, 4, 1)),
                r.lastWorkingDay(),
                r.noticeGivenOn(),
                r.reason(),
                null,
                Boolean.TRUE.equals(r.salaryHeld()),
                s,
                lines,
                totals("205000.00", "0.00"),
                null,
                List.of("No notice date was given, so no notice line is worked out."),
                null,
                null,
                null,
                null,
                paidAt,
                null,
                null,
                null,
                Instant.now(),
                null,
                null,
                null,
                null,
                null,
                null,
                null);
    }

    private SettlementResponse preview(SettlementRequest r) {
        return response(r, null, SettlementStatus.DRAFT, null);
    }

    private static SettlementResponse.Line line(
            SettlementLineCode code, SettlementLineKind kind, String label, String amount) {
        BigDecimal value = new BigDecimal(amount);
        return new SettlementResponse.Line(
                null,
                code,
                kind,
                SettlementLineOrigin.SYSTEM,
                label,
                null,
                value,
                value,
                BigDecimal.ZERO,
                true,
                true,
                false,
                null,
                null,
                null,
                null,
                null);
    }

    private AiToolResult run(AiTool tool, String input) throws Exception {
        return tool.execute(officer, json.readTree(input));
    }

    // ── names, permissions

    @Test
    @DisplayName("each tool asks for its own action; the own tool needs an employee record; nothing else is offered")
    void toolsAndTheirActions() {
        assertThat(List.of(status.name(), own.name(), start.name()))
                .containsExactly(
                        "payroll.settlement_status", "payroll.my_settlement", "payroll.propose_settlement_start");
        assertThat(status.requiredAction()).isEqualTo("payroll.settlement.read");
        assertThat(own.requiredAction()).isEqualTo("payroll.settlement.read_own");
        assertThat(own.needsEmployee()).isTrue();
        assertThat(start.requiredAction()).isEqualTo("payroll.settlement.manage");
        assertThat(exec.actionCode()).isEqualTo("payroll.settlement.start");
        assertThat(exec.requiredAction()).isEqualTo("payroll.settlement.manage");
        assertThat(exec.requiredModule()).isEqualTo(PlatformModule.PAYROLL);
        assertThat(exec.requiresEmployeeProfile()).isFalse();
        // The how-to rides with the tool description: hold the salary, switch off encashment, undo an approval.
        assertThat(status.description())
                .contains("Start settlement", "Hold the last month's salary", "Leave encashment line off")
                .contains("cancel that pay run");
        assertThat(start.description()).contains("never approves");
    }

    // ── status

    @Test
    @DisplayName("status: a draft says who acts next, the net and the list screen; no id anywhere")
    void statusOfADraft() throws Exception {
        when(settlements.latestForEmployee(asha))
                .thenReturn(Optional.of(item(SettlementStatus.DRAFT, null, null, "205000.00", "0.00")));

        AiToolResult result = run(status, "{\"employee\":\"Asha Rao\"}");

        assertThat(result.ok()).as(String.valueOf(result.error())).isTrue();
        JsonNode d = result.data();
        assertThat(d.get("name").asText()).isEqualTo("Asha Rao");
        assertThat(d.get("employeeNumber").asText()).isEqualTo("E-001");
        assertThat(d.get("status").asText()).isEqualTo("Draft");
        assertThat(d.get("lastWorkingDay").asText()).isEqualTo("2026-11-30");
        assertThat(d.get("netPayable").asText()).isEqualTo("205000.00");
        assertThat(d.has("amountToRecoverFromEmployee")).isFalse();
        assertThat(d.get("whoActsNext").asText()).contains("payroll officer finishes the draft", "finance");
        assertThat(d.get("screenPath").asText()).isEqualTo("/payroll/settlements");
        assertThat(UUID_TEXT.matcher(d.toString()).find()).isFalse();
        verifyNoInteractions(payRuns);
    }

    @Test
    @DisplayName("status: approved follows its pay run; paid gives the date; recoveries above dues show the amount")
    void statusFollowsThePayRun() throws Exception {
        PayRunResponse computed = mock(PayRunResponse.class);
        when(computed.status()).thenReturn(PayRunStatus.COMPUTED);
        when(payRuns.get(runId)).thenReturn(computed);
        when(settlements.latestForEmployee(asha))
                .thenReturn(Optional.of(item(SettlementStatus.APPROVED, runId, null, "0.00", "4500.00")));

        JsonNode approved = run(status, "{\"employee\":\"E-001\"}").data();
        assertThat(approved.get("status").asText()).isEqualTo("Approved");
        assertThat(approved.get("whoActsNext").asText())
                .startsWith("Approved. The payroll officer pays it through its pay run: ")
                .contains("Approve the run");
        assertThat(approved.get("amountToRecoverFromEmployee").asText()).isEqualTo("4500.00");
        assertThat(approved.get("netPayable").asText()).isEqualTo("0.00");
        assertThat(UUID_TEXT.matcher(approved.toString()).find()).isFalse();

        when(settlements.latestForEmployee(asha))
                .thenReturn(Optional.of(item(
                        SettlementStatus.PAID, runId, Instant.parse("2026-12-05T10:00:00Z"), "205000.00", "0.00")));
        JsonNode paid = run(status, "{\"employee\":\"E-001\"}").data();
        assertThat(paid.get("whoActsNext").asText()).startsWith("Paid on 2026-12-05");
    }

    @Test
    @DisplayName("status: no settlement yet says so, with the link to start one and the steps")
    void statusWithNoSettlement() throws Exception {
        when(settlements.latestForEmployee(asha)).thenReturn(Optional.empty());

        JsonNode d = run(status, "{\"employee\":\"Asha Rao\"}").data();

        assertThat(d.get("message").asText()).isEqualTo(SettlementAiToolProvider.NO_SETTLEMENT);
        assertThat(d.get("startPath").asText()).isEqualTo("/payroll/settlements/new");
        assertThat(d.get("screenPath").asText()).isEqualTo("/payroll/settlements");
        assertThat(d.get("howTo").asText()).contains("Start settlement");
    }

    @Test
    @DisplayName("a person is found only with the employee search: no search right, unknown, or several - no lookup")
    void personLookup() throws Exception {
        assertThat(run(status, "{\"employee\":\"Nobody\"}").error()).isEqualTo(SettlementAiToolProvider.NO_EMPLOYEE);

        when(employees.search(eq("asha"), any(), anyBoolean(), any()))
                .thenReturn(new PageImpl<>(List.of(
                        employee(asha, "E-001", "Asha", "Rao"), employee(UUID.randomUUID(), "E-077", "Asha", "Rao"))));
        assertThat(run(status, "{\"employee\":\"asha rao\"}").error())
                .startsWith(SettlementAiToolProvider.MANY)
                .contains("Asha Rao (E-001)", "Asha Rao (E-077)");

        when(employees.canSearch()).thenReturn(false);
        assertThat(run(status, "{\"employee\":\"Asha Rao\"}").error()).isEqualTo(SettlementAiToolProvider.NO_SEARCH);
        assertThat(run(
                                start,
                                "{\"employee\":\"Asha Rao\",\"lastWorkingDay\":\"2026-11-30\",\"reason\":\"RESIGNATION\"}")
                        .error())
                .isEqualTo(SettlementAiToolProvider.NO_SEARCH);
        verify(settlements, never()).latestForEmployee(any());
        verify(proposals, never()).propose(any(), any(), any());

        assertThat(run(status, "{}").ok()).isFalse();
        assertThat(run(status, "{\"employee\":\"Asha Rao\",\"id\":\"x\"}").error())
                .contains("unknown input");
    }

    // ── own

    @Test
    @DisplayName("own: the approved or paid settlement of the caller only; anyone else's, or none, answers 'none'")
    void ownSettlement() throws Exception {
        SettlementRequest r = new SettlementRequest(asha, LAST_DAY, null, SettlementReason.RESIGNATION, null, false);
        when(settlements.ownSettlement())
                .thenReturn(response(r, settlementId, SettlementStatus.PAID, Instant.parse("2026-12-05T10:00:00Z")));
        AiToolContext leaver = new AiToolContext(officer.tenantId(), UUID.randomUUID(), asha);

        JsonNode d = own.execute(leaver, json.readTree("{}")).data();
        assertThat(d.get("status").asText()).isEqualTo("Paid");
        assertThat(d.get("netPayable").asText()).isEqualTo("205000.00");
        assertThat(d.get("whenPaid").asText()).startsWith("Paid on 2026-12-05");
        assertThat(d.get("screenPath").asText()).isEqualTo("/me/settlement");
        assertThat(UUID_TEXT.matcher(d.toString()).find()).isFalse();

        when(settlements.ownSettlement()).thenReturn(response(r, settlementId, SettlementStatus.APPROVED, null));
        assertThat(own.execute(leaver, json.readTree("{}"))
                        .data()
                        .get("whenPaid")
                        .asText())
                .startsWith("Approved, not paid yet");

        // The service answered someone else's: nothing of it is told.
        AiToolContext other = new AiToolContext(officer.tenantId(), UUID.randomUUID(), UUID.randomUUID());
        JsonNode none = own.execute(other, json.readTree("{}")).data();
        assertThat(none.get("message").asText()).isEqualTo(SettlementAiToolProvider.NO_OWN);
        assertThat(none.has("netPayable")).isFalse();

        // A draft, a cancelled one or none: the service's 404.
        when(settlements.ownSettlement()).thenThrow(new SettlementNotFoundException("none"));
        assertThat(own.execute(leaver, json.readTree("{}"))
                        .data()
                        .get("message")
                        .asText())
                .isEqualTo(SettlementAiToolProvider.NO_OWN);
        verifyNoInteractions(employees);
    }

    // ── start behind Confirm

    @Test
    @DisplayName("propose: the card shows the preview - every drafted line and the net - and nothing is started")
    void proposeShowsThePreview() throws Exception {
        when(settlements.latestForEmployee(asha)).thenReturn(Optional.empty());

        AiToolResult result = run(
                start,
                "{\"employee\":\"Asha Rao\",\"lastWorkingDay\":\"2026-11-30\",\"reason\":\"resignation\","
                        + "\"noticeGivenOn\":\"2026-11-01\",\"holdSalary\":true}");

        assertThat(result.ok()).as(String.valueOf(result.error())).isTrue();
        verify(settlements, never()).start(any());
        JsonNode d = result.data();
        assertThat(d.get("status").asText()).isEqualTo("PROPOSED");
        assertThat(d.get("summary").asText())
                .isEqualTo("Start a final settlement for Asha Rao (E-001), last working day 2026-11-30: net payable"
                        + " INR 205000.00");
        assertThat(d.get("note").asText()).contains("Nothing has been started yet");
        Map<String, String> fields = new java.util.LinkedHashMap<>();
        d.get("fields")
                .forEach(f -> fields.put(f.get("label").asText(), f.get("value").asText()));
        assertThat(fields)
                .containsEntry("Employee", "Asha Rao (E-001)")
                .containsEntry("Last working day", "2026-11-30")
                .containsEntry("Reason", "Resignation")
                .containsEntry("Notice given on", "2026-11-01")
                .containsEntry("Last month's salary", SettlementStartExecutor.HELD)
                .containsEntry("Leave encashment", "INR 12000.00")
                .containsEntry("Gratuity", "INR 200000.00")
                .containsEntry("Income tax (TDS) (deduction)", "INR 7000.00")
                .containsEntry("Total earnings", "INR 212000.00")
                .containsEntry("Total deductions", "INR 7000.00")
                .containsEntry("Net payable", "INR 205000.00")
                .containsKey("What happens");
        assertThat(UUID_TEXT.matcher(d.toString()).find()).isFalse();

        // The stored payload is the screen's request and nothing more.
        assertThat(SettlementStartExecutor.request(proposed.get(0)))
                .isEqualTo(new SettlementRequest(
                        asha, LAST_DAY, LocalDate.of(2026, 11, 1), SettlementReason.RESIGNATION, null, true));
    }

    @Test
    @DisplayName("propose is refused with a reason: a live settlement, a preview the service refuses, missing input")
    void proposeRefusals() throws Exception {
        String input = "{\"employee\":\"Asha Rao\",\"lastWorkingDay\":\"2026-11-30\",\"reason\":\"RESIGNATION\"}";
        when(settlements.latestForEmployee(asha))
                .thenReturn(Optional.of(item(SettlementStatus.DRAFT, null, null, "1.00", "0.00")));
        assertThat(run(start, input).error()).isEqualTo(SettlementAiToolProvider.ALREADY);

        // A cancelled one does not stand in the way.
        when(settlements.latestForEmployee(asha))
                .thenReturn(Optional.of(item(SettlementStatus.CANCELLED, null, null, "1.00", "0.00")));
        assertThat(run(start, input).ok()).isTrue();

        when(settlements.latestForEmployee(asha)).thenReturn(Optional.empty());
        org.mockito.Mockito.doThrow(new SettlementValidationException(
                        "Invalid settlement request",
                        Map.of("lastWorkingDay", "must be on or after the joining date (2020-04-01)")))
                .when(settlements)
                .preview(any());
        assertThat(run(start, input).error())
                .isEqualTo("lastWorkingDay must be on or after the joining date (2020-04-01)");

        assertThat(run(start, "{\"employee\":\"Asha Rao\",\"reason\":\"RESIGNATION\"}")
                        .error())
                .contains("lastWorkingDay is required");
        assertThat(run(start, "{\"employee\":\"Asha Rao\",\"lastWorkingDay\":\"2026-11-30\"}")
                        .error())
                .contains("reason is required");
        assertThat(run(
                                start,
                                "{\"employee\":\"Asha Rao\",\"lastWorkingDay\":\"30/11/2026\",\"reason\":\"RESIGNATION\"}")
                        .error())
                .contains("YYYY-MM-DD");
        assertThat(run(start, input.replace("}", ",\"holdSalary\":\"yes\"}")).error())
                .contains("holdSalary must be true or false");
        // Chat never sets a status, an approver or the notice days.
        assertThat(run(start, input.replace("}", ",\"status\":\"APPROVED\"}")).error())
                .contains("unknown input");
        assertThat(run(start, input.replace("}", ",\"requiredNoticeDays\":0}")).error())
                .contains("unknown input");
        verify(settlements, never()).start(any());
    }

    @Test
    @DisplayName("W-103.4: with a confirmed exit, the proposal takes the last day, reason and notice date from it when"
            + " the user names none; a named value wins")
    void proposeFillsFromTheExit() throws Exception {
        when(settlements.latestForEmployee(asha)).thenReturn(Optional.empty());
        when(settlements.exitOf(asha))
                .thenReturn(Optional.of(new com.infinevo.core.exit.ExitSummary(
                        UUID.randomUUID(),
                        com.infinevo.core.exit.ExitReason.RETIREMENT,
                        LocalDate.of(2026, 10, 1),
                        LAST_DAY,
                        60,
                        0,
                        LocalDate.of(2026, 10, 2))));

        AiToolResult filled = run(start, "{\"employee\":\"Asha Rao\"}");
        assertThat(filled.ok()).as(String.valueOf(filled.error())).isTrue();
        assertThat(SettlementStartExecutor.request(proposed.get(proposed.size() - 1)))
                .isEqualTo(new SettlementRequest(
                        asha, LAST_DAY, LocalDate.of(2026, 10, 1), SettlementReason.RETIREMENT, null, false));

        AiToolResult named = run(start, "{\"employee\":\"Asha Rao\",\"reason\":\"DEATH\"}");
        assertThat(named.ok()).as(String.valueOf(named.error())).isTrue();
        assertThat(SettlementStartExecutor.request(proposed.get(proposed.size() - 1)))
                .isEqualTo(new SettlementRequest(asha, LAST_DAY, null, SettlementReason.DEATH, null, false));
        verify(settlements, never()).start(any());
    }

    @Test
    @DisplayName("Confirm calls start with the stored request and answers the settlement; a refusal is its reason")
    void confirmStarts() throws Exception {
        SettlementRequest r = new SettlementRequest(asha, LAST_DAY, null, SettlementReason.TERMINATION, null, false);
        JsonNode payload = SettlementStartExecutor.payload(r);
        when(settlements.start(r)).thenReturn(response(r, settlementId, SettlementStatus.DRAFT, null));

        JsonNode result = exec.execute(officer, payload);

        ArgumentCaptor<SettlementRequest> sent = ArgumentCaptor.forClass(SettlementRequest.class);
        verify(settlements).start(sent.capture());
        assertThat(sent.getValue()).isEqualTo(r);
        assertThat(result.get("settlementId").asText()).isEqualTo(settlementId.toString());
        assertThat(result.get("status").asText()).isEqualTo("DRAFT");

        when(settlements.start(r))
                .thenThrow(new SettlementConflictException(
                        "A settlement already exists for this employee. Cancel it before starting a new one."));
        assertThatThrownBy(() -> exec.execute(officer, payload))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already exists");
    }

    @Test
    @DisplayName("the card of a payload that can no longer be previewed says why, and still shows what was asked")
    void cardWhenThePreviewFails() {
        SettlementRequest r = new SettlementRequest(asha, LAST_DAY, null, SettlementReason.DEATH, null, false);
        org.mockito.Mockito.doThrow(new SettlementValidationException(
                        "The employee has no joining date", Map.of("employeeId", "set the date of joining")))
                .when(settlements)
                .preview(any());

        AiActionDescription d = exec.describe(officer, SettlementStartExecutor.payload(r));

        assertThat(d.summary()).isEqualTo("Start a final settlement");
        assertThat(d.fields())
                .contains(
                        new AiActionField("Last working day", "2026-11-30"),
                        new AiActionField("Reason", "Death"),
                        new AiActionField("Preview", "Could not be worked out: employeeId set the date of joining"));
    }
}
