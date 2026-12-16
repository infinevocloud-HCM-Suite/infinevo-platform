package com.infinevo.payroll.reimbursement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.infinevo.payroll.payrun.PayRun;
import com.infinevo.payroll.payrun.PayRunRepository;
import com.infinevo.payroll.payrun.PayRunType;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class ClaimPostingPeriodTest {

    private static final UUID TENANT_ID = UUID.randomUUID();
    private static final Clock DEC_15_CLOCK = Clock.fixed(Instant.parse("2026-12-15T10:00:00Z"), ZoneOffset.UTC);

    private PayRunRepository payRunRepository;
    private ClaimPostingPeriod rule;

    @BeforeEach
    void setUp() {
        payRunRepository = mock(PayRunRepository.class);
        rule = new ClaimPostingPeriod(payRunRepository, DEC_15_CLOCK);
    }

    @Test
    @DisplayName("Claim month open: Nov claim approved in Dec with Oct last approved posts to Nov")
    void claimMonthOpen() {
        ReimbursementClaim claim = claimCreatedAt(Instant.parse("2026-11-25T09:00:00Z"));
        stubLastClosedRun(YearMonth.of(2026, 10));

        assertThat(rule.startMonth(TENANT_ID, claim)).isEqualTo(YearMonth.of(2026, 11));
    }

    @Test
    @DisplayName("Claim month closed: Nov claim approved in Dec with Nov approved posts to Dec")
    void claimMonthClosed() {
        ReimbursementClaim claim = claimCreatedAt(Instant.parse("2026-11-25T09:00:00Z"));
        stubLastClosedRun(YearMonth.of(2026, 11));

        assertThat(rule.startMonth(TENANT_ID, claim)).isEqualTo(YearMonth.of(2026, 12));
    }

    @Test
    @DisplayName("No run ever: Nov claim approved in Dec posts to Nov")
    void noRunEver() {
        ReimbursementClaim claim = claimCreatedAt(Instant.parse("2026-11-25T09:00:00Z"));
        when(payRunRepository.findFirstByTenantIdAndRunTypeAndStatusInOrderByPeriodDesc(
                        eq(TENANT_ID), eq(PayRunType.REGULAR), any()))
                .thenReturn(Optional.empty());

        assertThat(rule.startMonth(TENANT_ID, claim)).isEqualTo(YearMonth.of(2026, 11));
    }

    @Test
    @DisplayName("Approval two months later with both months open posts to Oct")
    void approvalTwoMonthsLaterBothOpen() {
        ReimbursementClaim claim = claimCreatedAt(Instant.parse("2026-10-10T09:00:00Z"));
        stubLastClosedRun(YearMonth.of(2026, 9));

        assertThat(rule.startMonth(TENANT_ID, claim)).isEqualTo(YearMonth.of(2026, 10));
    }

    private void stubLastClosedRun(YearMonth period) {
        PayRun run = mock(PayRun.class);
        when(run.getPeriod()).thenReturn(period);
        when(payRunRepository.findFirstByTenantIdAndRunTypeAndStatusInOrderByPeriodDesc(
                        eq(TENANT_ID), eq(PayRunType.REGULAR), any()))
                .thenReturn(Optional.of(run));
    }

    private static ReimbursementClaim claimCreatedAt(Instant createdAt) {
        ReimbursementClaim claim = new ReimbursementClaim(
                TENANT_ID,
                UUID.randomUUID(),
                UUID.randomUUID(),
                new BigDecimal("1000.00"),
                LocalDate.of(2026, 11, 25),
                "Travel",
                null,
                "emp");
        ReflectionTestUtils.setField(claim, "createdAt", createdAt);
        return claim;
    }
}
