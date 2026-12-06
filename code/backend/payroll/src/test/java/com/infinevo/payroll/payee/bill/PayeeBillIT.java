package com.infinevo.payroll.payee.bill;

import static com.infinevo.payroll.PayrollTestSchema.TENANT_A;
import static com.infinevo.payroll.PayrollTestSchema.TENANT_B;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.infinevo.payroll.PayrollTestApp;
import com.infinevo.payroll.PayrollTestSchema;
import com.infinevo.payroll.payee.PayeeConflictException;
import com.infinevo.payroll.payee.PayeeNotFoundException;
import com.infinevo.payroll.payee.PayeeRequest;
import com.infinevo.payroll.payee.PayeeResponse;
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
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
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
 * W-125.7 §7 — V307 against real Postgres as {@code app_user}: the grants, two parallel approvals for one payee giving
 * exactly one catch-up (the payee row lock), RLS between two companies, ledger rows by quarter.
 */
@SpringBootTest(classes = PayrollTestApp.class)
class PayeeBillIT extends AbstractIntegrationTest {

    private static final List<String> ACTIONS = List.of("payroll.payee_bill.manage", "payroll.payee_bill.approve");
    private static final Set<String> ROLES = Set.of("payroll-officer", "tenant-admin", "platform-admin");

    @Autowired
    private PayeeService payees;

    @Autowired
    private PayeeBillService bills;

    @Autowired
    private PayeeTdsLedgerQuery ledger;

    @BeforeAll
    static void initSchema() throws Exception {
        PayrollTestSchema.apply();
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
        PayrollTestSchema.cleanTables();
    }

    private UUID professional(String name) {
        PayeeResponse p = payees.create(PayeeRequest.outside(name, "INDIVIDUAL", "PROFESSIONAL_FEES", "ABCPK1234L"));
        return p.id();
    }

    private PayeeBillResponse draft(UUID payee, String amount, LocalDate on) {
        return bills.create(PayeeBillRequest.fixedFee(payee, null, null, on, null, new BigDecimal(amount), null, null));
    }

    @Test
    @DisplayName("payroll-officer, tenant-admin and platform-admin hold manage and approve; hr does not")
    void grants() throws SQLException {
        for (String action : ACTIONS) {
            assertThat(rolesHolding(TENANT_A, action)).containsAll(ROLES).doesNotContain("hr", "employee");
            assertThat(rolesHolding(TENANT_B, action)).containsAll(ROLES).doesNotContain("hr");
        }
    }

    @Test
    @DisplayName("two parallel approvals for one payee: exactly one catches the earlier bill up")
    void parallelApprovalsCatchUpOnce() throws Exception {
        TenantContext.set(TENANT_A);
        UUID payee = professional("Asha Rao");
        PayeeBillResponse first =
                bills.approve(draft(payee, "40000", LocalDate.of(2026, 5, 2)).id());
        assertThat(first.tdsAmount()).isEqualByComparingTo("0");
        UUID b2 = draft(payee, "15000", LocalDate.of(2026, 6, 10)).id();
        UUID b3 = draft(payee, "15000", LocalDate.of(2026, 6, 11)).id();
        TenantContext.clear();

        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<PayeeBillResponse>> results = new ArrayList<>();
            for (UUID id : List.of(b2, b3)) {
                Callable<PayeeBillResponse> call = () -> {
                    TenantContext.set(TENANT_A);
                    try {
                        start.await();
                        return bills.approve(id);
                    } finally {
                        TenantContext.clear();
                    }
                };
                results.add(pool.submit(call));
            }
            start.countDown();
            BigDecimal total = BigDecimal.ZERO;
            for (Future<PayeeBillResponse> f : results) {
                total = total.add(f.get(60, TimeUnit.SECONDS).tdsAmount());
            }
            // 1,500 + 1,500 on the two bills, and the 4,000 catch-up once.
            assertThat(total).isEqualByComparingTo("7000");
        } finally {
            pool.shutdownNow();
        }

        try (Connection conn = PayrollTestSchema.migrationConnection()) {
            assertThat(count(conn, "SELECT count(*) FROM payroll.payee_tds_deduction WHERE is_catch_up"))
                    .isEqualTo(1);
            assertThat(count(
                            conn,
                            "SELECT count(*) FROM payroll.payee_tds_deduction WHERE rate_reason = 'BELOW_THRESHOLD'"
                                    + " AND superseded_by IS NOT NULL"))
                    .isEqualTo(1);
            assertThat(count(
                            conn,
                            "SELECT count(*) FROM payroll.payee_bill WHERE caught_up_by_bill_id IS NOT NULL"
                                    + " AND id = '" + first.id() + "'"))
                    .isEqualTo(1);
        }
    }

    @Test
    @DisplayName("two approvals of the same draft at once: one succeeds, the other gets a conflict, one set of rows")
    void sameDraftApprovedTwiceAtOnce() throws Exception {
        TenantContext.set(TENANT_A);
        UUID payee = professional("Asha Rao");
        UUID bill = draft(payee, "60000", LocalDate.of(2026, 6, 10)).id();
        TenantContext.clear();

        List<Outcome> outcomes = raceOnPayee(payee, () -> bills.approve(bill), () -> bills.approve(bill));

        assertThat(outcomes).filteredOn(o -> o.error() == null).hasSize(1);
        assertThat(outcomes).filteredOn(o -> o.error() != null).singleElement().satisfies(o -> assertThat(o.error())
                .isInstanceOf(PayeeConflictException.class));
        try (Connection conn = PayrollTestSchema.migrationConnection()) {
            assertThat(count(
                            conn,
                            "SELECT count(*) FROM payroll.payee_tds_deduction WHERE bill_id = '" + bill
                                    + "' AND cancelled_at IS NULL"))
                    .isEqualTo(1);
        }
    }

    @Test
    @DisplayName("approve and cancel of one draft at once: a cancelled bill never keeps live ledger rows")
    void approveAndCancelAtOnce() throws Exception {
        TenantContext.set(TENANT_A);
        UUID payee = professional("Asha Rao");
        UUID bill = draft(payee, "60000", LocalDate.of(2026, 6, 10)).id();
        TenantContext.clear();

        List<Outcome> outcomes = raceOnPayee(payee, () -> bills.approve(bill), () -> bills.cancel(bill, "Not needed"));

        // Either order is fine - approve then cancel, or cancel then a refused approve - but the cancel always goes
        // through and leaves no live ledger row behind.
        assertThat(outcomes.get(1).error()).isNull();
        assertThat(outcomes.get(0).error()).satisfiesAnyOf(e -> assertThat(e).isNull(), e -> assertThat(e)
                .isInstanceOf(PayeeConflictException.class));
        try (Connection conn = PayrollTestSchema.migrationConnection()) {
            assertThat(text(conn, "SELECT status FROM payroll.payee_bill WHERE id = '" + bill + "'"))
                    .isEqualTo("CANCELLED");
            assertThat(count(
                            conn,
                            "SELECT count(*) FROM payroll.payee_tds_deduction WHERE bill_id = '" + bill
                                    + "' AND cancelled_at IS NULL"))
                    .isZero();
        }
    }

    private record Outcome(PayeeBillResponse result, Throwable error) {}

    /**
     * Holds the payee row lock from a separate connection, starts both calls, waits until both are blocked on it, then
     * lets go: whatever each call read before asking for the payee lock, it read before the other call's change.
     */
    private List<Outcome> raceOnPayee(UUID payee, Callable<PayeeBillResponse> one, Callable<PayeeBillResponse> two)
            throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try (Connection holder = PayrollTestSchema.migrationConnection()) {
            holder.setAutoCommit(false);
            try (PreparedStatement ps =
                    holder.prepareStatement("SELECT id FROM payroll.payee WHERE id = ? FOR UPDATE")) {
                ps.setObject(1, payee);
                ps.executeQuery().close();
            }
            List<Future<Outcome>> futures = new ArrayList<>();
            for (Callable<PayeeBillResponse> call : List.of(one, two)) {
                futures.add(pool.submit(() -> {
                    TenantContext.set(TENANT_A);
                    try {
                        return new Outcome(call.call(), null);
                    } catch (Exception e) {
                        return new Outcome(null, e);
                    } finally {
                        TenantContext.clear();
                    }
                }));
            }
            try (Connection watcher = PayrollTestSchema.migrationConnection()) {
                long deadline = System.currentTimeMillis() + 30_000;
                while (count(watcher, "SELECT count(DISTINCT pid) FROM pg_locks WHERE NOT granted") < 2) {
                    assertThat(System.currentTimeMillis())
                            .as("both calls waiting on the payee")
                            .isLessThan(deadline);
                    Thread.sleep(50);
                }
            }
            holder.rollback();
            List<Outcome> outcomes = new ArrayList<>();
            for (Future<Outcome> f : futures) {
                outcomes.add(f.get(60, TimeUnit.SECONDS));
            }
            return outcomes;
        } finally {
            pool.shutdownNow();
        }
    }

    private static String text(Connection conn, String sql) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql);
                ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getString(1);
        }
    }

    @Test
    @DisplayName("RLS: company B sees neither company A's bill nor its ledger rows, by the service or by SQL")
    void rlsIsolatesCompanies() throws SQLException {
        TenantContext.set(TENANT_A);
        UUID payee = professional("Asha Rao");
        PayeeBillResponse a =
                bills.approve(draft(payee, "60000", LocalDate.of(2026, 6, 10)).id());
        assertThat(a.tdsAmount()).isEqualByComparingTo("6000");
        assertThat(ledger.rows("2026-2027", "Q1")).hasSize(1);

        TenantContext.set(TENANT_B);
        assertThat(bills.list(PayeeBillFilter.all())).isEmpty();
        assertThat(ledger.rows("2026-2027", "Q1")).isEmpty();
        assertThatThrownBy(() -> bills.get(a.id())).isInstanceOf(PayeeNotFoundException.class);
        assertThatThrownBy(() -> bills.approve(a.id())).isInstanceOf(PayeeNotFoundException.class);
        TenantContext.clear();

        try (Connection conn = PayrollTestSchema.appConnection()) {
            PayrollTestSchema.bindTenant(conn, TENANT_B);
            for (String table : List.of("payee_bill", "payee_bill_line", "payee_tds_deduction")) {
                assertThat(count(conn, "SELECT count(*) FROM payroll." + table))
                        .as(table)
                        .isZero();
            }
            PayrollTestSchema.bindTenant(conn, TENANT_A);
            assertThat(count(conn, "SELECT count(*) FROM payroll.payee_tds_deduction"))
                    .isEqualTo(1);
            assertThat(count(conn, "SELECT count(*) FROM payroll.payee_bill_line"))
                    .isEqualTo(1);
        }
    }

    @Test
    @DisplayName("ledger rows by quarter, with the deposit due date; a cancelled bill's rows drop out")
    void ledgerByQuarter() throws SQLException {
        TenantContext.set(TENANT_A);
        UUID payee = professional("Asha Rao");
        bills.approve(draft(payee, "40000", LocalDate.of(2026, 5, 2)).id());
        PayeeBillResponse october =
                bills.approve(draft(payee, "15000", LocalDate.of(2026, 10, 5)).id());
        PayeeBillResponse march =
                bills.approve(draft(payee, "1000", LocalDate.of(2027, 3, 20)).id());

        List<PayeeTdsLedgerRow> q1 = ledger.rows("2026-2027", "Q1");
        assertThat(q1).singleElement().satisfies(r -> {
            assertThat(r.rateReason()).isEqualTo(PayeeTdsRateReason.BELOW_THRESHOLD);
            assertThat(r.supersededBy()).isNotNull();
        });
        List<PayeeTdsLedgerRow> q3 = ledger.rows("2026-2027", "q3");
        assertThat(q3).hasSize(2);
        assertThat(q3).allSatisfy(r -> {
            assertThat(r.deductionDate()).isEqualTo(LocalDate.of(2026, 10, 5));
            assertThat(r.depositDueDate()).isEqualTo(LocalDate.of(2026, 11, 7));
            assertThat(r.payeeName()).isEqualTo("Asha Rao");
            assertThat(r.panSnapshot()).isEqualTo("ABCPK1234L");
        });
        assertThat(q3).filteredOn(PayeeTdsLedgerRow::catchUp).singleElement().satisfies(r -> assertThat(r.tdsAmount())
                .isEqualByComparingTo("4000"));
        assertThat(ledger.rows("2026-2027", "Q4")).singleElement().satisfies(r -> assertThat(r.depositDueDate())
                .isEqualTo(LocalDate.of(2027, 4, 30)));
        assertThat(ledger.rows("2026-2027", null)).hasSize(4);

        bills.cancel(march.id(), "Entered twice");
        assertThat(ledger.rows("2026-2027", "Q4")).isEmpty();
        assertThat(bills.get(october.id()).status()).isEqualTo(PayeeBillStatus.APPROVED);
        // app_user's missing DELETE on the ledger is W125PayeeTdsMigrationIT's: PayrollTestSchema grants DELETE on
        // every payroll table after applying the scripts.
    }

    private static Set<String> rolesHolding(UUID tenant, String action) throws SQLException {
        Set<String> roles = new TreeSet<>();
        try (Connection conn = PayrollTestSchema.migrationConnection();
                PreparedStatement ps = conn.prepareStatement(
                        """
                        SELECT r.code FROM core.role_action ra
                        JOIN core.role r ON r.id = ra.role_id AND r.tenant_id = ra.tenant_id
                        WHERE ra.tenant_id = ? AND ra.action_code = ?
                        """)) {
            ps.setObject(1, tenant);
            ps.setString(2, action);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    roles.add(rs.getString(1));
                }
            }
        }
        return roles;
    }

    private static int count(Connection conn, String sql) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql);
                ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getInt(1);
        }
    }
}
