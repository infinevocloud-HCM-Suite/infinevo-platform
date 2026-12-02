package com.infinevo.payroll.gratuity;

import static com.infinevo.payroll.PayrollTestSchema.TENANT_A;
import static com.infinevo.payroll.PayrollTestSchema.TENANT_B;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
import com.infinevo.payroll.PayrollTestApp;
import com.infinevo.payroll.PayrollTestSchema;
import com.infinevo.payroll.component.CalculationType;
import com.infinevo.payroll.component.Earning;
import com.infinevo.payroll.component.EarningRepository;
import com.infinevo.payroll.salary.EmployeeSalaryService;
import com.infinevo.payroll.salary.SalaryComponentItemRequest;
import com.infinevo.payroll.salary.SalaryVersionRequest;
import com.infinevo.shared.tenant.TenantContext;
import com.infinevo.shared.test.AbstractIntegrationTest;
import com.infinevo.shared.test.EnabledIfDockerAvailable;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalDate;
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
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * Integration tests for W-91 Gratuity estimation, REST controller, and settlement persistence.
 */
@SpringBootTest(classes = PayrollTestApp.class)
@EnabledIfDockerAvailable
class GratuityIT extends AbstractIntegrationTest {

    @Autowired
    private GratuityService gratuityService;

    @Autowired
    private EmployeeSalaryService employeeSalaryService;

    @Autowired
    private EarningRepository earningRepository;

    private final ObjectMapper mapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private MockMvc mvc;
    private UUID employeeId;

    @BeforeAll
    static void initSchema() throws Exception {
        PayrollTestSchema.apply();
        PayrollTestSchema.seedTenants();
    }

    @AfterAll
    static void cleanUp() throws SQLException {
        PayrollTestSchema.cleanTables();
    }

    @BeforeEach
    void setUp() throws SQLException {
        TenantContext.clear();
        PayrollTestSchema.cleanTables();

        TenantContext.set(TENANT_A);
        employeeId = UUID.randomUUID();
        seedEmployee(TENANT_A, employeeId, "EMP-GRAT-01", LocalDate.of(2020, 1, 1));

        Earning basic = new Earning(TENANT_A, "system");
        // Recognised as Basic by its earning type, not its code or name.
        basic.setCode("BSC");
        basic.setName("Basic Pay");
        basic.setEarningType("Basic");
        basic.setCalculationType(CalculationType.FLAT);
        basic.setIncludedInCtc(true);
        basic = earningRepository.saveAndFlush(basic);

        Earning da = new Earning(TENANT_A, "system");
        da.setCode("DA");
        da.setName("Dearness Allowance");
        da.setEarningType("ALLOWANCE");
        da.setCalculationType(CalculationType.FLAT);
        da.setIncludedInCtc(true);
        da = earningRepository.saveAndFlush(da);

        Earning special = new Earning(TENANT_A, "system");
        special.setCode("SPECIAL");
        special.setName("Special Allowance");
        special.setEarningType("ALLOWANCE");
        special.setCalculationType(CalculationType.FLAT);
        special.setIncludedInCtc(true);
        special = earningRepository.saveAndFlush(special);

        // A yearly bonus: not paid every month, so it is not part of the monthly gross.
        Earning bonus = new Earning(TENANT_A, "system");
        bonus.setCode("BONUS");
        bonus.setName("Annual Bonus");
        bonus.setEarningType("Bonus");
        bonus.setCalculationType(CalculationType.FLAT);
        bonus.setIncludedInCtc(true);
        bonus.setVariable(true);
        bonus.setEarningFrequency("Yearly");
        bonus = earningRepository.saveAndFlush(bonus);

        // Monthly: Basic 40,000 + DA 12,000 + Special 80,000 = gross 1,32,000; half the gross is 66,000.
        employeeSalaryService.create(
                employeeId,
                new SalaryVersionRequest(
                        new BigDecimal("1704000.00"),
                        LocalDate.of(2020, 1, 1),
                        "Initial salary",
                        List.of(
                                new SalaryComponentItemRequest(
                                        basic.getId(),
                                        CalculationType.FLAT,
                                        new BigDecimal("40000.00"),
                                        null,
                                        true,
                                        null,
                                        null),
                                new SalaryComponentItemRequest(
                                        da.getId(),
                                        CalculationType.FLAT,
                                        new BigDecimal("12000.00"),
                                        null,
                                        true,
                                        null,
                                        null),
                                new SalaryComponentItemRequest(
                                        special.getId(),
                                        CalculationType.FLAT,
                                        new BigDecimal("80000.00"),
                                        null,
                                        true,
                                        null,
                                        null),
                                new SalaryComponentItemRequest(
                                        bonus.getId(),
                                        CalculationType.FLAT,
                                        new BigDecimal("10000.00"),
                                        null,
                                        true,
                                        null,
                                        null)),
                        List.of(),
                        List.of()));

        mvc = MockMvcBuilders.standaloneSetup(new GratuityController(gratuityService))
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper))
                .build();
    }

    @AfterEach
    void tearDown() throws SQLException {
        TenantContext.clear();
        PayrollTestSchema.cleanTables();
    }

    private static final LocalDate LAST_DAY = LocalDate.of(2025, 8, 1); // 5y 7m 1d -> 6 years

    private String body(Object request) throws Exception {
        return mapper.writeValueAsString(request);
    }

    private UUID createSettlement() throws Exception {
        String createdJson = mvc.perform(post("/api/v1/payroll/gratuity/settlements")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(
                                new GratuitySettlementCreateRequest(employeeId, LAST_DAY, GratuityReason.RESIGNATION))))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        return UUID.fromString(mapper.readTree(createdJson).get("id").asText());
    }

    @Test
    @DisplayName(
            "Estimates on the default wage base, creates a record, reads it, refuses a second one, hides it from another tenant")
    void estimateCreateAndRetrieveSettlement() throws Exception {
        TenantContext.set(TENANT_A);

        String estimateJson = mvc.perform(post("/api/v1/payroll/gratuity/estimate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(new GratuityEstimateRequest(employeeId, LAST_DAY, GratuityReason.RESIGNATION))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eligible").value(true))
                .andExpect(jsonPath("$.completedYears").value(6))
                .andExpect(jsonPath("$.wageBase").value("BASIC_DA_MIN_HALF_GROSS"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        JsonNode estNode = mapper.readTree(estimateJson);
        assertThat(estNode.get("lastDrawnBasic").decimalValue()).isEqualByComparingTo("40000.00");
        assertThat(estNode.get("lastDrawnDa").decimalValue()).isEqualByComparingTo("12000.00");
        assertThat(estNode.get("monthlyGross").decimalValue()).isEqualByComparingTo("132000.00");
        // Basic + DA 52,000 is under half the gross, so 66,000 is used: 15 * 66000 * 6 / 26 = 228461.54
        assertThat(estNode.get("gratuityWage").decimalValue()).isEqualByComparingTo("66000.00");
        assertThat(estNode.get("calculatedAmount").decimalValue()).isEqualByComparingTo("228461.54");
        assertThat(estNode.get("grossGratuityPayable").decimalValue()).isEqualByComparingTo("228461.54");
        assertThat(estNode.get("taxExemptAmount").decimalValue()).isEqualByComparingTo("228461.54");
        assertThat(estNode.get("taxableAmount").decimalValue()).isEqualByComparingTo("0.00");

        UUID settlementId = createSettlement();

        mvc.perform(get("/api/v1/payroll/gratuity/settlements/{id}", settlementId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(settlementId.toString()))
                .andExpect(jsonPath("$.employeeId").value(employeeId.toString()))
                .andExpect(jsonPath("$.reason").value("RESIGNATION"))
                .andExpect(jsonPath("$.completedYears").value(6))
                .andExpect(jsonPath("$.grossGratuityPayable").value(228461.54));

        mvc.perform(get("/api/v1/payroll/gratuity/settlements").param("employeeId", employeeId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(settlementId.toString()));

        // A second live record is refused.
        mvc.perform(post("/api/v1/payroll/gratuity/settlements")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(
                                new GratuitySettlementCreateRequest(employeeId, LAST_DAY, GratuityReason.RESIGNATION))))
                .andExpect(status().isConflict());

        // Another tenant cannot read, list or cancel it.
        TenantContext.set(TENANT_B);
        mvc.perform(get("/api/v1/payroll/gratuity/settlements/{id}", settlementId))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/payroll/gratuity/settlements").param("employeeId", employeeId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(post("/api/v1/payroll/gratuity/settlements/{id}/cancel", settlementId))
                .andExpect(status().isNotFound());
        assertThatThrownBy(() -> gratuityService.getSettlement(settlementId))
                .isInstanceOf(GratuityNotFoundException.class);
    }

    @Test
    @DisplayName("A draft record can be cancelled and replaced; a cancelled one cannot be cancelled again")
    void cancelThenRecreate() throws Exception {
        TenantContext.set(TENANT_A);
        UUID first = createSettlement();

        mvc.perform(post("/api/v1/payroll/gratuity/settlements/{id}/cancel", first))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        mvc.perform(post("/api/v1/payroll/gratuity/settlements/{id}/cancel", first))
                .andExpect(status().isConflict());

        UUID second = createSettlement();
        assertThat(second).isNotEqualTo(first);
        mvc.perform(get("/api/v1/payroll/gratuity/settlements").param("employeeId", employeeId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    @DisplayName("The company setting switches the wage base for that company only")
    void companySettingChangesWageBase() throws Exception {
        TenantContext.set(TENANT_A);
        mvc.perform(get("/api/v1/payroll/gratuity/setting"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.wageBase").value("BASIC_DA_MIN_HALF_GROSS"));

        mvc.perform(put("/api/v1/payroll/gratuity/setting")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(new GratuitySettingRequest(GratuityWageBase.BASIC_DA))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.wageBase").value("BASIC_DA"));

        // 15 * 52000 * 6 / 26 = 180000.00
        mvc.perform(post("/api/v1/payroll/gratuity/estimate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(new GratuityEstimateRequest(employeeId, LAST_DAY, GratuityReason.RESIGNATION))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.wageBase").value("BASIC_DA"))
                .andExpect(jsonPath("$.gratuityWage").value(52000.0))
                .andExpect(jsonPath("$.calculatedAmount").value(180000.0));

        mvc.perform(put("/api/v1/payroll/gratuity/setting")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());

        TenantContext.set(TENANT_B);
        mvc.perform(get("/api/v1/payroll/gratuity/setting"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.wageBase").value("BASIC_DA_MIN_HALF_GROSS"));
    }

    @Test
    @DisplayName(
            "No record is made for an employee who does not qualify; bad input is a 400, an unknown employee a 404")
    void refusesWhenNothingIsPayable() throws Exception {
        TenantContext.set(TENANT_A);
        LocalDate fourYears = LocalDate.of(2024, 3, 31); // 4y 3m

        mvc.perform(post("/api/v1/payroll/gratuity/estimate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(new GratuityEstimateRequest(employeeId, fourYears, GratuityReason.RESIGNATION))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eligible").value(false))
                .andExpect(jsonPath("$.grossGratuityPayable").value(0.0));

        mvc.perform(post("/api/v1/payroll/gratuity/settlements")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(new GratuitySettlementCreateRequest(
                                employeeId, fourYears, GratuityReason.RESIGNATION))))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/api/v1/payroll/gratuity/estimate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(new GratuityEstimateRequest(employeeId, null, null))))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/api/v1/payroll/gratuity/estimate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(new GratuityEstimateRequest(
                                employeeId, LocalDate.of(2019, 12, 31), GratuityReason.RESIGNATION))))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/api/v1/payroll/gratuity/estimate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(
                                new GratuityEstimateRequest(UUID.randomUUID(), LAST_DAY, GratuityReason.RESIGNATION))))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("W-90.3: a settlement marks its gratuity record paid, or cancels it; both are safe to repeat, a paid"
            + " record is never cancelled and a cancelled one never paid, and another tenant gets a 404")
    void settlementMovesTheRecord() throws Exception {
        TenantContext.set(TENANT_A);
        UUID paidId = createSettlement();

        assertThat(gratuityService.markPaid(paidId).status()).isEqualTo(GratuitySettlementStatus.PAID);
        assertThat(gratuityService.markPaid(paidId).status()).isEqualTo(GratuitySettlementStatus.PAID);
        assertThatThrownBy(() -> gratuityService.cancelForSettlement(paidId))
                .isInstanceOf(GratuityConflictException.class);
        assertThat(gratuityService.getSettlement(paidId).status()).isEqualTo(GratuitySettlementStatus.PAID);

        // A second employee: the first one's paid record is still live.
        UUID other = UUID.randomUUID();
        seedEmployee(TENANT_A, other, "EMP-GRAT-02", LocalDate.of(2020, 1, 1));
        Earning basicTwo = new Earning(TENANT_A, "system");
        basicTwo.setCode("BSC2");
        basicTwo.setName("Basic Pay Two");
        basicTwo.setEarningType("Basic");
        basicTwo.setCalculationType(CalculationType.FLAT);
        basicTwo.setIncludedInCtc(true);
        basicTwo = earningRepository.saveAndFlush(basicTwo);
        employeeSalaryService.create(
                other,
                new SalaryVersionRequest(
                        new BigDecimal("480000.00"),
                        LocalDate.of(2020, 1, 1),
                        "Initial salary",
                        List.of(new SalaryComponentItemRequest(
                                basicTwo.getId(),
                                CalculationType.FLAT,
                                new BigDecimal("40000.00"),
                                null,
                                true,
                                null,
                                null)),
                        List.of(),
                        List.of()));
        UUID cancelledId = gratuityService
                .createSettlement(new GratuitySettlementCreateRequest(other, LAST_DAY, GratuityReason.RESIGNATION))
                .id();
        assertThat(gratuityService.cancelForSettlement(cancelledId).status())
                .isEqualTo(GratuitySettlementStatus.CANCELLED);
        assertThat(gratuityService.cancelForSettlement(cancelledId).status())
                .isEqualTo(GratuitySettlementStatus.CANCELLED);
        assertThatThrownBy(() -> gratuityService.markPaid(cancelledId)).isInstanceOf(GratuityConflictException.class);

        TenantContext.set(TENANT_B);
        assertThatThrownBy(() -> gratuityService.markPaid(paidId)).isInstanceOf(GratuityNotFoundException.class);
        assertThatThrownBy(() -> gratuityService.cancelForSettlement(paidId))
                .isInstanceOf(GratuityNotFoundException.class);
    }

    private static void seedEmployee(UUID tenantId, UUID employeeId, String code, LocalDate joiningDate)
            throws SQLException {
        try (Connection conn = PayrollTestSchema.migrationConnection();
                PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO core.employee (id, tenant_id, employee_number, first_name, last_name, work_email, date_of_joining, status) "
                                + "VALUES (?, ?, ?, 'Gratuity', 'Employee', ?, ?, 'ACTIVE') ON CONFLICT DO NOTHING")) {
            ps.setObject(1, employeeId);
            ps.setObject(2, tenantId);
            ps.setString(3, code);
            ps.setString(4, code.toLowerCase() + "@example.com");
            ps.setObject(5, joiningDate);
            ps.executeUpdate();
        }
    }
}
