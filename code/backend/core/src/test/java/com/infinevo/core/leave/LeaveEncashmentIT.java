package com.infinevo.core.leave;

import static com.infinevo.core.leave.LeaveTestSchema.TENANT_A;
import static org.assertj.core.api.Assertions.assertThat;

import com.infinevo.shared.tenant.TenantContext;
import com.infinevo.shared.test.AbstractIntegrationTest;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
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

/**
 * W-90 — leave days encashed in a final settlement come off the balance: one {@code core.leave_consumption}
 * row per reference and allocation (V286), capped at the balance, with no loss of pay and no pay input.
 *
 * <p>The allocation holds 18 days and 5 carried forward that expire on 31 March, under a policy that marks
 * leave beyond the balance as loss of pay - which an encashment must never do.
 */
@SpringBootTest(classes = LeaveTestApp.class)
@org.springframework.test.context.ContextConfiguration(
        initializers = com.infinevo.shared.test.PostgresTestContainerInitializer.class)
class LeaveEncashmentIT extends AbstractIntegrationTest {

    /** The leave year in progress, as in {@code LeaveCarryForwardExpiryIT}. */
    private static final int YEAR = LocalDate.now(java.time.ZoneOffset.UTC).getYear();

    private static final LocalDate LAST_DAY = LocalDate.of(YEAR, 3, 15);
    private static final String REF = "fnf:" + UUID.randomUUID();

    @Autowired
    private LeaveTypeService leaveTypeService;

    @Autowired
    private LeaveAllocationRepository allocationRepository;

    @Autowired
    private LeaveBalanceService balanceService;

    @Autowired
    private LeaveConsumptionService consumptionService;

    private UUID employeeId;
    private UUID leaveTypeId;
    private UUID allocationId;

    @BeforeAll
    static void applySchema() throws Exception {
        LeaveTestSchema.apply();
    }

    @AfterAll
    static void cleanUp() throws SQLException {
        LeaveTestSchema.clearAll();
    }

    @BeforeEach
    void seed() throws Exception {
        TenantContext.clear();
        LeaveTestSchema.seedTenants();
        LeaveTestSchema.clearAll();

        TenantContext.set(TENANT_A);
        employeeId = LeaveTestSchema.insertEmployee(TENANT_A, "EMP-01", "Charlie", "charlie@acme.com");

        LeaveTypeResponse type = leaveTypeService.createLeaveType(
                new LeaveTypeRequest("Earned Leave", "EL", true, LeaveUnit.DAYS, true, LocalDate.of(YEAR, 1, 1), null));
        leaveTypeId = type.id();

        LeavePolicyResponse policy = leaveTypeService.setPolicy(
                leaveTypeId,
                new LeavePolicyRequest(
                        BigDecimal.valueOf(18),
                        false,
                        null,
                        null,
                        false,
                        null,
                        true,
                        BigDecimal.valueOf(10),
                        3,
                        false,
                        null,
                        null,
                        false,
                        false,
                        ExceedBalanceMode.MARK_AS_LOP,
                        null,
                        false,
                        null,
                        null,
                        LocalDate.of(YEAR, 1, 1),
                        List.of()));

        LeaveAllocation allocation = new LeaveAllocation(
                TENANT_A,
                employeeId,
                leaveTypeId,
                String.valueOf(YEAR),
                LocalDate.of(YEAR, 1, 1),
                LocalDate.of(YEAR, 12, 31),
                BigDecimal.valueOf(18),
                BigDecimal.ZERO,
                BigDecimal.valueOf(5),
                LocalDate.of(YEAR, 3, 31),
                BigDecimal.ONE,
                policy.id());
        allocationId = allocationRepository.save(allocation).getId();
    }

    @AfterEach
    void unbind() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("encashed days come off the balance: one row with the reference, no leave request, dated the last day")
    void encashmentReducesTheBalance() throws SQLException {
        LeaveEncashmentResult result = consumptionService.recordEncashment(
                TENANT_A, employeeId, leaveTypeId, new BigDecimal("6.5"), LAST_DAY, REF);

        assertThat(result.requestedDays()).isEqualByComparingTo("6.50");
        assertThat(result.consumedDays()).isEqualByComparingTo("6.50");
        assertThat(result.alreadyRecorded()).isFalse();

        LeaveBalanceResponse balance =
                balanceService.getBalance(employeeId, leaveTypeId, LAST_DAY).orElseThrow();
        assertThat(balance.consumedDays()).isEqualByComparingTo("6.50");
        assertThat(balance.remainingDays()).isEqualByComparingTo("16.50"); // 18 + 5 - 6.5

        assertThat(rows(REF))
                .containsExactly(allocationId + "|null|6.50|" + LAST_DAY + "|" + monthOf(LAST_DAY) + "|null");
        assertThat(count("core.leave_monthly_lop")).isZero();
        assertThat(count("core.pay_input")).isZero();
    }

    @Test
    @DisplayName("the same reference again writes nothing and answers with the days it holds")
    void repeatIsANoOp() throws SQLException {
        consumptionService.recordEncashment(TENANT_A, employeeId, leaveTypeId, new BigDecimal("6"), LAST_DAY, REF);

        LeaveEncashmentResult again = consumptionService.recordEncashment(
                TENANT_A, employeeId, leaveTypeId, new BigDecimal("9"), LAST_DAY, REF);

        assertThat(again.alreadyRecorded()).isTrue();
        assertThat(again.consumedDays()).isEqualByComparingTo("6.00");
        assertThat(LeaveTestSchema.visibleLeaveConsumptionCount(TENANT_A)).isEqualTo(1);
        assertThat(balanceService
                        .getBalance(employeeId, leaveTypeId, LAST_DAY)
                        .orElseThrow()
                        .remainingDays())
                .isEqualByComparingTo("17.00");
    }

    @Test
    @DisplayName("more days than the balance holds: capped, the balance ends at zero, no loss of pay, no pay input")
    void cappedAtTheBalance() throws SQLException {
        LeaveEncashmentResult result = consumptionService.recordEncashment(
                TENANT_A, employeeId, leaveTypeId, new BigDecimal("40"), LAST_DAY, REF);

        assertThat(result.requestedDays()).isEqualByComparingTo("40.00");
        assertThat(result.consumedDays()).isEqualByComparingTo("23.00");
        assertThat(balanceService
                        .getBalance(employeeId, leaveTypeId, LAST_DAY)
                        .orElseThrow()
                        .remainingDays())
                .isEqualByComparingTo("0.00");
        // After the carried days expire they still count against the encashment dated before the expiry.
        assertThat(balanceService
                        .getBalance(employeeId, leaveTypeId, LocalDate.of(YEAR, 4, 1))
                        .orElseThrow()
                        .remainingDays())
                .isEqualByComparingTo("0.00");
        assertThat(count("core.leave_monthly_lop")).isZero();
        assertThat(count("core.pay_input")).isZero();

        // Nothing left: a second encashment under another reference takes nothing and writes nothing.
        LeaveEncashmentResult second = consumptionService.recordEncashment(
                TENANT_A, employeeId, leaveTypeId, BigDecimal.ONE, LAST_DAY, "fnf:" + UUID.randomUUID());
        assertThat(second.consumedDays()).isEqualByComparingTo("0.00");
        assertThat(second.alreadyRecorded()).isFalse();
        assertThat(LeaveTestSchema.visibleLeaveConsumptionCount(TENANT_A)).isEqualTo(1);
    }

    @Test
    @DisplayName("no allocation of the leave type on the day: nothing is taken and nothing is created")
    void noAllocationTakesNothing() throws SQLException {
        LeaveEncashmentResult result = consumptionService.recordEncashment(
                TENANT_A, employeeId, UUID.randomUUID(), new BigDecimal("3"), LAST_DAY, REF);

        assertThat(result.consumedDays()).isEqualByComparingTo("0.00");
        assertThat(LeaveTestSchema.visibleLeaveConsumptionCount(TENANT_A)).isZero();
        assertThat(LeaveTestSchema.visibleLeaveAllocationCount(TENANT_A)).isEqualTo(1);
    }

    @Test
    @DisplayName("V286: the database itself refuses a second live row for one reference and allocation")
    void uniqueIndexRefusesASecondRow() throws SQLException {
        consumptionService.recordEncashment(TENANT_A, employeeId, leaveTypeId, new BigDecimal("2"), LAST_DAY, REF);

        try (Connection conn = LeaveTestSchema.appConnection()) {
            conn.setAutoCommit(false);
            LeaveTestSchema.bindTenant(conn, TENANT_A);
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO core.leave_consumption (tenant_id, employee_id, allocation_id, consumed_days,"
                            + " consumed_on, period, source_ref) VALUES (?, ?, ?, 1, ?, ?, ?)")) {
                ps.setObject(1, TENANT_A);
                ps.setObject(2, employeeId);
                ps.setObject(3, allocationId);
                ps.setObject(4, LAST_DAY);
                ps.setString(5, monthOf(LAST_DAY));
                ps.setString(6, REF);
                org.assertj.core.api.Assertions.assertThatThrownBy(ps::executeUpdate)
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("uk_leave_consumption_source_ref");
            } finally {
                conn.rollback();
            }
        }
    }

    private static String monthOf(LocalDate date) {
        return java.time.YearMonth.from(date).toString();
    }

    /** allocation | leave request | days | consumed on | period | reverses, for the live rows of a reference. */
    private static List<String> rows(String sourceRef) throws SQLException {
        try (Connection conn = LeaveTestSchema.appConnection()) {
            conn.setAutoCommit(false);
            try {
                LeaveTestSchema.bindTenant(conn, TENANT_A);
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT allocation_id, leave_request_id, consumed_days, consumed_on, period, reverses_id"
                                + " FROM core.leave_consumption WHERE source_ref = ? ORDER BY created_at")) {
                    ps.setString(1, sourceRef);
                    try (ResultSet rs = ps.executeQuery()) {
                        List<String> out = new java.util.ArrayList<>();
                        while (rs.next()) {
                            out.add(rs.getString(1) + "|" + rs.getString(2) + "|" + rs.getBigDecimal(3) + "|"
                                    + rs.getDate(4).toLocalDate() + "|" + rs.getString(5) + "|" + rs.getString(6));
                        }
                        return out;
                    }
                }
            } finally {
                conn.rollback();
            }
        }
    }

    private static int count(String table) throws SQLException {
        try (Connection conn = LeaveTestSchema.appConnection()) {
            conn.setAutoCommit(false);
            try {
                LeaveTestSchema.bindTenant(conn, TENANT_A);
                try (Statement stmt = conn.createStatement();
                        ResultSet rs = stmt.executeQuery("SELECT count(*) FROM " + table)) {
                    rs.next();
                    return rs.getInt(1);
                }
            } finally {
                conn.rollback();
            }
        }
    }
}
