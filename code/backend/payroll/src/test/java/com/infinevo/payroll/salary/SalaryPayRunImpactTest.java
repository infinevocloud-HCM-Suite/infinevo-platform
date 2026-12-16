package com.infinevo.payroll.salary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.infinevo.payroll.payrun.PayRun;
import com.infinevo.payroll.payrun.PayRunRepository;
import com.infinevo.payroll.payrun.PayRunStatus;
import com.infinevo.payroll.payrun.PayRunType;
import com.infinevo.payroll.salary.SalaryPayRunImpact.PayRunImpact;
import com.infinevo.payroll.salary.SalaryPayRunImpact.PeriodState;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SalaryPayRunImpactTest {

    private static final UUID TENANT_ID = UUID.randomUUID();
    private static final Clock FIXED_DEC_2026 = Clock.fixed(Instant.parse("2026-12-15T10:00:00Z"), ZoneOffset.UTC);

    private PayRunRepository payRunRepository;
    private SalaryPayRunImpact impact;

    @BeforeEach
    void setUp() {
        payRunRepository = mock(PayRunRepository.class);
        impact = new SalaryPayRunImpact(payRunRepository, FIXED_DEC_2026);
        when(payRunRepository.findFirstByTenantIdAndPeriodAndRunTypeAndStatusNot(
                        eq(TENANT_ID),
                        org.mockito.ArgumentMatchers.anyString(),
                        eq(PayRunType.REGULAR),
                        eq(PayRunStatus.CANCELLED)))
                .thenReturn(Optional.empty());
        when(payRunRepository.findFirstByTenantIdAndRunTypeAndStatusInOrderByPeriodDesc(
                        eq(TENANT_ID), eq(PayRunType.REGULAR), anyCollection()))
                .thenReturn(Optional.empty());
        when(payRunRepository.findFirstByTenantIdAndRunTypeAndStatusNotOrderByPeriodAsc(
                        eq(TENANT_ID), eq(PayRunType.REGULAR), eq(PayRunStatus.CANCELLED)))
                .thenReturn(Optional.empty());
    }

    @Test
    void noRunAndNoEarlierClosedRun() {
        PayRunImpact result = impact.assess(TENANT_ID, LocalDate.of(2026, 12, 15));

        assertThat(result.firstPeriod()).isEqualTo("2026-12");
        assertThat(result.firstPeriodState()).isEqualTo(PeriodState.NO_RUN);
        assertThat(result.earlierOpenPeriod()).isNull();
        assertThat(result.message()).isEqualTo("The December 2026 pay run will use this salary.");
    }

    @Test
    void openRunWithEarlierOpenMonth() {
        PayRun decRun = mockRun("2026-12", PayRunStatus.DRAFT);
        PayRun octPaid = mockRun("2026-10", PayRunStatus.PAID);
        when(payRunRepository.findFirstByTenantIdAndPeriodAndRunTypeAndStatusNot(
                        TENANT_ID, "2026-12", PayRunType.REGULAR, PayRunStatus.CANCELLED))
                .thenReturn(Optional.of(decRun));
        when(payRunRepository.findFirstByTenantIdAndRunTypeAndStatusInOrderByPeriodDesc(
                        eq(TENANT_ID), eq(PayRunType.REGULAR), anyCollection()))
                .thenReturn(Optional.of(octPaid));

        PayRunImpact result = impact.assess(TENANT_ID, LocalDate.of(2026, 12, 15));

        assertThat(result.firstPeriod()).isEqualTo("2026-12");
        assertThat(result.firstPeriodState()).isEqualTo(PeriodState.OPEN_RUN);
        assertThat(result.earlierOpenPeriod()).isEqualTo("2026-11");
        assertThat(result.message())
                .isEqualTo(
                        "The December 2026 pay run will use this salary. November 2026 is not approved yet and will keep the old salary.");
    }

    @Test
    void computedRunMessage() {
        PayRun decComputed = mockRun("2026-12", PayRunStatus.COMPUTED);
        PayRun novApproved = mockRun("2026-11", PayRunStatus.APPROVED);
        when(payRunRepository.findFirstByTenantIdAndPeriodAndRunTypeAndStatusNot(
                        TENANT_ID, "2026-12", PayRunType.REGULAR, PayRunStatus.CANCELLED))
                .thenReturn(Optional.of(decComputed));
        when(payRunRepository.findFirstByTenantIdAndRunTypeAndStatusInOrderByPeriodDesc(
                        eq(TENANT_ID), eq(PayRunType.REGULAR), anyCollection()))
                .thenReturn(Optional.of(novApproved));

        PayRunImpact result = impact.assess(TENANT_ID, LocalDate.of(2026, 12, 15));

        assertThat(result.firstPeriodState()).isEqualTo(PeriodState.COMPUTED_RUN);
        assertThat(result.earlierOpenPeriod()).isNull();
        assertThat(result.message())
                .isEqualTo("The December 2026 pay run is already computed. Recompute it to use this salary.");
    }

    @Test
    void closedRunMessage() {
        PayRun decPaid = mockRun("2026-12", PayRunStatus.PAID);
        when(payRunRepository.findFirstByTenantIdAndPeriodAndRunTypeAndStatusNot(
                        TENANT_ID, "2026-12", PayRunType.REGULAR, PayRunStatus.CANCELLED))
                .thenReturn(Optional.of(decPaid));
        when(payRunRepository.findFirstByTenantIdAndRunTypeAndStatusInOrderByPeriodDesc(
                        eq(TENANT_ID), eq(PayRunType.REGULAR), anyCollection()))
                .thenReturn(Optional.of(decPaid));

        PayRunImpact result = impact.assess(TENANT_ID, LocalDate.of(2026, 12, 15));

        assertThat(result.firstPeriodState()).isEqualTo(PeriodState.CLOSED);
        assertThat(result.earlierOpenPeriod()).isNull();
        assertThat(result.message())
                .isEqualTo(
                        "December 2026 is already approved. That run will not change; the next run will use this salary.");
    }

    @Test
    void cancelledRunCountsAsNoRunAndEarlierOpenStillDetected() {
        PayRun novDraft = mockRun("2026-11", PayRunStatus.DRAFT);
        when(payRunRepository.findFirstByTenantIdAndRunTypeAndStatusNotOrderByPeriodAsc(
                        TENANT_ID, PayRunType.REGULAR, PayRunStatus.CANCELLED))
                .thenReturn(Optional.of(novDraft));

        PayRunImpact result = impact.assess(TENANT_ID, LocalDate.of(2026, 12, 15));

        assertThat(result.firstPeriodState()).isEqualTo(PeriodState.NO_RUN);
        assertThat(result.earlierOpenPeriod()).isEqualTo("2026-11");
    }

    @Test
    void futureEarlierOpenPeriodNotOffered() {
        PayRun decPaid = mockRun("2026-12", PayRunStatus.PAID);
        when(payRunRepository.findFirstByTenantIdAndRunTypeAndStatusInOrderByPeriodDesc(
                        eq(TENANT_ID), eq(PayRunType.REGULAR), anyCollection()))
                .thenReturn(Optional.of(decPaid));

        PayRunImpact result = impact.assess(TENANT_ID, LocalDate.of(2027, 2, 1));

        assertThat(result.firstPeriod()).isEqualTo("2027-02");
        assertThat(result.earlierOpenPeriod()).isNull();
    }

    private static PayRun mockRun(String period, PayRunStatus status) {
        PayRun run = mock(PayRun.class);
        when(run.getPeriod()).thenReturn(YearMonth.parse(period));
        when(run.getStatus()).thenReturn(status);
        return run;
    }
}
