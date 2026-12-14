package com.infinevo.hrms.exit;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.infinevo.core.approval.ApprovalStep;
import com.infinevo.core.approval.ApprovalStepRepository;
import com.infinevo.core.employee.Employee;
import com.infinevo.core.employee.EmployeeRepository;
import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmploymentStatus;
import com.infinevo.core.notification.NotificationService;
import com.infinevo.core.org.ReportingLineService;
import com.infinevo.hrms.attendance.HrmsAttendanceTestSchema;
import com.infinevo.hrms.project.HrmsProjectTestSchema;
import com.infinevo.hrms.project.HrmsTestApp;
import com.infinevo.shared.entitlement.PlatformModule;
import com.infinevo.shared.tenant.TenantContext;
import com.infinevo.shared.test.AbstractIntegrationTest;
import com.infinevo.shared.test.PostgresTestContainerInitializer;
import com.infinevo.shared.test.RedisTestContainerInitializer;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Shared set-up for the W-103 integration tests, against the real database with the approval engine real: a
 * resignation starts a real {@code EXIT} instance, a decision in the inbox runs the real
 * {@link ExitApprovalOutcomeHandler} after commit, and permissions come from the real role grants of {@code V289}.
 * The reporting line is the test application's stand-in, stubbed so the leaver reports to {@code manager}.
 *
 * <p>The configuration is {@code RegularizationItSupport}'s, so the two share one application context. The clock
 * is fixed at 10 November 2026, 11:30 in India; the leaver joined on 1 April 2022 and has a 30-day notice period.
 */
@SpringBootTest(classes = HrmsTestApp.class, properties = "spring.datasource.hikari.maximum-pool-size=6")
@AutoConfigureMockMvc
@ContextConfiguration(
        initializers = {
            PostgresTestContainerInitializer.class,
            HrmsAttendanceTestSchema.Initializer.class,
            RedisTestContainerInitializer.class
        })
abstract class ExitItSupport extends AbstractIntegrationTest {

    protected static final Instant NOW = Instant.parse("2026-11-10T06:00:00Z");
    protected static final LocalDate TODAY = LocalDate.of(2026, 11, 10);
    protected static final LocalDate JOINED = LocalDate.of(2022, 4, 1);
    protected static final int NOTICE_DAYS = 30;
    /** Today plus the notice period. */
    protected static final LocalDate SUGGESTED = TODAY.plusDays(NOTICE_DAYS);

    protected static final String EXITS = "/api/v1/hrms/exits";
    protected static final String ME = "/api/v1/me/exit";

    @Autowired
    protected MockMvc mvc;

    @Autowired
    protected ApprovalStepRepository steps;

    @Autowired
    protected ReportingLineService reportingLineService;

    @Autowired
    protected NotificationService notificationService;

    @Autowired
    protected EmployeeRepository employeeRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    protected final ObjectMapper json = new ObjectMapper();

    protected UUID tenant;
    protected UUID leaverId;
    protected UUID leaverSub;
    protected UUID managerId;
    protected UUID managerSub;
    protected UUID hrSub;
    protected UUID hrEmployeeId;

    @BeforeEach
    void seedExit() throws SQLException {
        reset(reportingLineService, employeeRepository);
        reports.clear();
        clearInvocations(notificationService);
        HrmsTestApp.TERMINATIONS.clear();
        tenant = HrmsAttendanceTestSchema.insertTenant("Exit Tenant " + UUID.randomUUID());
        HrmsTestApp.ENTITLED.put(tenant, Set.of(PlatformModule.HRMS));

        leaverId = HrmsAttendanceTestSchema.insertEmployee(tenant, "EXIT-E-" + UUID.randomUUID());
        managerId = HrmsAttendanceTestSchema.insertEmployee(tenant, "EXIT-M-" + UUID.randomUUID());
        hrEmployeeId = HrmsAttendanceTestSchema.insertEmployee(tenant, "EXIT-H-" + UUID.randomUUID());
        leaverSub = UUID.randomUUID();
        managerSub = UUID.randomUUID();
        hrSub = UUID.randomUUID();
        HrmsAttendanceTestSchema.insertMember(tenant, leaverSub, "employee");
        HrmsAttendanceTestSchema.insertMemberWithActions(
                tenant, managerSub, "hrms.exit.approve", "core.approval.decide", "core.approval.read");
        HrmsAttendanceTestSchema.insertMember(tenant, hrSub, "hr");

        HrmsTestApp.EXTRA_EMPLOYEES.put(leaverId, employee(leaverId, "EXIT-E", EmploymentStatus.ACTIVE, null));
        HrmsTestApp.EXTRA_EMPLOYEES.put(managerId, employee(managerId, "EXIT-M", EmploymentStatus.ACTIVE, null));
        HrmsTestApp.NOTICE_DAYS.put(leaverId, NOTICE_DAYS);

        reportsTo(leaverId, managerId);
        // HR's user is linked to an employee, so HR can be told (the role, user, employee lookup).
        Employee hr = mock(Employee.class);
        when(hr.getId()).thenReturn(hrEmployeeId);
        when(hr.getStatus()).thenReturn(EmploymentStatus.ACTIVE);
        when(employeeRepository.findByTenantIdAndUserAccountIdAndDeletedFalse(eq(tenant), any()))
                .thenReturn(Optional.of(hr));
        when(employeeRepository.findIdsByTenantIdAndDeletedFalseAndStatusNotAndUserAccountIdIn(
                        eq(tenant), eq(EmploymentStatus.TERMINATED), any()))
                .thenReturn(List.of(hrEmployeeId));

        at(NOW);
        actAs(leaverId);
    }

    @AfterEach
    void cleanExit() {
        HrmsTestApp.ENTITLED.remove(tenant);
        HrmsTestApp.CURRENT_EMPLOYEE.remove();
        HrmsTestApp.CUSTOM_CLOCK.remove();
        HrmsTestApp.EXTRA_EMPLOYEES.remove(leaverId);
        HrmsTestApp.EXTRA_EMPLOYEES.remove(managerId);
        HrmsTestApp.NOTICE_DAYS.remove(leaverId);
        HrmsTestApp.SETTLEMENTS.remove(leaverId);
        HrmsTestApp.TERMINATIONS.clear();
        TenantContext.clear();
        reset(reportingLineService, employeeRepository);
    }

    /** Who reports to whom in this test, so the list's one direct-reports read agrees with the chain above. */
    private final java.util.Map<UUID, java.util.Set<UUID>> reports = new java.util.HashMap<>();

    protected void reportsTo(UUID employee, UUID manager) {
        Employee m = mock(Employee.class);
        when(m.getId()).thenReturn(manager);
        when(reportingLineService.chainAbove(eq(employee), any())).thenReturn(List.of(m));
        reports.values().forEach(set -> set.remove(employee));
        reports.computeIfAbsent(manager, k -> new java.util.LinkedHashSet<>()).add(employee);
        when(reportingLineService.directReportIds(any(), any()))
                .thenAnswer(inv -> List.copyOf(reports.getOrDefault(inv.getArgument(0), java.util.Set.of())));
    }

    protected static void at(Instant instant) {
        HrmsTestApp.CUSTOM_CLOCK.set(Clock.fixed(instant, ZoneOffset.UTC));
    }

    protected EmployeeResponse employee(UUID id, String number, EmploymentStatus status, LocalDate terminated) {
        return new EmployeeResponse(
                id,
                tenant,
                number,
                "Test",
                null,
                "Leaver",
                "MALE",
                JOINED,
                terminated,
                status,
                id + "@hrms.test",
                null,
                false,
                null,
                null,
                null,
                null,
                Instant.now(),
                Instant.now());
    }

    /** Makes {@code employee} the logged-in employee, as the test application's {@code EmployeeService} reports. */
    protected void actAs(UUID employee) {
        EmployeeResponse known = HrmsTestApp.EXTRA_EMPLOYEES.get(employee);
        HrmsTestApp.CURRENT_EMPLOYEE.set(
                known != null ? known : employee(employee, "E-" + employee, EmploymentStatus.ACTIVE, null));
    }

    protected MockHttpServletRequestBuilder authed(MockHttpServletRequestBuilder builder, UUID sub) {
        return builder.header("X-Tenant-ID", tenant.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .with(jwt().jwt(j -> j.subject(sub.toString()).claim("email", sub + "@hrms.test")));
    }

    protected JsonNode read(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString());
    }

    /** The leaver resigns with this last day (null: the suggested one) and returns the exit. */
    protected JsonNode resign(LocalDate lastDay) throws Exception {
        actAs(leaverId);
        String body = lastDay == null ? "{}" : "{\"lastWorkingDay\":\"" + lastDay + "\",\"note\":\"Moving city\"}";
        return read(mvc.perform(authed(post(ME), leaverSub).content(body))
                .andExpect(status().isCreated())
                .andReturn());
    }

    /** HR confirms the exit with the last day on it. */
    protected JsonNode confirm(UUID exitId) throws Exception {
        return read(mvc.perform(
                        authed(post(EXITS + "/" + exitId + "/confirm"), hrSub).content("{}"))
                .andExpect(status().isOk())
                .andReturn());
    }

    /** The manager agrees on the exit page with the day as it stands. */
    protected JsonNode agree(UUID exitId) throws Exception {
        actAs(managerId);
        JsonNode body = read(mvc.perform(authed(post(EXITS + "/" + exitId + "/agree"), managerSub)
                        .content("{\"note\":\"Fine by me\"}"))
                .andExpect(status().isOk())
                .andReturn());
        actAs(leaverId);
        return body;
    }

    /** A confirmed resignation with the suggested last day. */
    protected UUID confirmedExit() throws Exception {
        UUID exitId = UUID.fromString(resign(null).get("id").asText());
        agree(exitId);
        confirm(exitId);
        return exitId;
    }

    /** The steps of an instance, read in a transaction under the tenant. */
    protected List<ApprovalStep> stepsOf(UUID instanceId) {
        TenantContext.set(tenant);
        try {
            return new TransactionTemplate(transactionManager)
                    .execute(status -> steps.findByTenantIdAndInstanceIdOrderByStepIndexAsc(tenant, instanceId));
        } finally {
            TenantContext.clear();
        }
    }

    protected String instanceStatus(UUID instanceId) throws SQLException {
        return text("SELECT status FROM core.approval_instance WHERE id = ?", instanceId);
    }

    protected String exitStatus(UUID exitId) throws SQLException {
        return text("SELECT status FROM hrms.employee_exit WHERE id = ?", exitId);
    }

    protected static String text(String sql, Object... params) throws SQLException {
        try (Connection conn = HrmsProjectTestSchema.migrationConnection();
                PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                ps.setObject(i + 1, params[i]);
            }
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    protected long count(String sql, Object... params) throws SQLException {
        return HrmsProjectTestSchema.count(sql, params);
    }
}
