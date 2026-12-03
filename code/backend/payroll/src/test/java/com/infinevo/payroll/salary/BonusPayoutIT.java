package com.infinevo.payroll.salary;

import static com.infinevo.payroll.PayrollTestSchema.TENANT_A;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.infinevo.payroll.PayrollTestApp;
import com.infinevo.payroll.PayrollTestSchema;
import com.infinevo.payroll.component.CalculationType;
import com.infinevo.payroll.component.Earning;
import com.infinevo.payroll.component.EarningRepository;
import com.infinevo.payroll.payrun.EmployeePayRunLineRepository;
import com.infinevo.payroll.payrun.PayRunTestSchema;
import com.infinevo.shared.tenant.TenantContext;
import com.infinevo.shared.test.AbstractIntegrationTest;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * W-124.2: a half-yearly bonus of 50,000 (Jan and Jul, 25,000 each) in FY 2026-27, July paid by a run
 * brought over from the old system (code BONUS, no component), today 3 December 2026.
 */
@SpringBootTest(classes = PayrollTestApp.class)
class BonusPayoutIT extends AbstractIntegrationTest {

    private static final LocalDate FROM = LocalDate.of(2026, 4, 1);
    private static final Clock DEC_2026 = Clock.fixed(Instant.parse("2026-12-03T06:00:00Z"), ZoneOffset.UTC);

    @Autowired
    private EmployeeSalaryService salaryService;

    @Autowired
    private EarningRepository earningRepository;

    @Autowired
    private CtcStructureRepository ctcStructureRepository;

    @Autowired
    private EmployeeEarningRepository employeeEarningRepository;

    @Autowired
    private EmployeePayRunLineRepository lineRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private BonusPayoutService service;
    private TransactionTemplate tx;
    private UUID employeeId;
    private UUID basicId;
    private UUID bonusId;

    @BeforeAll
    static void initSchema() throws Exception {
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
        employeeId = UUID.randomUUID();
        seedEmployee(employeeId);
        service = new BonusPayoutService(
                ctcStructureRepository, employeeEarningRepository, earningRepository, lineRepository, DEC_2026);
        tx = new TransactionTemplate(transactionManager);

        TenantContext.set(TENANT_A);
        basicId = earningRepository.save(earning("BASIC", "Basic", false, null)).getId();
        bonusId = earningRepository
                .save(earning("BONUS", "Bonus", true, "HALF_YEARLY"))
                .getId();
        SalaryComponentItemRequest basic = new SalaryComponentItemRequest(
                basicId, CalculationType.FLAT, new BigDecimal("50000"), null, true, "MONTHLY", null);
        SalaryComponentItemRequest bonus = new SalaryComponentItemRequest(
                bonusId,
                CalculationType.FLAT,
                null,
                null,
                true,
                null,
                null,
                null,
                List.of(new PayoutMonth(1, new BigDecimal("25000")), new PayoutMonth(7, new BigDecimal("25000"))),
                null,
                new BigDecimal("80000"));
        salaryService.create(
                employeeId,
                new SalaryVersionRequest(
                        new BigDecimal("650000"), FROM, null, List.of(basic, bonus), List.of(), List.of()));
        TenantContext.clear();
        seedPaidBonus("2026-07", new BigDecimal("25000"));
        TenantContext.set(TENANT_A);
    }

    @AfterEach
    void tearDown() throws SQLException {
        TenantContext.clear();
        PayRunTestSchema.clean();
    }

    @Test
    @DisplayName("July shows paid 25,000 from the old system's BONUS line; January is upcoming at 25,000")
    void paidAndToBePaid() {
        BonusPayoutService.YearView year = tx.execute(t -> service.year(employeeId, null));

        assertThat(year.financialYear()).isEqualTo("2026-27");
        BonusPayoutService.Line line = year.lines().get(0);
        assertThat(line.componentName()).isEqualTo("Bonus");
        assertThat(line.upToAmount()).isEqualByComparingTo("80000");
        assertThat(line.months()).extracting(BonusPayoutService.Month::period).containsExactly("2026-07", "2027-01");

        BonusPayoutService.Month jul = line.months().get(0);
        assertThat(jul.status()).isEqualTo(BonusPayoutService.Status.PAID);
        assertThat(jul.paid()).isEqualByComparingTo("25000");
        assertThat(jul.editable()).isFalse();

        BonusPayoutService.Month jan = line.months().get(1);
        assertThat(jan.status()).isEqualTo(BonusPayoutService.Status.UPCOMING);
        assertThat(jan.toPay()).isEqualByComparingTo("25000");
        assertThat(jan.editable()).isTrue();
        assertThat(line.paidTotal()).isEqualByComparingTo("25000");
    }

    @Test
    @DisplayName("HR pays 20,000 in January 2027: CTC stays 6,50,000, the plan stays 25,000, reset goes back")
    void changeJanuaryOnly() {
        BonusPayoutService.YearView year =
                tx.execute(t -> service.setPayAmount(employeeId, bonusId, "2027-01", new BigDecimal("20000")));

        BonusPayoutService.Month jan = year.lines().get(0).months().get(1);
        assertThat(jan.toPay()).isEqualByComparingTo("20000");
        assertThat(jan.planned()).isEqualByComparingTo("25000");
        assertThat(jan.changed()).isTrue();
        assertThat(year.lines().get(0).toPayTotal()).isEqualByComparingTo("45000");

        SalaryVersionResponse version = salaryService.getAsOf(employeeId, LocalDate.of(2027, 1, 31));
        assertThat(version.annualCtc()).isEqualByComparingTo("650000");
        SalaryComponentItemResponse bonus = version.earnings().stream()
                .filter(e -> bonusId.equals(e.componentId()))
                .findFirst()
                .orElseThrow();
        assertThat(bonus.annualAmount()).isEqualByComparingTo("50000");
        assertThat(PayoutPlans.amountIn(bonus.payouts(), java.time.YearMonth.of(2027, 1)))
                .contains(new BigDecimal("20000.0000"));
        assertThat(PayoutPlans.amountIn(bonus.payouts(), java.time.YearMonth.of(2028, 1)))
                .contains(new BigDecimal("25000.0000"));

        BonusPayoutService.YearView reset = tx.execute(t -> service.setPayAmount(employeeId, bonusId, "2027-01", null));
        assertThat(reset.lines().get(0).months().get(1).toPay()).isEqualByComparingTo("25000");
        assertThat(reset.lines().get(0).months().get(1).changed()).isFalse();
    }

    @Test
    @DisplayName("a paid or past month, a month the bonus does not pay in, and a fixed earning are refused")
    void refusals() {
        assertThatThrownBy(() -> tx.execute(t -> service.setPayAmount(employeeId, bonusId, "2026-07", BigDecimal.ONE)))
                .isInstanceOf(SalaryValidationException.class);
        assertThatThrownBy(() -> tx.execute(t -> service.setPayAmount(employeeId, bonusId, "2027-02", BigDecimal.ONE)))
                .isInstanceOf(SalaryValidationException.class);
        assertThatThrownBy(() -> tx.execute(t -> service.setPayAmount(employeeId, basicId, "2027-01", BigDecimal.ONE)))
                .isInstanceOf(SalaryValidationException.class);
        assertThatThrownBy(() ->
                        tx.execute(t -> service.setPayAmount(employeeId, bonusId, "2027-01", new BigDecimal("-1"))))
                .isInstanceOf(SalaryValidationException.class);
    }

    private void seedPaidBonus(String period, BigDecimal amount) throws SQLException {
        UUID payRunId = UUID.randomUUID();
        UUID empPayRunId = UUID.randomUUID();
        LocalDate start = LocalDate.parse(period + "-01");
        try (Connection conn = PayrollTestSchema.migrationConnection()) {
            try (PreparedStatement ps = conn.prepareStatement(
                    """
                    INSERT INTO payroll.payrun (
                        id, tenant_id, period, period_start, period_end, cutoff_date, pay_date, paid_on,
                        run_type, status, included_count, skipped_count, created_by, updated_by
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'REGULAR', 'PAID', 1, 0, 'migration', 'migration')
                    """)) {
                ps.setObject(1, payRunId);
                ps.setObject(2, TENANT_A);
                ps.setString(3, period);
                ps.setObject(4, start);
                ps.setObject(5, start.withDayOfMonth(start.lengthOfMonth()));
                ps.setObject(6, start.withDayOfMonth(25));
                ps.setObject(7, start.withDayOfMonth(start.lengthOfMonth()));
                ps.setObject(8, start.withDayOfMonth(start.lengthOfMonth()));
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    """
                    INSERT INTO payroll.employee_payrun (
                        id, tenant_id, payrun_id, employee_id, inclusion_status, created_by, updated_by
                    ) VALUES (?, ?, ?, ?, 'INCLUDED', 'migration', 'migration')
                    """)) {
                ps.setObject(1, empPayRunId);
                ps.setObject(2, TENANT_A);
                ps.setObject(3, payRunId);
                ps.setObject(4, employeeId);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    """
                    INSERT INTO payroll.employee_payrun_line (
                        id, tenant_id, employee_payrun_id, payrun_id, line_kind, source,
                        component_code, component_name, amount, is_taxable, sort_order, created_by, updated_by
                    ) VALUES (?, ?, ?, ?, 'EARNING', 'PAY_INPUT', 'BONUS', 'Bonus', ?, true, 1, 'migration', 'migration')
                    """)) {
                ps.setObject(1, UUID.randomUUID());
                ps.setObject(2, TENANT_A);
                ps.setObject(3, empPayRunId);
                ps.setObject(4, payRunId);
                ps.setBigDecimal(5, amount);
                ps.executeUpdate();
            }
        }
    }

    private static Earning earning(String code, String name, boolean variable, String frequency) {
        Earning e = new Earning(TENANT_A, "system");
        e.setCode(code);
        e.setName(name);
        e.setEarningType(code);
        e.setCalculationType(CalculationType.FLAT);
        e.setIncludedInCtc(true);
        e.setVariable(variable);
        e.setEarningFrequency(frequency);
        return e;
    }

    private static void seedEmployee(UUID id) throws SQLException {
        try (Connection conn = PayrollTestSchema.migrationConnection();
                PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO core.employee (id, tenant_id, employee_number, first_name, last_name, work_email, date_of_joining, status) "
                                + "VALUES (?, ?, 'EMP-1242', 'Bonus', 'Paid', 'emp-1242@example.com', '2026-01-01', 'ACTIVE') ON CONFLICT DO NOTHING")) {
            ps.setObject(1, id);
            ps.setObject(2, TENANT_A);
            ps.executeUpdate();
        }
    }
}
