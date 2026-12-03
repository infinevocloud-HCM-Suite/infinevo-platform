package com.infinevo.payroll.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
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
import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.core.employee.EmployeeSummaryResponse;
import com.infinevo.core.employee.EmploymentStatus;
import com.infinevo.core.letter.LetterFormat;
import com.infinevo.core.letter.LetterIssueExecutor;
import com.infinevo.core.letter.LetterIssueResponse;
import com.infinevo.core.letter.LetterIssueService;
import com.infinevo.core.letter.LetterSendExecutor;
import com.infinevo.core.letter.LetterTemplateResponse;
import com.infinevo.core.letter.LetterTemplateService;
import com.infinevo.core.letter.LetterType;
import com.infinevo.payroll.component.CalculationType;
import com.infinevo.payroll.salary.BonusPayoutService;
import com.infinevo.payroll.salary.EmployeeSalaryService;
import com.infinevo.payroll.salary.PayoutMonth;
import com.infinevo.payroll.salary.SalaryComponentItemResponse;
import com.infinevo.payroll.salary.SalaryConflictException;
import com.infinevo.payroll.salary.SalaryVersionResponse;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;

/** W-124.5: the helper's salary revision, variable pay and letter tools and the bonus month Confirm step. */
class SalaryAiToolProviderTest {

    private static final Pattern UUID_TEXT =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    private final ObjectMapper json = new ObjectMapper();
    private final UUID asha = UUID.randomUUID();
    private final UUID bonusId = UUID.randomUUID();
    private final UUID basicId = UUID.randomUUID();
    private final UUID oldVersion = UUID.randomUUID();
    private final UUID newVersion = UUID.randomUUID();
    private final AiToolContext hr = new AiToolContext(UUID.randomUUID(), UUID.randomUUID(), null);
    private final List<String> codes = new ArrayList<>();
    private final List<JsonNode> payloads = new ArrayList<>();

    private EmployeeSalaryService salaries;
    private BonusPayoutService bonuses;
    private EmployeeQueryService employees;
    private EmployeeService employeeService;
    private LetterTemplateService templates;
    private LetterIssueService letters;
    private AiActionProposals proposals;
    private com.infinevo.shared.authz.PermissionService permissions;
    private BonusPayoutSetExecutor bonusExec;
    private AiTool explain;
    private AiTool variable;
    private AiTool bonusChange;
    private AiTool letter;
    private AiTool letterEmail;

    @BeforeEach
    void setUp() {
        salaries = mock(EmployeeSalaryService.class);
        bonuses = mock(BonusPayoutService.class);
        employees = mock(EmployeeQueryService.class);
        employeeService = mock(EmployeeService.class);
        templates = mock(LetterTemplateService.class);
        letters = mock(LetterIssueService.class);
        proposals = mock(AiActionProposals.class);
        permissions = mock(com.infinevo.shared.authz.PermissionService.class);
        when(permissions.holds("payroll.salary.read")).thenReturn(true);
        bonusExec = new BonusPayoutSetExecutor(bonuses, employeeService);

        when(employees.canSearch()).thenReturn(true);
        when(employees.search(eq("E-001"), any(), anyBoolean(), any())).thenReturn(new PageImpl<>(List.of(employee())));
        when(employeeService.get(asha)).thenReturn(employeeResponse());
        when(salaries.listVersions(asha))
                .thenReturn(List.of(
                        version(newVersion, LocalDate.of(2026, 10, 1), "650000", "325000", "50000", false),
                        version(UUID.randomUUID(), LocalDate.of(2026, 7, 1), "700000", "350000", "0", true),
                        version(oldVersion, LocalDate.of(2025, 4, 1), "580000", "290000", null, false)));
        when(bonuses.year(eq(asha), anyInt())).thenReturn(yearView());
        when(proposals.propose(any(), any(), any())).thenAnswer(inv -> {
            String code = inv.getArgument(1);
            JsonNode payload = inv.getArgument(2);
            codes.add(code);
            payloads.add(payload);
            AiActionDescription d = code.equals(BonusPayoutSetExecutor.ACTION_CODE)
                    ? bonusExec.describe(hr, payload)
                    : new AiActionDescription("card for " + code, List.of());
            return new AiProposedAction(
                    UUID.randomUUID(), code, d.summary(), d.fields(), AiIntentStatus.PROPOSED, Instant.now());
        });

        List<AiTool> tools = new SalaryAiToolProvider(
                        salaries, bonuses, employees, templates, letters, proposals, permissions)
                .tools();
        explain = tools.get(0);
        variable = tools.get(1);
        bonusChange = tools.get(2);
        letter = tools.get(3);
        letterEmail = tools.get(4);
    }

    // ── fixtures

    private EmployeeSummaryResponse employee() {
        return new EmployeeSummaryResponse(
                asha,
                "E-001",
                "Asha",
                null,
                "Rao",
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

    private EmployeeResponse employeeResponse() {
        return new EmployeeResponse(
                asha,
                hr.tenantId(),
                "E-001",
                "Asha",
                null,
                "Rao",
                "FEMALE",
                LocalDate.of(2020, 4, 1),
                null,
                null,
                "asha@example.com",
                null,
                false,
                null,
                null,
                null,
                null,
                Instant.now(),
                Instant.now());
    }

    private SalaryComponentItemResponse item(UUID id, String name, String annual, List<PayoutMonth> payouts) {
        BigDecimal a = new BigDecimal(annual);
        return new SalaryComponentItemResponse(
                UUID.randomUUID(),
                id,
                name.toUpperCase(),
                name,
                CalculationType.FLAT,
                a,
                null,
                a.divide(BigDecimal.valueOf(12), 4, java.math.RoundingMode.HALF_UP),
                a,
                true,
                true,
                payouts.isEmpty() ? "MONTHLY" : "HALF_YEARLY",
                null,
                false,
                null,
                null,
                payouts,
                payouts.isEmpty() ? null : new BigDecimal("80000"));
    }

    private SalaryVersionResponse version(
            UUID id, LocalDate from, String ctc, String basic, String bonus, boolean cancelled) {
        List<SalaryComponentItemResponse> earnings = new ArrayList<>();
        earnings.add(item(basicId, "Basic", basic, List.of()));
        if (bonus != null) {
            earnings.add(item(
                    bonusId,
                    "Bonus",
                    bonus,
                    List.of(new PayoutMonth(1, new BigDecimal("25000")), new PayoutMonth(7, new BigDecimal("25000")))));
        }
        BigDecimal annual = new BigDecimal(ctc);
        return new SalaryVersionResponse(
                id,
                asha,
                from,
                annual,
                annual.divide(BigDecimal.valueOf(12), 4, java.math.RoundingMode.HALF_UP),
                cancelled,
                null,
                null,
                null,
                earnings,
                List.of(),
                List.of(),
                List.of());
    }

    private BonusPayoutService.YearView yearView() {
        List<BonusPayoutService.Month> months = List.of(
                new BonusPayoutService.Month(
                        "2026-07",
                        7,
                        oldVersion,
                        new BigDecimal("25000"),
                        new BigDecimal("25000"),
                        false,
                        new BigDecimal("25000"),
                        BonusPayoutService.Status.PAID,
                        false),
                new BonusPayoutService.Month(
                        "2027-01",
                        1,
                        newVersion,
                        new BigDecimal("25000"),
                        new BigDecimal("25000"),
                        false,
                        null,
                        BonusPayoutService.Status.UPCOMING,
                        true));
        return new BonusPayoutService.YearView(
                2026,
                "2026-27",
                List.of(new BonusPayoutService.Line(
                        bonusId,
                        "BONUS",
                        "Bonus",
                        new BigDecimal("50000"),
                        new BigDecimal("80000"),
                        true,
                        new BigDecimal("50000"),
                        new BigDecimal("50000"),
                        new BigDecimal("25000"),
                        months)));
    }

    private LetterTemplateResponse template(String name, boolean isDefault) {
        return new LetterTemplateResponse(
                UUID.randomUUID(),
                LetterType.SALARY_REVISION,
                "Salary revision letter",
                name,
                LetterFormat.EDITOR,
                "<p>x</p>",
                null,
                null,
                null,
                40,
                25,
                null,
                null,
                isDefault,
                false,
                false,
                null,
                List.of(),
                List.of(),
                Instant.now(),
                "hr");
    }

    private JsonNode run(AiTool tool, String input) throws Exception {
        AiToolResult result = tool.execute(hr, json.readTree(input));
        return json.valueToTree(result);
    }

    private static void noIds(JsonNode out) {
        assertThat(UUID_TEXT.matcher(out.toString()).find()).as(out.toString()).isFalse();
    }

    // ── tests

    @Test
    @DisplayName("explain: the latest live version against the one before it, skipping a cancelled version")
    void explainsTheRevision() throws Exception {
        JsonNode out = run(explain, "{\"employee\":\"E-001\"}");
        JsonNode data = out.path("data");

        assertThat(data.path("employee").asText()).isEqualTo("Asha Rao (E-001)");
        assertThat(data.path("effectiveFrom").asText()).isEqualTo("2026-10-01");
        assertThat(data.path("previousEffectiveFrom").asText()).isEqualTo("2025-04-01");
        assertThat(data.path("annualCtcChange").asText()).isEqualTo("70000.00");
        assertThat(data.path("annualCtcChangePercent").asText()).isEqualTo("12.07");
        assertThat(data.path("components").toString())
                .contains("\"component\":\"Basic\"", "up by 35000.00", "\"component\":\"Bonus\"", "added");
        assertThat(data.path("variablePay").get(0).path("paidIn").asText())
                .isEqualTo("January 25000.00, July 25000.00");
        assertThat(data.path("variablePay").get(0).path("upTo").asText()).startsWith("80000.00");
        noIds(data);
    }

    @Test
    @DisplayName("variable pay: each month with its status and whether it can still change")
    void variablePayStatus() throws Exception {
        JsonNode data = run(variable, "{\"employee\":\"E-001\",\"financialYear\":\"2026-27\"}")
                .path("data");

        verify(bonuses).year(asha, 2026);
        JsonNode months = data.path("lines").get(0).path("months");
        assertThat(months.get(0).path("month").asText()).isEqualTo("July 2026");
        assertThat(months.get(0).path("status").asText()).isEqualTo("Paid");
        assertThat(months.get(0).path("canChange").asBoolean()).isFalse();
        assertThat(months.get(1).path("status").asText()).isEqualTo("To be paid");
        assertThat(data.path("lines").get(0).path("paidThisYear").asText()).isEqualTo("25000.00");
        noIds(data);
    }

    @Test
    @DisplayName("a wrong financial year is refused before any read")
    void badFinancialYear() throws Exception {
        JsonNode out = run(variable, "{\"employee\":\"E-001\",\"financialYear\":\"2026-28\"}");
        assertThat(out.path("error").asText()).contains("not a financial year");
    }

    @Test
    @DisplayName("bonus change: an upcoming month is proposed with its amount; the card shows planned and new")
    void proposesBonusMonthChange() throws Exception {
        JsonNode data = run(bonusChange, "{\"employee\":\"E-001\",\"month\":\"2027-01\",\"amount\":\"30,000\"}")
                .path("data");

        assertThat(codes).containsExactly(BonusPayoutSetExecutor.ACTION_CODE);
        JsonNode payload = payloads.get(0);
        assertThat(payload.path("componentId").asText()).isEqualTo(bonusId.toString());
        assertThat(payload.path("period").asText()).isEqualTo("2027-01");
        assertThat(payload.path("amount").asText()).isEqualTo("30000");
        assertThat(data.path("summary").asText())
                .isEqualTo("Pay INR 30000.00 Bonus in January 2027 for Asha Rao (E-001)");
        assertThat(data.path("fields").toString()).contains("Planned", "INR 25000.00", "Only this month changes");
        assertThat(data.path("note").asText()).contains("Confirm");
        noIds(data);
    }

    @Test
    @DisplayName("bonus change: a paid month is refused and nothing is proposed")
    void paidMonthRefused() throws Exception {
        JsonNode out = run(bonusChange, "{\"employee\":\"E-001\",\"month\":\"2026-07\",\"amount\":\"30000\"}");

        assertThat(out.path("error").asText())
                .isEqualTo("Bonus for July 2026 is already paid. A paid month cannot be" + " changed.");
        verify(proposals, never()).propose(any(), any(), any());
    }

    @Test
    @DisplayName("bonus change: a month the line does not pay in names the months it does")
    void monthNotPaid() throws Exception {
        JsonNode out = run(bonusChange, "{\"employee\":\"E-001\",\"month\":\"2027-03\",\"amount\":\"30000\"}");
        assertThat(out.path("error").asText())
                .isEqualTo("Bonus is not paid in March 2027. It is paid in July 2026," + " January 2027.");
    }

    @Test
    @DisplayName("bonus change: back to plan with nothing changed is refused; a negative amount is refused")
    void nothingToUndoAndNegative() throws Exception {
        assertThat(run(bonusChange, "{\"employee\":\"E-001\",\"month\":\"2027-01\",\"backToPlan\":true}")
                        .path("error")
                        .asText())
                .contains("Nothing to undo");
        assertThat(run(bonusChange, "{\"employee\":\"E-001\",\"month\":\"2027-01\",\"amount\":\"-5\"}")
                        .path("error")
                        .asText())
                .contains("not negative");
        verify(proposals, never()).propose(any(), any(), any());
    }

    @Test
    @DisplayName("Confirm: the service's refusal becomes the reason shown to the user")
    void executorRefusal() {
        when(bonuses.setPayAmount(any(), any(), any(), any()))
                .thenThrow(new SalaryConflictException("The 2027-01 pay run is already approved or paid"));
        JsonNode payload =
                BonusPayoutSetExecutor.payload(asha, bonusId, java.time.YearMonth.of(2027, 1), new BigDecimal("1"));

        assertThatThrownBy(() -> bonusExec.execute(hr, payload))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already approved or paid");
    }

    @Test
    @DisplayName("Confirm: sets the one month and answers the employee for the link")
    void executorSets() {
        JsonNode payload =
                BonusPayoutSetExecutor.payload(asha, bonusId, java.time.YearMonth.of(2027, 1), new BigDecimal("30000"));

        JsonNode result = bonusExec.execute(hr, payload);

        verify(bonuses).setPayAmount(asha, bonusId, "2027-01", new BigDecimal("30000"));
        assertThat(result.path("employeeId").asText()).isEqualTo(asha.toString());
    }

    @Test
    @DisplayName("letter: no template is told; with a default the latest version's letter is proposed")
    void proposesLetter() throws Exception {
        when(templates.list(LetterType.SALARY_REVISION, false)).thenReturn(List.of());
        assertThat(run(letter, "{\"employee\":\"E-001\"}").path("error").asText())
                .isEqualTo(SalaryAiToolProvider.NO_TEMPLATE);

        when(templates.list(LetterType.SALARY_REVISION, false)).thenReturn(List.of(template("Standard", true)));
        JsonNode data = run(letter, "{\"employee\":\"E-001\",\"signatoryName\":\"Priya Nair\"}")
                .path("data");

        assertThat(codes).containsExactly(LetterIssueExecutor.ACTION_CODE);
        assertThat(payloads.get(0).path("subjectId").asText()).isEqualTo(newVersion.toString());
        assertThat(payloads.get(0).has("templateId")).isFalse();
        assertThat(payloads.get(0).path("signatoryName").asText()).isEqualTo("Priya Nair");
        assertThat(data.path("note").asText()).contains("Confirm");
    }

    @Test
    @DisplayName("letter: an unknown template name lists the templates there are")
    void unknownTemplate() throws Exception {
        when(templates.list(LetterType.SALARY_REVISION, false))
                .thenReturn(List.of(template("Standard", true), template("Short", false)));
        assertThat(run(letter, "{\"employee\":\"E-001\",\"template\":\"Long\"}")
                        .path("error")
                        .asText())
                .isEqualTo("No salary revision template called Long. There are: Standard, Short.");
    }

    @Test
    @DisplayName("letter email: none issued is told; else the newest letter of the version is proposed")
    void proposesLetterEmail() throws Exception {
        when(letters.list(LetterType.SALARY_REVISION, newVersion)).thenReturn(List.of());
        assertThat(run(letterEmail, "{\"employee\":\"E-001\"}").path("error").asText())
                .isEqualTo(SalaryAiToolProvider.NO_LETTER);

        UUID newest = UUID.randomUUID();
        when(letters.list(LetterType.SALARY_REVISION, newVersion))
                .thenReturn(List.of(issue(newest), issue(UUID.randomUUID())));
        run(letterEmail, "{\"employee\":\"E-001\",\"effectiveFrom\":\"2026-10-01\"}");

        assertThat(codes).containsExactly(LetterSendExecutor.ACTION_CODE);
        assertThat(payloads.get(0).path("letterIssueId").asText()).isEqualTo(newest.toString());
    }

    @Test
    @DisplayName("letter tools: HR without salary read is told so, and no salary version is read")
    void letterNeedsSalaryRead() throws Exception {
        when(permissions.holds("payroll.salary.read")).thenReturn(false);

        assertThat(run(letter, "{\"employee\":\"E-001\",\"effectiveFrom\":\"2026-01-01\"}")
                        .path("error")
                        .asText())
                .isEqualTo(SalaryAiToolProvider.NO_SALARY_READ);
        assertThat(run(letterEmail, "{\"employee\":\"E-001\"}").path("error").asText())
                .isEqualTo(SalaryAiToolProvider.NO_SALARY_READ);
        verify(salaries, never()).listVersions(any());
        verify(proposals, never()).propose(any(), any(), any());
    }

    @Test
    @DisplayName("a start date with no version lists the dates there are")
    void noVersionOnDate() throws Exception {
        assertThat(run(explain, "{\"employee\":\"E-001\",\"effectiveFrom\":\"2026-07-01\"}")
                        .path("error")
                        .asText())
                .isEqualTo("This employee has no salary version from 2026-07-01. Its versions start on 2026-10-01,"
                        + " 2025-04-01.");
    }

    @Test
    @DisplayName("a caller who cannot search employees is told so, and nothing is read")
    void noSearch() throws Exception {
        when(employees.canSearch()).thenReturn(false);
        assertThat(run(explain, "{\"employee\":\"E-001\"}").path("error").asText())
                .contains("cannot search");
        verify(salaries, never()).listVersions(any());
    }

    private LetterIssueResponse issue(UUID id) {
        return new LetterIssueResponse(
                id,
                UUID.randomUUID(),
                "Standard",
                LetterType.SALARY_REVISION,
                newVersion,
                asha,
                UUID.randomUUID(),
                "Salary revision.pdf",
                null,
                null,
                Instant.now(),
                "hr",
                null,
                null);
    }
}
