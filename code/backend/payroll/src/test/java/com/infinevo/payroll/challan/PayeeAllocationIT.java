package com.infinevo.payroll.challan;

import static com.infinevo.payroll.payrun.PayRunTestSchema.TENANT_A;
import static com.infinevo.payroll.payrun.PayRunTestSchema.TENANT_B;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.infinevo.payroll.PayrollTestApp;
import com.infinevo.payroll.PayrollTestSchema;
import com.infinevo.payroll.compliance.form140.Form140PreviewResponse;
import com.infinevo.payroll.compliance.form140.Form140StatementService;
import com.infinevo.payroll.payee.PayeeRequest;
import com.infinevo.payroll.payee.PayeeService;
import com.infinevo.payroll.payee.bill.PayeeBillRequest;
import com.infinevo.payroll.payee.bill.PayeeBillResponse;
import com.infinevo.payroll.payee.bill.PayeeBillService;
import com.infinevo.payroll.payee.bill.PayeeTdsLedgerQuery;
import com.infinevo.payroll.payee.bill.PayeeTdsLedgerRow;
import com.infinevo.payroll.payrun.PayRunTestSchema;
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
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * W-125.10 §8 over the real schema (V307 + V308) as {@code app_user}: a Form 140 challan allocated to real ledger rows
 * of approved payee bills - the deduction and challan caps, two parallel saves serialised by the quarter lock, the two
 * allocation routes refusing each other's form, and RLS on the new table.
 */
@SpringBootTest(classes = PayrollTestApp.class)
class PayeeAllocationIT extends AbstractIntegrationTest {

    private static final String FY = "2026-2027";

    @Autowired
    private TdsChallanService challans;

    @Autowired
    private PayeeAllocationService allocations;

    @Autowired
    private PayeeService payees;

    @Autowired
    private PayeeBillService bills;

    @Autowired
    private Form140StatementService form140;

    @Autowired
    private PayeeTdsLedgerQuery ledger;

    @BeforeAll
    static void applySchema() throws Exception {
        PayRunTestSchema.apply();
    }

    @AfterAll
    static void cleanUp() throws SQLException {
        PayRunTestSchema.clean();
    }

    @BeforeEach
    void setUp() throws SQLException {
        TenantContext.clear();
        PayRunTestSchema.clean();
        TenantContext.set(TENANT_A);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    /** An approved Q2 professional-fees bill above the threshold: its one ledger row, with 10% TDS. */
    private UUID deduction(String name, String pan, String amount) {
        UUID payee = payees.create(PayeeRequest.outside(name, "INDIVIDUAL", "PROFESSIONAL_FEES", pan))
                .id();
        PayeeBillResponse bill = bills.create(PayeeBillRequest.fixedFee(
                payee, null, null, LocalDate.of(2026, 8, 3), null, new BigDecimal(amount), null, null));
        bills.approve(bill.id());
        return ledger.rows(FY, "Q2").stream()
                .filter(r -> r.payeeId().equals(payee))
                .map(PayeeTdsLedgerRow::id)
                .findFirst()
                .orElseThrow();
    }

    private static TdsChallanRequest challan(String serial, String tax, String form) {
        return new TdsChallanRequest(
                FY,
                "Q2",
                "0510304",
                serial,
                LocalDate.of(2026, 9, 7),
                new BigDecimal(tax),
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                "200",
                null,
                form);
    }

    private static PayeeAllocationRequest give(UUID deduction, String tax) {
        return new PayeeAllocationRequest(List.of(
                new PayeeAllocationRequest.DeductionAllocationItem(deduction, new BigDecimal(tax), null, null)));
    }

    @Test
    @DisplayName("caps: no deduction beyond its TDS across challans, no challan beyond its deposit; replace and remove")
    void caps() {
        UUID asha = deduction("Asha Rao", "ABCPK1234L", "60000");
        UUID c1 = challans.create(challan("11", "5000", "140")).id();
        UUID c2 = challans.create(challan("12", "5000", "140")).id();

        assertThat(allocations.allocate(c1, give(asha, "4000")).allocatedAmount())
                .isEqualByComparingTo("4000");
        assertThatThrownBy(() -> allocations.allocate(c2, give(asha, "2001")))
                .isInstanceOf(TdsChallanValidationException.class)
                .hasMessageContaining("not covered by other challans");
        assertThat(allocations.allocate(c2, give(asha, "2000")).allocatedAmount())
                .isEqualByComparingTo("2000");

        UUID ravi = deduction("Ravi Iyer", "ABCPI1234L", "60000");
        assertThatThrownBy(() -> allocations.allocate(c2, give(ravi, "3001")))
                .isInstanceOf(TdsChallanValidationException.class)
                .hasMessageContaining("more than the challan's 5000.00");

        assertThat(allocations.allocate(c1, give(asha, "3000")).allocatedAmount())
                .isEqualByComparingTo("3000");
        assertThat(allocations.candidates(c1))
                .filteredOn(c -> c.deductionId().equals(asha))
                .singleElement()
                .satisfies(c -> {
                    assertThat(c.tdsDeducted()).isEqualByComparingTo("6000");
                    assertThat(c.allocatedHere()).isEqualByComparingTo("3000");
                    assertThat(c.allocatedElsewhere()).isEqualByComparingTo("2000");
                    assertThat(c.remaining()).isEqualByComparingTo("1000");
                });
        assertThat(allocations.allocate(c1, give(asha, "0")).allocatedAmount()).isEqualByComparingTo("0");
        assertThat(allocations.allocations(c1)).isEmpty();

        // W-125.11's read and the statement.
        allocations.allocate(c1, give(asha, "4000"));
        Map<UUID, List<PayeeDeductionChallan>> byDeduction = allocations.challansByDeduction(List.of(asha, ravi));
        assertThat(byDeduction).containsOnlyKeys(asha);
        assertThat(byDeduction.get(asha))
                .extracting(PayeeDeductionChallan::challanSerialNo, PayeeDeductionChallan::amountCovered)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple("11", new BigDecimal("4000.00")),
                        org.assertj.core.groups.Tuple.tuple("12", new BigDecimal("2000.00")));
        Form140PreviewResponse p = form140.preview(FY, "Q2");
        assertThat(p.totals().tdsDeducted()).isEqualByComparingTo("12000");
        assertThat(p.totals().covered()).isEqualByComparingTo("6000");
        assertThat(p.totals().notCovered()).isEqualByComparingTo("6000");

        assertThat(allocations.filedReturn(FY, "Q2")).isEmpty();
        challans.markFiled(TdsForm.F140, FY, "Q2", new TdsReturnRequest("140140140140140", null));
        assertThat(allocations.filedReturn(FY, "Q2"))
                .get()
                .extracting(TdsReturnResponse::tokenNumber)
                .isEqualTo("140140140140140");
        assertThatThrownBy(() -> allocations.allocate(c2, give(ravi, "100")))
                .isInstanceOf(TdsChallanValidationException.class)
                .hasMessageContaining("marked filed");
    }

    @Test
    @DisplayName("two parallel saves on two challans for one deduction: the quarter lock lets exactly one through")
    void concurrentSavesSerialised() throws Exception {
        UUID asha = deduction("Asha Rao", "ABCPK1234L", "60000");
        UUID c1 = challans.create(challan("11", "6000", "140")).id();
        UUID c2 = challans.create(challan("12", "6000", "140")).id();
        TenantContext.clear();

        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<TdsChallanResponse>> results = new ArrayList<>();
            for (UUID challanId : List.of(c1, c2)) {
                Callable<TdsChallanResponse> call = () -> {
                    TenantContext.set(TENANT_A);
                    try {
                        start.await();
                        return allocations.allocate(challanId, give(asha, "6000"));
                    } finally {
                        TenantContext.clear();
                    }
                };
                results.add(pool.submit(call));
            }
            start.countDown();
            int ok = 0;
            int refused = 0;
            for (Future<TdsChallanResponse> f : results) {
                try {
                    f.get(60, TimeUnit.SECONDS);
                    ok++;
                } catch (ExecutionException e) {
                    assertThat(e.getCause()).isInstanceOf(TdsChallanValidationException.class);
                    refused++;
                }
            }
            assertThat(ok).isEqualTo(1);
            assertThat(refused).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
        try (Connection conn = PayrollTestSchema.migrationConnection()) {
            assertThat(sum(conn, "SELECT COALESCE(SUM(allocated_tax), 0) FROM payroll.tds_challan_payee_allocation"))
                    .isEqualByComparingTo("6000");
        }
    }

    @Test
    @DisplayName("a pay-run allocation on a Form 140 challan is refused, and a deduction allocation on a Form 138 one")
    void routesRefuseTheOtherForm() {
        UUID asha = deduction("Asha Rao", "ABCPK1234L", "60000");
        UUID payeeChallan = challans.create(challan("11", "6000", "140")).id();
        UUID salaryChallan = challans.create(challan("12", "6000", null)).id();

        assertThatThrownBy(() -> challans.allocate(
                        payeeChallan,
                        new ChallanAllocationRequest(
                                UUID.randomUUID(),
                                List.of(new ChallanAllocationRequest.EmployeeAllocationItem(
                                        UUID.randomUUID(), BigDecimal.ONE, null, null)))))
                .isInstanceOf(TdsChallanValidationException.class)
                .hasMessageContaining("Form 140 challan");
        assertThatThrownBy(() -> challans.candidates(payeeChallan)).isInstanceOf(TdsChallanValidationException.class);
        assertThatThrownBy(() -> allocations.allocate(salaryChallan, give(asha, "100")))
                .isInstanceOf(TdsChallanValidationException.class)
                .hasMessageContaining("Form 138 challan");
        assertThatThrownBy(() -> allocations.candidates(salaryChallan))
                .isInstanceOf(TdsChallanValidationException.class);
        assertThat(challans.list(TdsForm.F138, FY, "Q2"))
                .extracting(TdsChallanResponse::id)
                .containsExactly(salaryChallan);
    }

    @Test
    @DisplayName("tenant isolation: another company neither finds the challan nor sees its allocation rows")
    void tenantIsolation() throws SQLException {
        UUID asha = deduction("Asha Rao", "ABCPK1234L", "60000");
        UUID c1 = challans.create(challan("11", "6000", "140")).id();
        allocations.allocate(c1, give(asha, "6000"));

        TenantContext.set(TENANT_B);
        assertThatThrownBy(() -> allocations.allocate(c1, give(asha, "1")))
                .isInstanceOf(TdsChallanNotFoundException.class);
        assertThatThrownBy(() -> allocations.candidates(c1)).isInstanceOf(TdsChallanNotFoundException.class);
        assertThat(allocations.challansByDeduction(List.of(asha))).isEmpty();
        TenantContext.set(TENANT_A);

        try (Connection conn = PayrollTestSchema.appConnection()) {
            PayrollTestSchema.bindTenant(conn, TENANT_B);
            assertThat(sum(conn, "SELECT count(*) FROM payroll.tds_challan_payee_allocation"))
                    .isEqualByComparingTo("0");
            PayrollTestSchema.bindTenant(conn, TENANT_A);
            assertThat(sum(conn, "SELECT count(*) FROM payroll.tds_challan_payee_allocation"))
                    .isEqualByComparingTo("1");
            PayrollTestSchema.clearTenant(conn);
            assertThat(sum(conn, "SELECT count(*) FROM payroll.tds_challan_payee_allocation"))
                    .isEqualByComparingTo("0");
        }
    }

    private static BigDecimal sum(Connection conn, String sql) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql);
                ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getBigDecimal(1);
        }
    }
}
