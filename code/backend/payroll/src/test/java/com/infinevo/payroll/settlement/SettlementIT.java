package com.infinevo.payroll.settlement;

import static com.infinevo.payroll.PayrollTestSchema.TENANT_A;
import static com.infinevo.payroll.PayrollTestSchema.TENANT_B;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.core.leave.LeaveBalanceResponse;
import com.infinevo.core.payinput.PayInputKind;
import com.infinevo.core.payinput.PayInputResponse;
import com.infinevo.core.payinput.PayInputService;
import com.infinevo.payroll.PayrollTestApp;
import com.infinevo.payroll.PayrollTestSchema;
import com.infinevo.payroll.gratuity.GratuityEstimateRequest;
import com.infinevo.payroll.gratuity.GratuityReason;
import com.infinevo.payroll.gratuity.GratuityService;
import com.infinevo.payroll.gratuity.GratuitySettlementCreateRequest;
import com.infinevo.payroll.gratuity.GratuitySettlementStatus;
import com.infinevo.payroll.payrun.EmployeePayRunLineResponse;
import com.infinevo.payroll.payrun.EmployeePayRunResponse;
import com.infinevo.payroll.payrun.IllegalPayRunTransitionException;
import com.infinevo.payroll.payrun.InProcessPayRunWorker;
import com.infinevo.payroll.payrun.InclusionStatus;
import com.infinevo.payroll.payrun.PayRunResponse;
import com.infinevo.payroll.payrun.PayRunService;
import com.infinevo.payroll.payrun.PayRunStatus;
import com.infinevo.payroll.payrun.PayRunTestSchema;
import com.infinevo.payroll.payrun.PayRunType;
import com.infinevo.payroll.payrun.SalaryHold;
import com.infinevo.payroll.payrun.SkipReason;
import com.infinevo.payroll.schedule.PayDayRule;
import com.infinevo.payroll.schedule.PayScheduleRequest;
import com.infinevo.payroll.schedule.PayScheduleService;
import com.infinevo.payroll.statutory.settings.StatutorySettingsService;
import com.infinevo.payroll.statutory.settings.TdsSettingRequest;
import com.infinevo.payroll.taxcalc.TaxRegime;
import com.infinevo.payroll.taxdeclaration.TaxDeclarationTestSchema;
import com.infinevo.payroll.tds.EmployeeTdsService;
import com.infinevo.payroll.tds.TdsFigures;
import com.infinevo.shared.tenant.TenantContext;
import com.infinevo.shared.test.AbstractIntegrationTest;
import com.infinevo.shared.test.EnabledIfDockerAvailable;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * W-90.3 - the full and final settlement against the real database: drafting, the choices HR makes,
 * approval into a {@code FINAL_SETTLEMENT} pay run, and what paying or cancelling that run does.
 *
 * <p>The leaver joined on 1 April 2018, earns Basic 30,000 + HRA 15,000 + Special 15,000 from 1 April
 * 2025, has 12 days of encashable leave and a 60-day notice period, resigned on 22 July 2025 and leaves
 * on 20 August 2025. Leave balances and the notice period come from the stand-ins in
 * {@link PayrollTestApp}: the leave tables and the employment section are not in this test database.
 * The company TDS switch is off except where a test turns it on.
 */
@SpringBootTest(classes = PayrollTestApp.class)
@EnabledIfDockerAvailable
class SettlementIT extends AbstractIntegrationTest {

    private static final String BASE = "/api/v1/payroll/settlements";
    private static final LocalDate JOINED = LocalDate.of(2018, 4, 1);
    private static final LocalDate NOTICE_GIVEN = LocalDate.of(2025, 7, 22);
    private static final LocalDate LAST_DAY = LocalDate.of(2025, 8, 20);
    private static final YearMonth AUGUST = YearMonth.of(2025, 8);

    @Autowired
    private SettlementService settlementService;

    @Autowired
    private GratuityService gratuityService;

    @Autowired
    private com.infinevo.core.leave.LeaveConsumptionService leaveConsumptionService;

    @Autowired
    private PayRunService payRunService;

    @Autowired
    private PayInputService payInputService;

    @Autowired
    private InProcessPayRunWorker worker;

    @Autowired
    private PayScheduleService scheduleService;

    @Autowired
    private StatutorySettingsService statutorySettingsService;

    @Autowired
    private FnfSettingService fnfSettingService;

    @Autowired
    private EmployeeService employeeService;

    @Autowired
    private List<SalaryHold> salaryHolds;

    @Autowired
    private EmployeeTdsService tdsService;

    private final ObjectMapper mapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private MockMvc mvc;
    private UUID basic;
    private UUID hra;
    private UUID special;

    @BeforeAll
    static void applySchema() throws Exception {
        TaxDeclarationTestSchema.apply();
        PayRunTestSchema.apply();
    }

    @AfterAll
    static void cleanUp() throws SQLException {
        PayRunTestSchema.clean();
    }

    @BeforeEach
    void setUp() throws SQLException {
        TenantContext.clear();
        PayrollTestApp.CURRENT_EMPLOYEE.remove();
        PayRunTestSchema.clean();
        TenantContext.set(TENANT_A);
        scheduleService.upsert(new PayScheduleRequest(
                List.of(1, 2, 3, 4, 5), PayDayRule.LAST_DAY_OF_PERIOD, null, 25, LocalDate.of(2025, 4, 1)));
        statutorySettingsService.saveTds(new TdsSettingRequest(false));
        basic = PayRunTestSchema.insertEarningComponent(TENANT_A, "BASIC", "Basic", false, true, false);
        hra = PayRunTestSchema.insertEarningComponent(TENANT_A, "HRA", "House rent allowance", false, true, false);
        special = PayRunTestSchema.insertEarningComponent(TENANT_A, "SPECIAL", "Special allowance", false, true, false);
        mvc = MockMvcBuilders.standaloneSetup(new SettlementController(settlementService))
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper))
                .build();
    }

    @AfterEach
    void tearDown() {
        PayrollTestApp.CURRENT_EMPLOYEE.remove();
        TenantContext.clear();
    }

    @Test
    @DisplayName("Preview saves nothing; start drafts the lines; HR switches a line off, changes an amount, adds and"
            + " deletes lines; recalculate keeps those choices; approve makes the pay run with one input per part;"
            + " paying the run makes the settlement and the gratuity record PAID")
    void startEditApprovePay() throws Exception {
        UUID leaver = seedLeaver("FNF-01");
        BigDecimal gratuity = gratuityService
                .estimateGratuity(new GratuityEstimateRequest(leaver, LAST_DAY, GratuityReason.RESIGNATION))
                .grossGratuityPayable();
        assertThat(gratuity).isPositive();

        // Preview: the drafted lines and nothing in the database.
        mvc.perform(post(BASE + "/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(request(leaver, false))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").doesNotExist())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.lines.length()").value(3))
                .andExpect(jsonPath("$.tenantId").doesNotExist());
        assertThat(count("SELECT count(*) FROM payroll.fnf_settlement")).isZero();
        assertThat(count("SELECT count(*) FROM payroll.fnf_settlement_line")).isZero();

        // Start.
        String created = mvc.perform(
                        post(BASE).contentType(MediaType.APPLICATION_JSON).content(body(request(leaver, false))))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.employee.number").value("FNF-01"))
                .andExpect(jsonPath("$.employee.name").value("First Last"))
                // The company heads the statement, read from core.tenant as the payslip reads it.
                .andExpect(jsonPath("$.company.name").isNotEmpty())
                // The leave type id rides with its days in the workings.
                .andExpect(jsonPath("$.lines[0].workings.leaveTypes[0].leaveTypeId")
                        .isNotEmpty())
                .andExpect(jsonPath("$.taxNote").value("TDS is switched off for this company"))
                // The workings come back as JSON, not as text.
                .andExpect(jsonPath("$.lines[0].workings.dayRate").value(1000.0))
                .andExpect(jsonPath("$.lines[0].workings.days").value(12.0))
                .andReturn()
                .getResponse()
                .getContentAsString();
        UUID id = UUID.fromString(mapper.readTree(created).get("id").asText());

        SettlementResponse drafted = settlementService.get(id);
        assertThat(drafted.lines())
                .extracting(
                        SettlementResponse.Line::code,
                        SettlementResponse.Line::kind,
                        SettlementResponse.Line::origin,
                        SettlementResponse.Line::label,
                        SettlementResponse.Line::included)
                .containsExactly(
                        tuple(
                                SettlementLineCode.LEAVE_ENCASHMENT,
                                SettlementLineKind.EARNING,
                                SettlementLineOrigin.SYSTEM,
                                "Leave encashment",
                                true),
                        tuple(
                                SettlementLineCode.GRATUITY,
                                SettlementLineKind.EARNING,
                                SettlementLineOrigin.SYSTEM,
                                "Gratuity",
                                true),
                        tuple(
                                SettlementLineCode.NOTICE_RECOVERY,
                                SettlementLineKind.DEDUCTION,
                                SettlementLineOrigin.SYSTEM,
                                "Notice recovery",
                                true));
        SettlementResponse.Line leave = line(drafted, SettlementLineCode.LEAVE_ENCASHMENT);
        SettlementResponse.Line gratuityLine = line(drafted, SettlementLineCode.GRATUITY);
        SettlementResponse.Line notice = line(drafted, SettlementLineCode.NOTICE_RECOVERY);
        // 12 days at 30,000 / 30; salary began in April 2025, so the ten-month average has five months.
        assertThat(leave.amount()).isEqualByComparingTo("12000.00");
        assertThat(leave.taxExemptAmount()).isEqualByComparingTo("12000.00");
        assertThat(leave.workings().get("averageMonthlySalary").decimalValue()).isEqualByComparingTo("30000.00");
        assertThat(gratuityLine.amount()).isEqualByComparingTo(gratuity);
        assertThat(gratuityLine.taxExemptAmount()).isEqualByComparingTo(gratuity);
        // 30 of 60 notice days served: 30 days at 60,000 / 30.
        assertThat(notice.amount()).isEqualByComparingTo("60000.00");
        assertThat(notice.workings().get("shortfallDays").asInt()).isEqualTo(30);
        assertThat(drafted.totals().totalEarnings()).isEqualByComparingTo(gratuity.add(new BigDecimal("12000")));
        assertThat(drafted.totals().totalDeductions()).isEqualByComparingTo("60000.00");
        assertThat(drafted.totals().netPayable()).isEqualByComparingTo(gratuity.subtract(new BigDecimal("48000")));
        assertThat(drafted.totals().recoverableFromEmployee()).isEqualByComparingTo("0");
        assertThat(drafted.createdBy()).isNotNull();

        // The leaver sees nothing while it is a draft.
        PayrollTestApp.CURRENT_EMPLOYEE.set(employeeService.get(leaver));
        mvc.perform(get("/api/v1/me/settlement")).andExpect(status().isNotFound());

        // Switching a line off needs a reason.
        mvc.perform(put(BASE + "/" + id + "/lines/" + notice.id())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"included\":false}"))
                .andExpect(status().isBadRequest());
        mvc.perform(put(BASE + "/" + id + "/lines/" + notice.id())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"included\":false,\"reason\":\"Notice waived by the director\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totals.totalDeductions").value(0.0));
        // A changed amount needs one too; the tax-free part cannot be more than the amount.
        mvc.perform(put(BASE + "/" + id + "/lines/" + leave.id())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":10000}"))
                .andExpect(status().isBadRequest());
        mvc.perform(put(BASE + "/" + id + "/lines/" + leave.id())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":-1,\"reason\":\"x\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(put(BASE + "/" + id + "/lines/" + leave.id())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":10000.555,\"reason\":\"x\"}"))
                .andExpect(status().isBadRequest());
        SettlementResponse changed = settlementService.updateLine(
                id,
                leave.id(),
                new SettlementLineUpdateRequest(null, new BigDecimal("10000"), "Policy cap of 10 days"));
        SettlementResponse.Line changedLeave = line(changed, SettlementLineCode.LEAVE_ENCASHMENT);
        assertThat(changedLeave.amount()).isEqualByComparingTo("10000.00");
        assertThat(changedLeave.draftedAmount()).isEqualByComparingTo("12000.00");
        assertThat(changedLeave.taxExemptAmount()).isEqualByComparingTo("10000.00");
        assertThat(changedLeave.amountChanged()).isTrue();
        assertThat(changedLeave.changedBy()).isNotNull();
        assertThat(changedLeave.changedAt()).isNotNull();

        // Lines added by hand; a bad one is a 400; one is deleted again; a drafted line cannot be deleted.
        mvc.perform(
                        post(BASE + "/" + id + "/lines")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"code\":\"DEDUCTION_RECOVERY\",\"label\":\"Laptop\",\"amount\":3000,\"reason\":\"r\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(BASE + "/" + id + "/lines")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"GRATUITY\",\"label\":\"More\",\"amount\":3000,\"reason\":\"r\"}"))
                .andExpect(status().isBadRequest());
        settlementService.addLine(
                id,
                new SettlementLineAddRequest(
                        SettlementLineCode.OTHER_EARNING, "Bonus", new BigDecimal("5000"), null, null, "Q1 bonus due"));
        settlementService.addLine(
                id,
                new SettlementLineAddRequest(
                        SettlementLineCode.DEDUCTION_RECOVERY,
                        "Laptop",
                        new BigDecimal("3000"),
                        null,
                        SettlementDeductionType.ASSET_RECOVERY,
                        "Not returned"));
        SettlementResponse withExtra = settlementService.addLine(
                id,
                new SettlementLineAddRequest(
                        SettlementLineCode.OTHER_EARNING,
                        "Mistake",
                        new BigDecimal("1"),
                        false,
                        null,
                        "Added in error"));
        UUID mistake = withExtra.lines().stream()
                .filter(line -> "Mistake".equals(line.label()))
                .findFirst()
                .orElseThrow()
                .id();
        mvc.perform(delete(BASE + "/" + id + "/lines/" + mistake)).andExpect(status().isOk());
        mvc.perform(delete(BASE + "/" + id + "/lines/" + leave.id())).andExpect(status().isConflict());
        mvc.perform(delete(BASE + "/" + id + "/lines/" + UUID.randomUUID())).andExpect(status().isNotFound());

        // Recalculate: the system lines are drafted again and every choice HR made is still there.
        SettlementResponse recalculated = settlementService.recalculate(id);
        assertThat(recalculated.lines())
                .extracting(
                        SettlementResponse.Line::label,
                        SettlementResponse.Line::origin,
                        SettlementResponse.Line::included,
                        line -> line.amount().setScale(2, RoundingMode.HALF_UP))
                .containsExactly(
                        tuple("Leave encashment", SettlementLineOrigin.SYSTEM, true, new BigDecimal("10000.00")),
                        tuple(
                                "Gratuity",
                                SettlementLineOrigin.SYSTEM,
                                true,
                                gratuity.setScale(2, RoundingMode.HALF_UP)),
                        tuple("Bonus", SettlementLineOrigin.MANUAL, true, new BigDecimal("5000.00")),
                        tuple("Notice recovery", SettlementLineOrigin.SYSTEM, false, new BigDecimal("60000.00")),
                        tuple("Laptop", SettlementLineOrigin.MANUAL, true, new BigDecimal("3000.00")));
        assertThat(line(recalculated, SettlementLineCode.LEAVE_ENCASHMENT).id()).isEqualTo(leave.id());
        assertThat(line(recalculated, SettlementLineCode.LEAVE_ENCASHMENT).changeReason())
                .isEqualTo("Policy cap of 10 days");
        assertThat(line(recalculated, SettlementLineCode.NOTICE_RECOVERY).changeReason())
                .isEqualTo("Notice waived by the director");
        assertThat(line(recalculated, SettlementLineCode.DEDUCTION_RECOVERY).deductionType())
                .isEqualTo(SettlementDeductionType.ASSET_RECOVERY);
        BigDecimal earnings = gratuity.add(new BigDecimal("15000"));
        assertThat(recalculated.totals().totalEarnings()).isEqualByComparingTo(earnings);
        assertThat(recalculated.totals().totalDeductions()).isEqualByComparingTo("3000.00");
        assertThat(recalculated.totals().netPayable()).isEqualByComparingTo(earnings.subtract(new BigDecimal("3000")));

        // Approve: the server sets the status and the approver; the run carries one input per part.
        String approvedJson = mvc.perform(post(BASE + "/" + id + "/approve"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.approvedBy").exists())
                .andExpect(jsonPath("$.approvedAt").exists())
                .andReturn()
                .getResponse()
                .getContentAsString();
        JsonNode approved = mapper.readTree(approvedJson);
        UUID runId = UUID.fromString(approved.get("payRunId").asText());
        UUID gratuityRecord =
                UUID.fromString(approved.get("gratuitySettlementId").asText());
        PayRunResponse run = payRunService.get(runId);
        assertThat(run.runType()).isEqualTo(PayRunType.FINAL_SETTLEMENT);
        assertThat(run.status()).isEqualTo(PayRunStatus.DRAFT);
        assertThat(run.settlementLastDay()).isEqualTo(LAST_DAY);
        assertThat(run.settlementIncludesSalary()).isFalse();
        assertThat(run.includedCount()).isEqualTo(1);
        assertThat(run.notes()).isEqualTo("Full and final settlement: FNF-01 First Last");
        assertThat(payInputService.forRun(runId).rows())
                .extracting(
                        PayInputResponse::kind,
                        row -> row.amount().setScale(2, RoundingMode.HALF_UP),
                        PayInputResponse::note,
                        PayInputResponse::sourceRef)
                .containsExactlyInAnyOrder(
                        tuple(
                                PayInputKind.EXEMPT_PAYOUT,
                                new BigDecimal("10000.00"),
                                "Leave encashment (tax-free)",
                                "fnf:" + runId + ":LE-X"),
                        tuple(
                                PayInputKind.EXEMPT_PAYOUT,
                                gratuity.setScale(2, RoundingMode.HALF_UP),
                                "Gratuity (tax-free)",
                                "fnf:" + runId + ":GR-X"),
                        tuple(
                                PayInputKind.ONE_TIME_PAYOUT,
                                new BigDecimal("5000.00"),
                                "Bonus",
                                "fnf:" + runId + ":OE-1"),
                        tuple(
                                PayInputKind.AD_HOC_DEDUCTION,
                                new BigDecimal("3000.00"),
                                "Laptop",
                                "fnf:" + runId + ":DR-1"));
        assertThat(gratuityService.getSettlement(gratuityRecord).status()).isEqualTo(GratuitySettlementStatus.DRAFT);

        // Approved: nothing changes any more, and it is undone only through its pay run.
        mvc.perform(post(BASE + "/" + id + "/recalculate")).andExpect(status().isConflict());
        mvc.perform(post(BASE + "/" + id + "/approve")).andExpect(status().isConflict());
        mvc.perform(put(BASE + "/" + id + "/lines/" + leave.id())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"included\":true,\"amount\":12000}"))
                .andExpect(status().isConflict());
        mvc.perform(post(BASE + "/" + id + "/cancel")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Wrong person\"}"))
                .andExpect(status().isConflict())
                .andExpect(
                        jsonPath("$.message").value(org.hamcrest.Matchers.containsString("Cancel its pay run first")));
        // The leaver now sees the statement, without the pay run until it is paid.
        mvc.perform(get("/api/v1/me/settlement"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.payRunId").doesNotExist())
                .andExpect(jsonPath("$.approvedBy").doesNotExist());

        // The run is locked, computed, approved and paid as any pay run.
        payRunService.lock(runId);
        PayRunResponse computed = worker.computeNow(runId);
        assertThat(computed.status()).isEqualTo(PayRunStatus.COMPUTED);
        assertThat(computed.failureReason()).isNull();
        assertThat(computed.totalNetPay()).isEqualByComparingTo(earnings.subtract(new BigDecimal("3000")));
        assertThat(payRunService.lines(runId, leaver).lines())
                .extracting(EmployeePayRunLineResponse::componentName, EmployeePayRunLineResponse::taxable)
                .containsExactlyInAnyOrder(
                        tuple("Leave encashment (tax-free)", false),
                        tuple("Gratuity (tax-free)", false),
                        tuple("Bonus", true),
                        tuple("Laptop", false));
        payRunService.approve(runId);
        assertThat(settlementService.get(id).status()).isEqualTo(SettlementStatus.APPROVED);
        // Nothing comes off the leave balance before the run is paid.
        org.mockito.Mockito.verify(leaveConsumptionService, org.mockito.Mockito.never())
                .recordEncashment(
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.eq(leaver),
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any());
        payRunService.pay(runId, payRunService.get(runId).payDate());

        // Paid: the encashed days come off the encashable leave type, once. HR lowered 12,000 (12 days) to
        // 10,000, so 10 days are taken, as of the last working day, under the reference of the settlement.
        UUID encashedType =
                PayrollTestApp.TEST_LEAVE_BALANCES.get(leaver).get(0).leaveTypeId();
        org.mockito.ArgumentCaptor<BigDecimal> encashedDays = org.mockito.ArgumentCaptor.forClass(BigDecimal.class);
        org.mockito.Mockito.verify(leaveConsumptionService)
                .recordEncashment(
                        org.mockito.ArgumentMatchers.eq(TENANT_A),
                        org.mockito.ArgumentMatchers.eq(leaver),
                        org.mockito.ArgumentMatchers.eq(encashedType),
                        encashedDays.capture(),
                        org.mockito.ArgumentMatchers.eq(LAST_DAY),
                        org.mockito.ArgumentMatchers.eq("fnf:" + id));
        assertThat(encashedDays.getValue()).isEqualByComparingTo("10.00");

        SettlementResponse paid = settlementService.get(id);
        assertThat(paid.status()).isEqualTo(SettlementStatus.PAID);
        assertThat(paid.paidAt()).isNotNull();
        assertThat(paid.payRunId()).isEqualTo(runId);
        assertThat(gratuityService.getSettlement(gratuityRecord).status()).isEqualTo(GratuitySettlementStatus.PAID);
        mvc.perform(get("/api/v1/me/settlement"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PAID"))
                .andExpect(jsonPath("$.payRunId").value(runId.toString()));
        mvc.perform(post(BASE + "/" + id + "/cancel")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Wrong person\"}"))
                .andExpect(status().isConflict());

        // The list names the leaver, newest first, and filters by status.
        mvc.perform(get(BASE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].employee.number").value("FNF-01"))
                .andExpect(jsonPath("$[0].status").value("PAID"));
        mvc.perform(get(BASE).param("status", "DRAFT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    @DisplayName("Cancelling the pay run returns the settlement to DRAFT, editable, and cancels the gratuity record"
            + " the approval made; a gratuity record that was already there is used and left alone")
    void cancelledPayRunReturnsTheSettlementToDraft() throws Exception {
        UUID leaver = seedLeaver("FNF-02");
        UUID id = settlementService.start(request(leaver, false)).id();

        SettlementResponse approved = settlementService.approve(id);
        UUID firstRun = approved.payRunId();
        UUID firstRecord = approved.gratuitySettlementId();
        assertThat(firstRun).isNotNull();
        assertThat(firstRecord).isNotNull();

        payRunService.cancel(firstRun);

        SettlementResponse draft = settlementService.get(id);
        assertThat(draft.status()).isEqualTo(SettlementStatus.DRAFT);
        assertThat(draft.payRunId()).isNull();
        assertThat(draft.approvedBy()).isNull();
        assertThat(draft.approvedAt()).isNull();
        assertThat(draft.gratuitySettlementId()).isNull();
        assertThat(gratuityService.getSettlement(firstRecord).status()).isEqualTo(GratuitySettlementStatus.CANCELLED);
        // Editable again.
        SettlementResponse edited = settlementService.updateLine(
                id,
                line(draft, SettlementLineCode.NOTICE_RECOVERY).id(),
                new SettlementLineUpdateRequest(null, new BigDecimal("20000"), "Ten days recovered only"));
        assertThat(edited.totals().totalDeductions()).isEqualByComparingTo("20000.00");

        // A gratuity record made by hand beforehand is the one the next approval links.
        UUID byHand = gratuityService
                .createSettlement(new GratuitySettlementCreateRequest(leaver, LAST_DAY, GratuityReason.RESIGNATION))
                .id();
        SettlementResponse again = settlementService.approve(id);
        assertThat(again.payRunId()).isNotNull().isNotEqualTo(firstRun);
        assertThat(again.gratuitySettlementId()).isEqualTo(byHand);
        // A second approval's references never meet the cancelled run's.
        assertThat(payInputService.forRun(again.payRunId()).rows())
                .extracting(PayInputResponse::kind, row -> row.amount().setScale(2, RoundingMode.HALF_UP))
                .contains(tuple(PayInputKind.AD_HOC_DEDUCTION, new BigDecimal("20000.00")));

        // Cancelled once locked, too: back to draft, and the record made by hand is not cancelled.
        payRunService.lock(again.payRunId());
        payRunService.cancel(again.payRunId());
        SettlementResponse draftAgain = settlementService.get(id);
        assertThat(draftAgain.status()).isEqualTo(SettlementStatus.DRAFT);
        assertThat(draftAgain.gratuitySettlementId()).isNull();
        assertThat(gratuityService.getSettlement(byHand).status()).isEqualTo(GratuitySettlementStatus.DRAFT);

        // A draft is cancelled with a reason; then a new settlement can be started.
        mvc.perform(post(BASE + "/" + id + "/cancel")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(BASE + "/" + id + "/cancel")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Resignation withdrawn\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.cancelReason").value("Resignation withdrawn"))
                .andExpect(jsonPath("$.cancelledBy").exists());
        assertThat(settlementService.start(request(leaver, false)).status()).isEqualTo(SettlementStatus.DRAFT);
    }

    @Test
    @DisplayName("Recoveries above dues: net payable 0, the difference recoverable from the employee, approval still"
            + " works and every line reaches the run in full - its net is negative")
    void recoveriesAboveDues() throws Exception {
        UUID leaver = seedLeaver("FNF-03");
        UUID id = settlementService.start(request(leaver, false)).id();

        SettlementResponse response = settlementService.addLine(
                id,
                new SettlementLineAddRequest(
                        SettlementLineCode.DEDUCTION_RECOVERY,
                        "Loan balance",
                        new BigDecimal("500000"),
                        null,
                        SettlementDeductionType.LOAN_RECOVERY,
                        "Loan ledger"));

        BigDecimal earnings = response.totals().totalEarnings();
        assertThat(response.totals().totalDeductions()).isEqualByComparingTo("560000.00");
        assertThat(response.totals().netPayable()).isEqualByComparingTo("0");
        assertThat(response.totals().recoverableFromEmployee())
                .isEqualByComparingTo(new BigDecimal("560000").subtract(earnings))
                .isPositive();

        SettlementResponse approved = settlementService.approve(id);
        assertThat(approved.status()).isEqualTo(SettlementStatus.APPROVED);
        assertThat(payInputService.forRun(approved.payRunId()).rows())
                .filteredOn(row -> row.kind() == PayInputKind.AD_HOC_DEDUCTION)
                .extracting(row -> row.amount().setScale(2, RoundingMode.HALF_UP), PayInputResponse::note)
                .containsExactlyInAnyOrder(
                        tuple(new BigDecimal("60000.00"), "Notice recovery"),
                        tuple(new BigDecimal("500000.00"), "Loan balance"));
        payRunService.lock(approved.payRunId());
        PayRunResponse computed = worker.computeNow(approved.payRunId());
        assertThat(computed.status()).isEqualTo(PayRunStatus.COMPUTED);
        assertThat(computed.totalNetPay()).isEqualByComparingTo(earnings.subtract(new BigDecimal("560000")));
        assertThat(computed.negativeNetCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("Held salary: the monthly run skips the employee and the settlement run pays the salary; holding is"
            + " refused once the monthly run has included the employee")
    void heldSalary() throws Exception {
        UUID held = seedLeaver("FNF-04");
        UUID paidMonthly = seedLeaver("FNF-05");
        SalaryHold hold = salaryHolds.stream()
                .filter(SettlementSalaryHold.class::isInstance)
                .findFirst()
                .orElseThrow();

        assertThat(hold.isHeld(TENANT_A, held, AUGUST)).isFalse();
        UUID id = settlementService.start(request(held, true)).id();
        assertThat(settlementService.get(id).salaryHeld()).isTrue();
        assertThat(hold.isHeld(TENANT_A, held, AUGUST)).isTrue();
        assertThat(hold.isHeld(TENANT_A, held, AUGUST.plusMonths(1))).isFalse();
        assertThat(hold.isHeld(TENANT_A, paidMonthly, AUGUST)).isFalse();
        assertThat(hold.isHeld(TENANT_B, held, AUGUST)).isFalse();

        // The monthly run leaves the held employee out.
        PayRunResponse regular = payRunService.create(AUGUST);
        assertThat(payRunService
                        .employees(regular.id(), InclusionStatus.SKIPPED, PageRequest.of(0, 10))
                        .getContent())
                .extracting(EmployeePayRunResponse::employeeId, EmployeePayRunResponse::skipReason)
                .containsExactly(tuple(held, SkipReason.HELD_FOR_SETTLEMENT));
        payRunService.lock(regular.id());
        assertThat(worker.computeNow(regular.id()).status()).isEqualTo(PayRunStatus.COMPUTED);

        // The other employee's August is now in the monthly run: it cannot be held any more.
        mvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON).content(body(request(paidMonthly, true))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message")
                        .value("The monthly run for August 2025 has already included this employee, so the last salary"
                                + " cannot be held."));
        UUID notHeld = settlementService.start(request(paidMonthly, false)).id();
        mvc.perform(put(BASE + "/" + notHeld)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(request(paidMonthly, true))))
                .andExpect(status().isConflict());
        // The header can still change in other ways: a retirement has no notice, so that line goes.
        SettlementResponse retired = settlementService.updateHeader(
                notHeld, new SettlementRequest(null, LAST_DAY, null, SettlementReason.RETIREMENT, null, null));
        assertThat(retired.reason()).isEqualTo(SettlementReason.RETIREMENT);
        assertThat(retired.salaryHeld()).isFalse();
        assertThat(retired.lines())
                .extracting(SettlementResponse.Line::code)
                .containsExactly(SettlementLineCode.LEAVE_ENCASHMENT, SettlementLineCode.GRATUITY);
        assertThat(retired.notes()).containsExactly("No notice applies to this reason for leaving");

        // The held settlement's run pays the salary, once.
        SettlementResponse approved = settlementService.approve(id);
        PayRunResponse run = payRunService.get(approved.payRunId());
        assertThat(run.settlementIncludesSalary()).isTrue();
        payRunService.lock(run.id());
        assertThat(worker.computeNow(run.id()).status()).isEqualTo(PayRunStatus.COMPUTED);
        assertThat(payRunService.lines(run.id(), held).lines())
                .extracting(EmployeePayRunLineResponse::componentCode)
                .contains("BASIC", "HRA", "SPECIAL");
        // Still held while approved; released when the settlement is cancelled.
        assertThat(hold.isHeld(TENANT_A, held, AUGUST)).isTrue();
        // Held: the settlement pays the salary itself, so it carries no monthly-run reference.
        assertThat(settlementService.get(id).exitMonthSalary()).isNull();
        // Not held: the monthly run that carries the other leaver's August rides beside the settlement.
        SettlementResponse.ExitMonthSalary reference =
                settlementService.get(notHeld).exitMonthSalary();
        assertThat(reference).isNotNull();
        assertThat(reference.period()).isEqualTo("2025-08");
        assertThat(reference.payRunId()).isEqualTo(regular.id());
        assertThat(reference.status()).isEqualTo(PayRunStatus.COMPUTED);
        assertThat(reference.netPay()).isPositive();
        mvc.perform(get(BASE + "/" + notHeld))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exitMonthSalary.payRunId")
                        .value(regular.id().toString()))
                .andExpect(jsonPath("$.exitMonthSalary.status").value("COMPUTED"));
        // A computed settlement run is cancelled as it is: the settlement is a draft again.
        payRunService.cancel(run.id());
        assertThat(payRunService.get(run.id()).status()).isEqualTo(PayRunStatus.CANCELLED);
        SettlementResponse takenBack = settlementService.get(id);
        assertThat(takenBack.status()).isEqualTo(SettlementStatus.DRAFT);
        assertThat(takenBack.payRunId()).isNull();
        // The monthly run, computed too, still cannot be cancelled that way.
        assertThatThrownBy(() -> payRunService.cancel(regular.id()))
                .isInstanceOf(IllegalPayRunTransitionException.class);
        settlementService.cancel(id, new SettlementCancelRequest("Stays on"));
        assertThat(hold.isHeld(TENANT_A, held, AUGUST)).isFalse();
    }

    @Test
    @DisplayName("One live settlement per employee; bad input is a 400, an unknown employee a 404, nothing to pay a"
            + " 409, no bank details a 409 that leaves no pay run behind")
    void refusals() throws Exception {
        UUID leaver = seedLeaver("FNF-06");
        UUID id = settlementService.start(request(leaver, false)).id();

        mvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON).content(body(request(leaver, false))))
                .andExpect(status().isConflict());

        mvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON).content("{not json"))
                .andExpect(status().isBadRequest());
        UUID other = seedLeaver("FNF-07");
        mvc.perform(post(BASE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(new SettlementRequest(
                                other, JOINED.minusDays(1), null, SettlementReason.RESIGNATION, null, false))))
                .andExpect(status().isBadRequest());
        mvc.perform(post(BASE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(new SettlementRequest(
                                other, LAST_DAY, LAST_DAY.plusDays(1), SettlementReason.RESIGNATION, null, false))))
                .andExpect(status().isBadRequest());
        mvc.perform(post(BASE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(new SettlementRequest(
                                other, LAST_DAY, JOINED.minusDays(1), SettlementReason.RESIGNATION, null, false))))
                .andExpect(status().isBadRequest());
        mvc.perform(post(BASE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(new SettlementRequest(
                                other, LAST_DAY, null, SettlementReason.RESIGNATION, 366, false))))
                .andExpect(status().isBadRequest());
        // No salary in force on the last working day (the salary starts in April 2025).
        mvc.perform(post(BASE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(new SettlementRequest(
                                other, LocalDate.of(2025, 3, 15), null, SettlementReason.RESIGNATION, null, false))))
                .andExpect(status().isBadRequest());
        mvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON).content(body(request(UUID.randomUUID(), false))))
                .andExpect(status().isNotFound());
        assertThat(count("SELECT count(*) FROM payroll.fnf_settlement")).isEqualTo(1);

        // Every line switched off and no held salary: nothing to approve.
        for (SettlementResponse.Line line : settlementService.get(id).lines()) {
            settlementService.updateLine(id, line.id(), new SettlementLineUpdateRequest(false, null, "Not due"));
        }
        mvc.perform(post(BASE + "/" + id + "/approve"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.startsWith("Nothing to pay or recover")));

        // No bank details: the approval is refused and rolls back whole - no pay run, no gratuity record.
        UUID noBank = seedLeaver("FNF-08");
        PayRunTestSchema.execute("DELETE FROM core.employee_bank WHERE employee_id = ?", noBank);
        UUID noBankSettlement = settlementService.start(request(noBank, false)).id();
        int runsBefore = count("SELECT count(*) FROM payroll.payrun");
        assertThatThrownBy(() -> settlementService.approve(noBankSettlement))
                .isInstanceOf(SettlementConflictException.class)
                .hasMessageContaining("no bank or payment details");
        assertThat(count("SELECT count(*) FROM payroll.payrun")).isEqualTo(runsBefore);
        assertThat(count("SELECT count(*) FROM payroll.gratuity_settlement")).isZero();
        assertThat(settlementService.get(noBankSettlement).status()).isEqualTo(SettlementStatus.DRAFT);

        // A settlement works for someone already marked TERMINATED, and never changes the employee's status.
        PayRunTestSchema.execute(
                "UPDATE core.employee SET status = 'TERMINATED', termination_date = ? WHERE id = ?", LAST_DAY, other);
        SettlementResponse terminated = settlementService.start(request(other, false));
        assertThat(settlementService.approve(terminated.id()).status()).isEqualTo(SettlementStatus.APPROVED);
        assertThat(employeeStatus(leaver)).isEqualTo("ACTIVE");
        assertThat(employeeStatus(other)).isEqualTo("TERMINATED");
    }

    @Test
    @DisplayName("Another tenant gets a 404 on read, change and approve, and an empty list; row-level security hides"
            + " the three tables")
    void tenantIsolation() throws Exception {
        UUID leaver = seedLeaver("FNF-09");
        SettlementResponse settlement = settlementService.start(request(leaver, false));
        UUID id = settlement.id();
        UUID lineId = settlement.lines().get(0).id();
        fnfSettingService.save(new FnfSettingValues(LeaveDayRate.GROSS_30, NoticeDayRate.BASIC_30));

        TenantContext.set(TENANT_B);
        mvc.perform(get(BASE + "/" + id)).andExpect(status().isNotFound());
        mvc.perform(put(BASE + "/" + id).contentType(MediaType.APPLICATION_JSON).content(body(request(leaver, false))))
                .andExpect(status().isNotFound());
        mvc.perform(put(BASE + "/" + id + "/lines/" + lineId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"included\":false,\"reason\":\"x\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(post(BASE + "/" + id + "/recalculate")).andExpect(status().isNotFound());
        mvc.perform(post(BASE + "/" + id + "/approve")).andExpect(status().isNotFound());
        mvc.perform(post(BASE + "/" + id + "/cancel")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"x\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(get(BASE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        TenantContext.set(TENANT_A);
        assertThat(settlementService.get(id).status()).isEqualTo(SettlementStatus.DRAFT);

        for (String table : List.of("fnf_settlement", "fnf_settlement_line", "fnf_setting")) {
            assertThat(countAs(TENANT_A, table))
                    .as("tenant A sees its rows of %s", table)
                    .isPositive();
            assertThat(countAs(TENANT_B, table))
                    .as("tenant B sees no rows of %s", table)
                    .isZero();
        }
    }

    @Test
    @DisplayName("Company TDS on: the last line is the year's tax balance in whole rupees with its workings, it moves"
            + " when the taxable earnings move, and it reaches the run as the tax deduction")
    void finalTds() throws Exception {
        statutorySettingsService.saveTds(new TdsSettingRequest(true));
        UUID leaver = seedLeaver("FNF-10");
        SettlementResponse started = settlementService.start(request(leaver, false));
        UUID id = started.id();

        // TDS applies, so the line is always there to edit - even when nothing is due.
        SettlementResponse.Line first = line(started, SettlementLineCode.FINAL_TDS);
        assertThat(started.lines().get(started.lines().size() - 1).code()).isEqualTo(SettlementLineCode.FINAL_TDS);
        assertThat(first.kind()).isEqualTo(SettlementLineKind.DEDUCTION);
        assertThat(first.origin()).isEqualTo(SettlementLineOrigin.SYSTEM);
        assertThat(first.label()).isEqualTo("Income tax (TDS)");
        assertThat(first.included()).isTrue();

        // Twenty lakh of taxable bonus puts the year well into tax.
        SettlementResponse withBonus = settlementService.addLine(
                id,
                new SettlementLineAddRequest(
                        SettlementLineCode.OTHER_EARNING,
                        "Bonus",
                        new BigDecimal("2000000"),
                        true,
                        null,
                        "Exit bonus"));
        SettlementResponse.Line tds = line(withBonus, SettlementLineCode.FINAL_TDS);
        assertThat(withBonus.taxNote()).as("tax note: %s", withBonus.taxNote()).isNull();
        JsonNode workings = tds.workings();
        assertThat(workings.get("financialYear").asText()).isEqualTo("2025-2026");
        assertThat(workings.get("settlementTaxableEarnings").decimalValue()).isEqualByComparingTo("2000000.00");
        // April to July in full, and 20 of August's 31 days.
        assertThat(workings.get("salaryBeforeExitMonth").decimalValue()).isEqualByComparingTo("240000.00");
        assertThat(workings.get("exitMonthSalaryToLastDay").decimalValue()).isEqualByComparingTo("38709.68");
        assertThat(workings.get("incomeForYear").decimalValue()).isEqualByComparingTo("2278709.68");
        assertThat(workings.get("deductedSoFar").decimalValue()).isEqualByComparingTo("0.00");
        BigDecimal balance = workings.get("balance").decimalValue();
        assertThat(balance).isPositive();
        assertThat(tds.amount()).isEqualByComparingTo(balance.setScale(0, RoundingMode.HALF_UP));
        assertThat(tds.draftedAmount()).isEqualByComparingTo(tds.amount());
        assertThat(withBonus.totals().totalDeductions())
                .isEqualByComparingTo(new BigDecimal("60000").add(tds.amount()));

        // The same bonus marked not taxable: the tax falls.
        UUID bonus = line(withBonus, SettlementLineCode.OTHER_EARNING).id();
        settlementService.deleteLine(id, bonus);
        SettlementResponse exemptBonus = settlementService.addLine(
                id,
                new SettlementLineAddRequest(
                        SettlementLineCode.OTHER_EARNING,
                        "Bonus",
                        new BigDecimal("2000000"),
                        false,
                        null,
                        "Exit bonus"));
        assertThat(line(exemptBonus, SettlementLineCode.FINAL_TDS).amount()).isLessThan(tds.amount());
        settlementService.deleteLine(
                id, line(exemptBonus, SettlementLineCode.OTHER_EARNING).id());
        SettlementResponse taxed = settlementService.addLine(
                id,
                new SettlementLineAddRequest(
                        SettlementLineCode.OTHER_EARNING,
                        "Bonus",
                        new BigDecimal("2000000"),
                        true,
                        null,
                        "Exit bonus"));
        assertThat(line(taxed, SettlementLineCode.FINAL_TDS).amount()).isEqualByComparingTo(tds.amount());

        SettlementResponse approved = settlementService.approve(id);
        assertThat(payInputService.forRun(approved.payRunId()).rows())
                .filteredOn(row -> row.kind() == PayInputKind.TAX_DEDUCTION)
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.amount()).isEqualByComparingTo(tds.amount());
                    assertThat(row.sourceRef()).isEqualTo("fnf:" + approved.payRunId() + ":TDS");
                });
        payRunService.lock(approved.payRunId());
        assertThat(worker.computeNow(approved.payRunId()).status()).isEqualTo(PayRunStatus.COMPUTED);
        assertThat(payRunService.lines(approved.payRunId(), leaver).lines())
                .filteredOn(row -> "TDS".equals(row.componentCode()))
                .singleElement()
                .satisfies(row -> assertThat(row.amount()).isEqualByComparingTo(tds.amount()));
        // Nothing here touched the company switch.
        assertThat(statutorySettingsService.tds(TENANT_A).enabled()).isTrue();
    }

    @Test
    @DisplayName("Approval works the tax out again: a stale tax line is refreshed and stays saved although the"
            + " answer is a 409 with no pay run; approved again, it goes through with the fresh figure")
    void approvalRecomputesTheTax() throws Exception {
        statutorySettingsService.saveTds(new TdsSettingRequest(true));
        UUID leaver = seedLeaver("FNF-11");
        UUID id = settlementService.start(request(leaver, false)).id();
        SettlementResponse withBonus = settlementService.addLine(
                id,
                new SettlementLineAddRequest(
                        SettlementLineCode.OTHER_EARNING,
                        "Bonus",
                        new BigDecimal("2000000"),
                        true,
                        null,
                        "Exit bonus"));
        BigDecimal due = line(withBonus, SettlementLineCode.FINAL_TDS).amount();
        assertThat(due).isPositive();

        // The saved line falls behind the data, as when a pay run is paid after the last calculation.
        PayRunTestSchema.execute(
                "UPDATE payroll.fnf_settlement_line SET drafted_amount = drafted_amount - 1000, amount = amount - 1000"
                        + " WHERE settlement_id = ? AND code = 'FINAL_TDS'",
                id);
        assertThat(line(settlementService.get(id), SettlementLineCode.FINAL_TDS).draftedAmount())
                .isEqualByComparingTo(due.subtract(new BigDecimal("1000")));
        int runsBefore = count("SELECT count(*) FROM payroll.payrun");

        mvc.perform(post(BASE + "/" + id + "/approve"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message")
                        .value("The tax figure changed since this settlement was last worked out. Review it and approve"
                                + " again."));

        // Refused, but the fresh figure is saved: still a draft, no pay run, no gratuity record.
        SettlementResponse refreshed = settlementService.get(id);
        assertThat(refreshed.status()).isEqualTo(SettlementStatus.DRAFT);
        assertThat(refreshed.payRunId()).isNull();
        assertThat(refreshed.gratuitySettlementId()).isNull();
        SettlementResponse.Line tds = line(refreshed, SettlementLineCode.FINAL_TDS);
        assertThat(tds.draftedAmount()).isEqualByComparingTo(due);
        assertThat(tds.amount()).isEqualByComparingTo(due);
        assertThat(refreshed.totals().totalDeductions()).isEqualByComparingTo(new BigDecimal("60000").add(due));
        assertThat(count("SELECT count(*) FROM payroll.payrun")).isEqualTo(runsBefore);
        assertThat(count("SELECT count(*) FROM payroll.gratuity_settlement")).isZero();

        // Nothing moved since: the second approval goes through and carries the fresh tax.
        SettlementResponse approved = settlementService.approve(id);
        assertThat(approved.status()).isEqualTo(SettlementStatus.APPROVED);
        assertThat(payInputService.forRun(approved.payRunId()).rows())
                .filteredOn(row -> row.kind() == PayInputKind.TAX_DEDUCTION)
                .singleElement()
                .satisfies(row -> assertThat(row.amount()).isEqualByComparingTo(due));
    }

    @Test
    @DisplayName("AI helper: the Confirm step shows the preview on its card, writes nothing until it runs, then"
            + " starts exactly one draft; a second run is refused")
    void aiHelperStartsADraftBehindConfirm() throws Exception {
        UUID leaver = seedLeaver("FNF-AI");
        com.infinevo.payroll.ai.SettlementStartExecutor executor =
                new com.infinevo.payroll.ai.SettlementStartExecutor(settlementService);
        com.fasterxml.jackson.databind.JsonNode payload = mapper.readTree("{\"employeeId\":\"" + leaver
                + "\",\"lastWorkingDay\":\"" + LAST_DAY + "\",\"reason\":\"RESIGNATION\",\"noticeGivenOn\":\""
                + NOTICE_GIVEN + "\",\"salaryHeld\":false}");
        com.infinevo.core.ai.AiToolContext caller =
                new com.infinevo.core.ai.AiToolContext(TENANT_A, UUID.randomUUID(), null);

        com.infinevo.core.ai.action.AiActionDescription card = executor.describe(caller, payload);
        assertThat(card.summary()).startsWith("Start a final settlement for First Last (FNF-AI), last working day");
        assertThat(card.fields())
                .extracting(com.infinevo.core.ai.AiActionField::label)
                .contains(
                        "Employee",
                        "Last working day",
                        "Reason",
                        "Leave encashment",
                        "Gratuity",
                        "Notice recovery (deduction)",
                        "Total earnings",
                        "Total deductions");
        assertThat(card.fields()).contains(new com.infinevo.core.ai.AiActionField("Leave encashment", "INR 12000.00"));
        // The card alone starts nothing.
        assertThat(count("SELECT count(*) FROM payroll.fnf_settlement")).isZero();

        com.fasterxml.jackson.databind.JsonNode result = executor.execute(caller, payload);
        UUID id = UUID.fromString(result.get("settlementId").asText());
        assertThat(result.get("status").asText()).isEqualTo("DRAFT");
        SettlementResponse started = settlementService.get(id);
        assertThat(started.status()).isEqualTo(SettlementStatus.DRAFT);
        assertThat(started.payRunId()).isNull();
        assertThat(line(started, SettlementLineCode.LEAVE_ENCASHMENT).amount()).isEqualByComparingTo("12000.00");
        assertThat(settlementService.latestForEmployee(leaver).orElseThrow().id())
                .isEqualTo(id);
        assertThat(count("SELECT count(*) FROM payroll.payrun")).isZero();

        assertThatThrownBy(() -> executor.execute(caller, payload))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("A settlement already exists for this employee");
        assertThat(count("SELECT count(*) FROM payroll.fnf_settlement")).isEqualTo(1);
    }

    // ── fixes from the independent read

    @Test
    @DisplayName("F-1: a released hold goes back to a draft monthly run; once that run is locked the header change"
            + " is a 409 and a cancel names the month nobody pays")
    void releasedHoldAndTheMonthlyRun() throws Exception {
        UUID first = seedLeaver("FNF-20");
        UUID second = seedLeaver("FNF-21");
        UUID firstId = settlementService.start(request(first, true)).id();
        UUID secondId = settlementService.start(request(second, true)).id();

        PayRunResponse regular = payRunService.create(AUGUST);
        assertThat(regular.includedCount()).isZero();
        assertThat(skipReasons(regular.id()))
                .containsExactlyInAnyOrder(
                        tuple(first, SkipReason.HELD_FOR_SETTLEMENT), tuple(second, SkipReason.HELD_FOR_SETTLEMENT));

        // Cancelled while the run is a draft: the employee is included again, and there is nothing to warn of.
        SettlementResponse cancelled = settlementService.cancel(firstId, new SettlementCancelRequest("Stays on"));
        assertThat(cancelled.status()).isEqualTo(SettlementStatus.CANCELLED);
        assertThat(cancelled.unpaidSalaryMonth()).isNull();
        assertThat(payRunService.get(regular.id()).includedCount()).isEqualTo(1);
        assertThat(payRunService
                        .employees(regular.id(), InclusionStatus.INCLUDED, PageRequest.of(0, 10))
                        .getContent())
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.employeeId()).isEqualTo(first);
                    assertThat(row.salaryVersionId()).isNotNull();
                    assertThat(row.skipReason()).isNull();
                });

        // The hold switched off while the run is a draft: included again too.
        SettlementResponse released = settlementService.updateHeader(
                secondId,
                new SettlementRequest(null, LAST_DAY, NOTICE_GIVEN, SettlementReason.RESIGNATION, null, false));
        assertThat(released.salaryHeld()).isFalse();
        assertThat(payRunService.get(regular.id()).includedCount()).isEqualTo(2);
        assertThat(payRunService.get(regular.id()).skippedCount()).isZero();

        // Held again, and the run is locked: it drops the employee for good.
        settlementService.updateHeader(
                secondId,
                new SettlementRequest(null, LAST_DAY, NOTICE_GIVEN, SettlementReason.RESIGNATION, null, true));
        payRunService.lock(regular.id());
        assertThat(skipReasons(regular.id())).containsExactly(tuple(second, SkipReason.HELD_FOR_SETTLEMENT));

        // Now the hold cannot be let go: not by switching it off, not by moving the month.
        String refusal = "The monthly run for August 2025 has already left this person out, so the salary must stay in"
                + " this settlement.";
        mvc.perform(put(BASE + "/" + secondId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(new SettlementRequest(
                                null, LAST_DAY, NOTICE_GIVEN, SettlementReason.RESIGNATION, null, false))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(refusal));
        mvc.perform(put(BASE + "/" + secondId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(new SettlementRequest(
                                null,
                                LocalDate.of(2025, 9, 10),
                                NOTICE_GIVEN,
                                SettlementReason.RESIGNATION,
                                null,
                                true))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(refusal));
        SettlementResponse unchanged = settlementService.get(secondId);
        assertThat(unchanged.salaryHeld()).isTrue();
        assertThat(unchanged.lastWorkingDay()).isEqualTo(LAST_DAY);
        // Another day of the same month keeps the hold and is not refused.
        assertThat(settlementService
                        .updateHeader(
                                secondId,
                                new SettlementRequest(
                                        null,
                                        LocalDate.of(2025, 8, 25),
                                        NOTICE_GIVEN,
                                        SettlementReason.RESIGNATION,
                                        null,
                                        true))
                        .lastWorkingDay())
                .isEqualTo(LocalDate.of(2025, 8, 25));

        // A cancel is always allowed; it says which month is now paid by nobody.
        mvc.perform(post(BASE + "/" + secondId + "/cancel")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Stays on\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.unpaidSalaryMonth").value("2025-08"));
        assertThat(settlementService.get(secondId).unpaidSalaryMonth()).isEqualTo("2025-08");
        assertThat(settlementService.list(null))
                .extracting(SettlementListItem::id, SettlementListItem::unpaidSalaryMonth)
                .containsExactlyInAnyOrder(tuple(firstId, null), tuple(secondId, "2025-08"));
        // The locked run still leaves the employee out.
        assertThat(skipReasons(regular.id())).containsExactly(tuple(second, SkipReason.HELD_FOR_SETTLEMENT));
    }

    @Test
    @DisplayName("F-2, F-3: settlement approved first, salary not held - the exit-month run then deducts no TDS and"
            + " says why, pays to the last working day, and the next month skips the leaver as SETTLED")
    void monthlyRunAfterAnApprovedSettlement() throws Exception {
        statutorySettingsService.saveTds(new TdsSettingRequest(true));
        UUID leaver = seedLeaver("FNF-22");
        UUID stays = seedLeaver("FNF-23");
        recordTds(leaver);
        recordTds(stays);

        UUID id = settlementService.start(request(leaver, false)).id();
        SettlementResponse withBonus = settlementService.addLine(
                id,
                new SettlementLineAddRequest(
                        SettlementLineCode.OTHER_EARNING,
                        "Bonus",
                        new BigDecimal("2000000"),
                        true,
                        null,
                        "Exit bonus"));
        BigDecimal finalTax = line(withBonus, SettlementLineCode.FINAL_TDS).amount();
        assertThat(finalTax).isPositive();
        SettlementResponse approved = settlementService.approve(id);
        payRunService.lock(approved.payRunId());
        assertThat(worker.computeNow(approved.payRunId()).status()).isEqualTo(PayRunStatus.COMPUTED);
        assertThat(tdsLines(approved.payRunId(), leaver)).containsExactly(finalTax);

        // The monthly run of the exit month comes after: the whole year is already settled.
        PayRunResponse august = payRunService.create(AUGUST);
        assertThat(august.includedCount()).isEqualTo(2);
        payRunService.lock(august.id());
        assertThat(worker.computeNow(august.id()).status()).isEqualTo(PayRunStatus.COMPUTED);
        assertThat(tdsLines(august.id(), leaver)).isEmpty();
        assertThat(tdsLines(august.id(), stays)).singleElement().satisfies(amount -> assertThat(amount)
                .isPositive());
        EmployeePayRunResponse leaverRow = row(august.id(), leaver);
        EmployeePayRunResponse staysRow = row(august.id(), stays);
        assertThat(leaverRow.computationNote()).contains("Final tax was settled in the full and final settlement");
        assertThat(staysRow.computationNote()).isNull();
        // Tax for the year, over both runs, is the final tax and no more.
        assertThat(tdsService.yearToDate(leaver, "2025-2026")).isEqualByComparingTo(finalTax);
        // No termination date on the record yet: August is paid to the last working day all the same.
        assertThat(leaverRow.paidDays()).isLessThan(staysRow.paidDays());
        // The eleven days after 20 August are days not employed. (The components of this test are not
        // pro-rata, so the amounts do not move; the days are what the run prices pro-rata components by.)
        assertThat(leaverRow.unpaidDays()).isPositive();
        assertThat(staysRow.unpaidDays()).isZero();

        // September: the leaver is still ACTIVE on the record, and is left out with the reason.
        PayRunResponse september = payRunService.create(AUGUST.plusMonths(1));
        assertThat(skipReasons(september.id())).containsExactly(tuple(leaver, SkipReason.SETTLED));
        assertThat(payRunService
                        .employees(september.id(), InclusionStatus.INCLUDED, PageRequest.of(0, 10))
                        .getContent())
                .extracting(EmployeePayRunResponse::employeeId)
                .containsExactly(stays);
    }

    @Test
    @DisplayName("F-2: the exit-month run computed first - the final tax is net of its TDS, and that run keeps the same"
            + " TDS when it is computed again after approval; F-3: a draft run drops a settled leaver when locked")
    void monthlyRunBeforeAnApprovedSettlement() throws Exception {
        statutorySettingsService.saveTds(new TdsSettingRequest(true));
        UUID leaver = seedLeaver("FNF-24");
        recordTds(leaver);

        PayRunResponse august = payRunService.create(AUGUST);
        // A draft run for the next month, made before anybody knew the employee was leaving.
        PayRunResponse september = payRunService.create(AUGUST.plusMonths(1));
        assertThat(september.includedCount()).isEqualTo(1);
        payRunService.lock(august.id());
        assertThat(worker.computeNow(august.id()).status()).isEqualTo(PayRunStatus.COMPUTED);
        BigDecimal monthly = tdsLines(august.id(), leaver).get(0);
        assertThat(monthly).isPositive();

        UUID id = settlementService.start(request(leaver, false)).id();
        SettlementResponse withBonus = settlementService.addLine(
                id,
                new SettlementLineAddRequest(
                        SettlementLineCode.OTHER_EARNING,
                        "Bonus",
                        new BigDecimal("2000000"),
                        true,
                        null,
                        "Exit bonus"));
        SettlementResponse.Line tds = line(withBonus, SettlementLineCode.FINAL_TDS);
        assertThat(tds.workings().get("deductedSoFar").decimalValue()).isEqualByComparingTo(monthly);
        BigDecimal taxForYear = tds.workings().get("taxForYear").decimalValue();
        BigDecimal finalTax = tds.amount();
        assertThat(finalTax).isEqualByComparingTo(taxForYear.subtract(monthly).setScale(0, RoundingMode.HALF_UP));

        SettlementResponse approved = settlementService.approve(id);
        assertThat(count("SELECT count(*) FROM payroll.fnf_settlement WHERE exit_month_run_tds = " + monthly))
                .isEqualTo(1);

        // Computed again after approval: the same TDS as before, not a fresh monthly share and not zero.
        assertThat(worker.computeNow(august.id()).status()).isEqualTo(PayRunStatus.COMPUTED);
        assertThat(tdsLines(august.id(), leaver)).containsExactly(monthly);
        assertThat(row(august.id(), leaver).computationNote())
                .contains("Final tax was settled in the full and final settlement");

        payRunService.lock(approved.payRunId());
        assertThat(worker.computeNow(approved.payRunId()).status()).isEqualTo(PayRunStatus.COMPUTED);
        assertThat(tdsLines(approved.payRunId(), leaver)).containsExactly(finalTax);
        assertThat(tdsService.yearToDate(leaver, "2025-2026")).isEqualByComparingTo(monthly.add(finalTax));

        // The September draft had the leaver in; locking it drops them.
        payRunService.lock(september.id());
        assertThat(skipReasons(september.id())).containsExactly(tuple(leaver, SkipReason.SETTLED));
        assertThat(payRunService.get(september.id()).includedCount()).isZero();

        // The pay run cancelled: a draft settles nothing, and the monthly run spreads the tax again.
        payRunService.cancel(approved.payRunId());
        assertThat(count("SELECT count(*) FROM payroll.fnf_settlement WHERE exit_month_run_tds IS NOT NULL"))
                .isZero();
        assertThat(worker.computeNow(august.id()).status()).isEqualTo(PayRunStatus.COMPUTED);
        assertThat(tdsLines(august.id(), leaver)).containsExactly(monthly);
        assertThat(row(august.id(), leaver).computationNote()).isNull();
    }

    @Test
    @DisplayName("F-4: leave taken after the draft - approval drafts the leave line again, saves it and answers 409;"
            + " approved again, it goes through with the lower figure")
    void approvalChecksTheLeaveBalance() throws Exception {
        UUID leaver = seedLeaver("FNF-25");
        UUID id = settlementService.start(request(leaver, false)).id();
        assertThat(line(settlementService.get(id), SettlementLineCode.LEAVE_ENCASHMENT)
                        .amount())
                .isEqualByComparingTo("12000.00");
        UUID leaveType = PayrollTestApp.TEST_LEAVE_BALANCES.get(leaver).get(0).leaveTypeId();

        // Four days are taken before anybody approves.
        PayrollTestApp.TEST_LEAVE_BALANCES.put(leaver, List.of(balance(leaver, leaveType, "EL", "8.00", true)));
        int runsBefore = count("SELECT count(*) FROM payroll.payrun");

        mvc.perform(post(BASE + "/" + id + "/approve"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message")
                        .value("The leave balance changed since this settlement was last worked out. Review the leave"
                                + " line and approve again."));

        SettlementResponse refreshed = settlementService.get(id);
        assertThat(refreshed.status()).isEqualTo(SettlementStatus.DRAFT);
        assertThat(refreshed.payRunId()).isNull();
        SettlementResponse.Line leave = line(refreshed, SettlementLineCode.LEAVE_ENCASHMENT);
        assertThat(leave.draftedAmount()).isEqualByComparingTo("8000.00");
        assertThat(leave.amount()).isEqualByComparingTo("8000.00");
        assertThat(leave.workings().get("days").decimalValue()).isEqualByComparingTo("8.00");
        assertThat(count("SELECT count(*) FROM payroll.payrun")).isEqualTo(runsBefore);
        assertThat(count("SELECT count(*) FROM payroll.gratuity_settlement")).isZero();

        // The balance went up again: not a reason to stop, the drafted 8 days are still there.
        PayrollTestApp.TEST_LEAVE_BALANCES.put(leaver, List.of(balance(leaver, leaveType, "EL", "9.00", true)));
        SettlementResponse approved = settlementService.approve(id);
        assertThat(approved.status()).isEqualTo(SettlementStatus.APPROVED);
        assertThat(line(approved, SettlementLineCode.LEAVE_ENCASHMENT).amount()).isEqualByComparingTo("8000.00");
    }

    @Test
    @DisplayName("F-6: the gratuity record keeps the amount the settlement paid, not only the calculated one")
    void gratuityRecordKeepsThePaidAmount() throws Exception {
        UUID leaver = seedLeaver("FNF-26");
        SettlementResponse started = settlementService.start(request(leaver, false));
        UUID id = started.id();
        SettlementResponse.Line gratuity = line(started, SettlementLineCode.GRATUITY);
        assertThat(gratuity.amount()).isGreaterThan(new BigDecimal("100000"));
        settlementService.updateLine(
                id,
                gratuity.id(),
                new SettlementLineUpdateRequest(null, new BigDecimal("100000"), "Agreed in the exit letter"));

        SettlementResponse approved = settlementService.approve(id);
        UUID record = approved.gratuitySettlementId();
        assertThat(gratuityService.getSettlement(record).paidAmount()).isNull();
        payRunService.lock(approved.payRunId());
        assertThat(worker.computeNow(approved.payRunId()).status()).isEqualTo(PayRunStatus.COMPUTED);
        payRunService.approve(approved.payRunId());
        payRunService.pay(
                approved.payRunId(), payRunService.get(approved.payRunId()).payDate());

        assertThat(gratuityService.getSettlement(record).status()).isEqualTo(GratuitySettlementStatus.PAID);
        assertThat(gratuityService.getSettlement(record).paidAmount()).isEqualByComparingTo("100000.00");
        assertThat(gratuityService.getSettlement(record).grossGratuityPayable())
                .isEqualByComparingTo(gratuity.draftedAmount());
    }

    // ── fixtures

    /** An active TDS record of 1,20,000 for the year from April 2025, so the monthly run deducts tax. */
    private void recordTds(UUID employee) {
        tdsService.record(
                employee,
                "2025-2026",
                new TdsFigures(
                        TaxRegime.NEW,
                        new BigDecimal("1200000.00"),
                        new BigDecimal("1000000.00"),
                        new BigDecimal("120000.00"),
                        "2025-04",
                        null,
                        "Initial tax record"));
    }

    private List<org.assertj.core.groups.Tuple> skipReasons(UUID runId) {
        return payRunService.employees(runId, InclusionStatus.SKIPPED, PageRequest.of(0, 20)).getContent().stream()
                .map(row -> tuple(row.employeeId(), row.skipReason()))
                .toList();
    }

    private EmployeePayRunResponse row(UUID runId, UUID employee) {
        return payRunService.employees(runId, null, PageRequest.of(0, 20)).getContent().stream()
                .filter(row -> row.employeeId().equals(employee))
                .findFirst()
                .orElseThrow();
    }

    /** The TDS line amounts of one employee on one run, at two decimals. */
    private List<BigDecimal> tdsLines(UUID runId, UUID employee) {
        return payRunService.lines(runId, employee).lines().stream()
                .filter(row -> "TDS".equals(row.componentCode()))
                .map(row -> row.amount().setScale(2, RoundingMode.HALF_UP))
                .toList();
    }

    private static LeaveBalanceResponse balance(
            UUID employee, UUID leaveType, String code, String remaining, boolean encashable) {
        BigDecimal days = new BigDecimal(remaining);
        return new LeaveBalanceResponse(
                employee,
                leaveType,
                code,
                code + " leave",
                "2025",
                days,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                days,
                null,
                null,
                false,
                BigDecimal.ZERO,
                days,
                encashable);
    }

    @Test
    @DisplayName("W-103.4: the exit-facts endpoint answers the confirmed exit or 204; start fills its empty fields"
            + " from the exit and the statement says so; a sent value wins")
    void prefillFromTheExit() throws Exception {
        UUID leaver = seedLeaver("FNF-EXIT");
        UUID nobody = seedLeaver("FNF-NOEXIT");
        com.infinevo.core.exit.ExitSummary exit = new com.infinevo.core.exit.ExitSummary(
                UUID.randomUUID(),
                com.infinevo.core.exit.ExitReason.RESIGNATION,
                NOTICE_GIVEN,
                LAST_DAY,
                60,
                1,
                LocalDate.of(2025, 7, 24));
        SettlementServiceImpl impl = org.springframework.test.util.AopTestUtils.getTargetObject(settlementService);
        impl.setExitFacts((tenantId, employeeId) -> TENANT_A.equals(tenantId) && leaver.equals(employeeId)
                ? java.util.Optional.of(exit)
                : java.util.Optional.empty());
        try {
            mvc.perform(get(BASE + "/exit-facts").param("employeeId", leaver.toString()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.lastWorkingDay").value(LAST_DAY.toString()))
                    .andExpect(jsonPath("$.reason").value("RESIGNATION"))
                    .andExpect(jsonPath("$.clearancePending").value(1));
            mvc.perform(get(BASE + "/exit-facts").param("employeeId", nobody.toString()))
                    .andExpect(status().isNoContent());

            // Preview with only the employee: every header field comes from the exit, nothing is saved.
            mvc.perform(post(BASE + "/preview")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"employeeId\":\"" + leaver + "\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.lastWorkingDay").value(LAST_DAY.toString()))
                    .andExpect(jsonPath("$.noticeGivenOn").value(NOTICE_GIVEN.toString()))
                    .andExpect(jsonPath("$.reason").value("RESIGNATION"))
                    .andExpect(jsonPath("$.requiredNoticeDays").value(60))
                    .andExpect(jsonPath("$.notes[0]").value("Filled from the exit confirmed on 24 July 2025."));
            assertThat(count("SELECT count(*) FROM payroll.fnf_settlement")).isZero();

            // Start: the reason sent wins; the rest is filled.
            mvc.perform(post(BASE)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"employeeId\":\"" + leaver + "\",\"reason\":\"RETIREMENT\"}"))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.lastWorkingDay").value(LAST_DAY.toString()))
                    .andExpect(jsonPath("$.reason").value("RETIREMENT"))
                    .andExpect(jsonPath("$.noticeGivenOn").value(NOTICE_GIVEN.toString()));

            // No exit and no last day: still the 400 it always was.
            mvc.perform(post(BASE + "/preview")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"employeeId\":\"" + nobody + "\"}"))
                    .andExpect(status().isBadRequest());
        } finally {
            impl.setExitFacts(null);
        }
    }

    private UUID seedLeaver(String number) throws SQLException {
        UUID employee = PayRunTestSchema.insertEmployee(TENANT_A, number, JOINED, "ACTIVE", null);
        PayRunTestSchema.insertBank(TENANT_A, employee);
        // W-125.4: a valid PAN, so the year's tax is the slab tax and not the 20% no-PAN floor.
        PayrollTestSchema.setPan(TENANT_A, employee, "ABCDE1234F");
        UUID salary = PayRunTestSchema.insertSalary(TENANT_A, employee, LocalDate.of(2025, 4, 1));
        PayRunTestSchema.insertStructureLine("employee_earning", TENANT_A, salary, basic, "30000.0000", null);
        PayRunTestSchema.insertStructureLine("employee_earning", TENANT_A, salary, hra, "15000.0000", null);
        PayRunTestSchema.insertStructureLine("employee_earning", TENANT_A, salary, special, "15000.0000", null);
        PayrollTestApp.TEST_LEAVE_BALANCES.put(
                employee, List.of(balance(employee, "EL", "12.00", true), balance(employee, "SL", "5.00", false)));
        PayrollTestApp.TEST_NOTICE_DAYS.put(employee, 60);
        return employee;
    }

    private static LeaveBalanceResponse balance(UUID employee, String code, String remaining, boolean encashable) {
        BigDecimal days = new BigDecimal(remaining);
        return new LeaveBalanceResponse(
                employee,
                UUID.randomUUID(),
                code,
                code + " leave",
                "2025",
                days,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                days,
                null,
                null,
                false,
                BigDecimal.ZERO,
                days,
                encashable);
    }

    private static SettlementRequest request(UUID employee, boolean salaryHeld) {
        return new SettlementRequest(employee, LAST_DAY, NOTICE_GIVEN, SettlementReason.RESIGNATION, null, salaryHeld);
    }

    private String body(Object request) throws Exception {
        return mapper.writeValueAsString(request);
    }

    private static SettlementResponse.Line line(SettlementResponse response, SettlementLineCode code) {
        return response.lines().stream()
                .filter(line -> line.code() == code)
                .findFirst()
                .orElseThrow(() -> new AssertionError("no " + code + " line in " + response.lines()));
    }

    private static int count(String sql) throws SQLException {
        try (Connection conn = PayrollTestSchema.migrationConnection();
                PreparedStatement ps = conn.prepareStatement(sql);
                ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private static String employeeStatus(UUID employee) throws SQLException {
        try (Connection conn = PayrollTestSchema.migrationConnection();
                PreparedStatement ps = conn.prepareStatement("SELECT status FROM core.employee WHERE id = ?")) {
            ps.setObject(1, employee);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getString(1);
            }
        }
    }

    /** Rows of a settlement table as the application user sees them with this tenant bound. */
    private static int countAs(UUID tenant, String table) throws SQLException {
        try (Connection conn = PayrollTestSchema.appConnection()) {
            PayrollTestSchema.bindTenant(conn, tenant);
            try (PreparedStatement ps = conn.prepareStatement("SELECT count(*) FROM payroll." + table);
                    ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            } finally {
                PayrollTestSchema.clearTenant(conn);
            }
        }
    }
}
