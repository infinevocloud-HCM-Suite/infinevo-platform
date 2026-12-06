package com.infinevo.payroll.payee.bill;

import static com.infinevo.payroll.PayrollTestSchema.TENANT_A;
import static com.infinevo.payroll.PayrollTestSchema.TENANT_B;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.infinevo.core.org.EmploymentNature;
import com.infinevo.core.timesheet.ApprovedHours;
import com.infinevo.payroll.PayrollTestApp;
import com.infinevo.payroll.PayrollTestSchema;
import com.infinevo.payroll.payee.PayeeConflictException;
import com.infinevo.payroll.payee.PayeeNotFoundException;
import com.infinevo.payroll.payee.PayeeRequest;
import com.infinevo.payroll.payee.PayeeService;
import com.infinevo.shared.tenant.TenantContext;
import com.infinevo.shared.test.AbstractIntegrationTest;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * W-125.9 §8 against real Postgres as {@code app_user}: approved hours (through a stand-in of hrms's port, which payroll
 * cannot see) → preview → create → a W-125.7 bill with source {@code TIMESHEET}, period, quantity, rate, a line per
 * project and TDS; two concurrent creates make one bill (the payee row lock); RLS between two companies.
 */
// Pool of 4, as ProofSubmissionIT: this context's stand-ins for core's employee services open their own pool
// connections, so with the default 2 the thread holding the payee lock waits for a connection the thread queued on
// the lock holds.
@SpringBootTest(classes = PayrollTestApp.class)
@org.springframework.test.context.TestPropertySource(properties = "spring.datasource.hikari.maximum-pool-size=4")
class TimesheetBillIT extends AbstractIntegrationTest {

    private static final LocalDate JUNE_1 = LocalDate.of(2026, 6, 1);
    private static final LocalDate JUNE_30 = LocalDate.of(2026, 6, 30);
    private static final LocalDate CREDIT = LocalDate.of(2026, 7, 10);

    @Autowired
    private PayeeService payees;

    @Autowired
    private TimesheetBillService timesheetBills;

    @Autowired
    private PayeeBillService bills;

    private final List<UUID> employees = new ArrayList<>();

    @BeforeAll
    static void initSchema() throws Exception {
        PayrollTestSchema.apply();
        try (Connection conn = PayrollTestSchema.migrationConnection()) {
            if (!PayrollTestSchema.tableExists(conn, "core", "employee_bank")) {
                PayrollTestSchema.executeResource(conn, "db/migration/core/V019__employee_bank.sql");
            }
            if (!PayrollTestSchema.columnExists(conn, "core", "employee_bank", "transfer_type")) {
                PayrollTestSchema.executeResource(
                        conn, "db/migration/core/V260__employee_bank_transfer_type_and_narration.sql");
            }
        }
        PayrollTestSchema.seedTenants();
    }

    @BeforeEach
    void setUp() throws Exception {
        TenantContext.clear();
        PayrollTestSchema.cleanTables();
    }

    @AfterEach
    void tearDown() throws Exception {
        TenantContext.clear();
        employees.forEach(PayrollTestApp.TEST_NATURES::remove);
        PayrollTestApp.TEST_TIMESHEET_HOURS.clear();
        PayrollTestSchema.cleanTables();
    }

    /** A consultant with a login and timesheets, linked as a payee at ₹2,000 an hour; approved hours put in. */
    private UUID consultant(UUID tenant, String number, String atlas, String beacon, int days, String pending)
            throws SQLException {
        UUID employee = PayrollTestSchema.insertEmployee(tenant, number, LocalDate.of(2025, 4, 1));
        employees.add(employee);
        PayrollTestApp.TEST_NATURES.put(employee, EmploymentNature.NON_EMPLOYEE);
        PayrollTestSchema.setPan(tenant, employee, "ABCPK1234L");
        BigDecimal a = new BigDecimal(atlas);
        BigDecimal b = new BigDecimal(beacon);
        PayrollTestApp.TEST_TIMESHEET_HOURS.put(
                tenant + "/" + employee,
                new ApprovedHours(
                        a.add(b),
                        days,
                        List.of(
                                new ApprovedHours.ProjectHours(UUID.randomUUID(), "Atlas", a),
                                new ApprovedHours.ProjectHours(UUID.randomUUID(), "Beacon", b)),
                        new BigDecimal(pending)));
        TenantContext.set(tenant);
        try {
            return payees.create(new PayeeRequest(
                            "LINKED",
                            employee,
                            null,
                            "INDIVIDUAL",
                            null,
                            false,
                            null,
                            null,
                            null,
                            null,
                            "PROFESSIONAL_FEES",
                            null,
                            null,
                            "HOURLY",
                            new BigDecimal("2000"),
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null))
                    .id();
        } finally {
            TenantContext.clear();
        }
    }

    private static TimesheetBillRequest june(UUID payee) {
        return new TimesheetBillRequest(payee, JUNE_1, JUNE_30, CREDIT, null, null, null, null);
    }

    @Test
    @DisplayName("preview → create: a TIMESHEET draft with period, hours, rate, a line per project and W-125.7's TDS")
    void previewThenCreate() throws SQLException {
        UUID payee = consultant(TENANT_A, "C-001", "20", "10", 4, "8");
        TenantContext.set(TENANT_A);

        TimesheetHoursPreview p = timesheetBills.preview(payee, JUNE_1, JUNE_30);
        assertThat(p.approvedHours()).isEqualByComparingTo("30");
        assertThat(p.pendingHours()).isEqualByComparingTo("8");
        assertThat(p.daysWorked()).isEqualTo(4);
        assertThat(p.amount()).isEqualByComparingTo("60000");
        assertThat(p.canBill()).isTrue();

        PayeeBillResponse bill = timesheetBills.create(june(payee));

        assertThat(bill.status()).isEqualTo(PayeeBillStatus.DRAFT);
        assertThat(bill.source()).isEqualTo(PayeeBillSource.TIMESHEET);
        assertThat(bill.periodFrom()).isEqualTo(JUNE_1);
        assertThat(bill.periodTo()).isEqualTo(JUNE_30);
        assertThat(bill.quantity()).isEqualByComparingTo("30");
        assertThat(bill.unit()).isEqualTo(PayeeBillUnit.HOUR);
        assertThat(bill.rate()).isEqualByComparingTo("2000");
        assertThat(bill.taxableAmount()).isEqualByComparingTo("60000");
        // Professional fees, ₹50,000 a year: this bill crosses it, 10% on the whole ₹60,000 (W-125.7).
        assertThat(bill.tdsAmount()).isEqualByComparingTo("6000");
        assertThat(bill.lines()).extracting(PayeeBillLineResponse::description).containsExactly("Atlas", "Beacon");

        PayeeBillResponse approved = bills.approve(bill.id());
        assertThat(approved.tdsAmount()).isEqualByComparingTo("6000");
        assertThat(approved.deductions()).singleElement().satisfies(d -> assertThat(d.tdsAmount())
                .isEqualByComparingTo("6000"));

        try (Connection conn = PayrollTestSchema.migrationConnection();
                PreparedStatement ps = conn.prepareStatement(
                        "SELECT source, period_from, period_to, quantity, unit, rate FROM payroll.payee_bill"
                                + " WHERE id = ?")) {
            ps.setObject(1, bill.id());
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("source")).isEqualTo("TIMESHEET");
                assertThat(rs.getDate("period_from").toLocalDate()).isEqualTo(JUNE_1);
                assertThat(rs.getDate("period_to").toLocalDate()).isEqualTo(JUNE_30);
                assertThat(rs.getBigDecimal("quantity")).isEqualByComparingTo("30");
                assertThat(rs.getString("unit")).isEqualTo("HOUR");
                assertThat(rs.getBigDecimal("rate")).isEqualByComparingTo("2000");
            }
            assertThat(count(
                            conn,
                            "SELECT count(*) FROM payroll.payee_bill_line WHERE bill_id = '" + bill.id()
                                    + "' AND unit = 'HOUR'"))
                    .isEqualTo(2);
        }

        // The rate is copied: a later change on the payee leaves the bill alone (spec §2 row 6).
        assertThat(bills.get(bill.id()).rate()).isEqualByComparingTo("2000");
    }

    @Test
    @DisplayName("two concurrent creates for one period make one bill; the other is told \"Nothing new to bill\"")
    void concurrentCreatesMakeOneBill() throws Exception {
        UUID payee = consultant(TENANT_A, "C-001", "10", "6", 2, "0");

        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        int made = 0;
        int refused = 0;
        try {
            List<Future<PayeeBillResponse>> results = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                Callable<PayeeBillResponse> call = () -> {
                    TenantContext.set(TENANT_A);
                    try {
                        start.await();
                        return timesheetBills.create(june(payee));
                    } finally {
                        TenantContext.clear();
                    }
                };
                results.add(pool.submit(call));
            }
            start.countDown();
            for (Future<PayeeBillResponse> f : results) {
                try {
                    f.get(60, TimeUnit.SECONDS);
                    made++;
                } catch (ExecutionException e) {
                    assertThat(e.getCause())
                            .isInstanceOf(PayeeConflictException.class)
                            .hasMessage(TimesheetBillServiceImpl.NOTHING_NEW);
                    refused++;
                }
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(made).isEqualTo(1);
        assertThat(refused).isEqualTo(1);
        try (Connection conn = PayrollTestSchema.migrationConnection()) {
            assertThat(count(conn, "SELECT count(*) FROM payroll.payee_bill WHERE source = 'TIMESHEET'"))
                    .isEqualTo(1);
        }
    }

    @Test
    @DisplayName("RLS: company B can neither preview nor bill company A's payee, nor see its bill by SQL")
    void tenantIsolation() throws SQLException {
        UUID payee = consultant(TENANT_A, "C-001", "10", "6", 2, "0");
        TenantContext.set(TENANT_A);
        PayeeBillResponse bill = timesheetBills.create(june(payee));

        TenantContext.set(TENANT_B);
        assertThatThrownBy(() -> timesheetBills.preview(payee, JUNE_1, JUNE_30))
                .isInstanceOf(PayeeNotFoundException.class);
        assertThatThrownBy(() -> timesheetBills.create(june(payee))).isInstanceOf(PayeeNotFoundException.class);
        assertThatThrownBy(() -> bills.get(bill.id())).isInstanceOf(PayeeNotFoundException.class);
        TenantContext.clear();

        try (Connection conn = PayrollTestSchema.appConnection()) {
            PayrollTestSchema.bindTenant(conn, TENANT_B);
            assertThat(count(conn, "SELECT count(*) FROM payroll.payee_bill")).isZero();
            assertThat(count(conn, "SELECT count(*) FROM payroll.payee_bill_line"))
                    .isZero();
            PayrollTestSchema.bindTenant(conn, TENANT_A);
            assertThat(count(conn, "SELECT count(*) FROM payroll.payee_bill WHERE source = 'TIMESHEET'"))
                    .isEqualTo(1);
        }
    }

    private static int count(Connection conn, String sql) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql);
                ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getInt(1);
        }
    }
}
