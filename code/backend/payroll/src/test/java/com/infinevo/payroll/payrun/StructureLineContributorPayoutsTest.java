package com.infinevo.payroll.payrun;

import static com.infinevo.payroll.payrun.StructureFixtures.TENANT;
import static com.infinevo.payroll.payrun.StructureFixtures.context;
import static com.infinevo.payroll.payrun.StructureFixtures.earning;
import static com.infinevo.payroll.payrun.StructureFixtures.version;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.infinevo.payroll.component.CalculationType;
import com.infinevo.payroll.component.EarningRepository;
import com.infinevo.payroll.salary.PayoutMonth;
import com.infinevo.payroll.salary.SalaryComponentItemResponse;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** W-124.1: a variable line with payout months pays the amount for the period's month, no waiting period. */
class StructureLineContributorPayoutsTest {

    private static final UUID BONUS = UUID.randomUUID();

    private EarningRepository earningRepository;
    private StructureLineContributor contributor;

    @BeforeEach
    void setUp() {
        earningRepository = mock(EarningRepository.class);
        var catalogue = List.of(earning(BONUS, true, true));
        when(earningRepository.findAllByTenantIdAndDeletedFalse(TENANT)).thenReturn(catalogue);
        contributor = new StructureLineContributor(earningRepository);
    }

    @Test
    @DisplayName("Half-yearly bonus planned 30,000 in March and 20,000 in September pays each in its month")
    void paysChosenMonthsAndAmounts() {
        var plan = List.of(new PayoutMonth(3, new BigDecimal("30000")), new PayoutMonth(9, new BigDecimal("20000")));
        LocalDate joined = LocalDate.of(2020, 1, 1);

        assertThat(amount(plan, YearMonth.of(2027, 3), joined)).isEqualByComparingTo("30000");
        assertThat(amount(plan, YearMonth.of(2026, 9), joined)).isEqualByComparingTo("20000");
        assertThat(amount(plan, YearMonth.of(2027, 1), joined)).isNull();
        assertThat(amount(plan, YearMonth.of(2026, 7), joined)).isNull();
    }

    @Test
    @DisplayName("W-124.2: HR's 20,000 for January 2027 pays in January 2027 only; January 2028 pays the plan")
    void paysHrAmountForItsMonth() {
        var plan = List.of(new PayoutMonth(1, new BigDecimal("25000"), new BigDecimal("20000"), "2027-01"));
        LocalDate joined = LocalDate.of(2020, 1, 1);

        assertThat(amount(plan, YearMonth.of(2027, 1), joined)).isEqualByComparingTo("20000");
        assertThat(amount(plan, YearMonth.of(2028, 1), joined)).isEqualByComparingTo("25000");
    }

    @Test
    @DisplayName("No waiting period: an employee who joined last month is paid in a payout month")
    void noWaitingPeriod() {
        var plan = List.of(new PayoutMonth(7, new BigDecimal("25000")));

        assertThat(amount(plan, YearMonth.of(2026, 7), LocalDate.of(2026, 6, 15)))
                .isEqualByComparingTo("25000");
    }

    @Test
    @DisplayName("A payout month planned at zero writes no line")
    void zeroPaysNothing() {
        var plan = List.of(new PayoutMonth(7, BigDecimal.ZERO));

        assertThat(amount(plan, YearMonth.of(2026, 7), LocalDate.of(2020, 1, 1)))
                .isNull();
    }

    @Test
    @DisplayName("A line without payout months keeps the old rule (half-yearly: January and July, after 6 months)")
    void withoutPlanKeepsOldRule() {
        assertThat(amount(List.of(), YearMonth.of(2026, 7), LocalDate.of(2020, 1, 1)))
                .isEqualByComparingTo("25000");
        assertThat(amount(List.of(), YearMonth.of(2026, 7), LocalDate.of(2026, 6, 1)))
                .isNull();
    }

    private BigDecimal amount(List<PayoutMonth> plan, YearMonth period, LocalDate joined) {
        var version = version(List.of(bonus(plan)), List.of(), List.of());
        List<PayLine> lines = contributor.contribute(context(version, period, joined));
        return lines.stream()
                .filter(l -> BONUS.equals(l.componentId()))
                .findFirst()
                .map(l -> l.amount().raw())
                .orElse(null);
    }

    private static SalaryComponentItemResponse bonus(List<PayoutMonth> plan) {
        return new SalaryComponentItemResponse(
                UUID.randomUUID(),
                BONUS,
                "BONUS",
                "Bonus",
                CalculationType.FLAT,
                new BigDecimal("50000"),
                null,
                new BigDecimal("4166.6667"),
                new BigDecimal("50000.0000"),
                true,
                true,
                "HALF_YEARLY",
                null,
                false,
                null,
                null,
                plan);
    }
}
