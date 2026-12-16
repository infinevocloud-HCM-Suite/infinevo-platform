package com.infinevo.payroll.reimbursement;

import com.infinevo.core.tenant.TenantClock;
import com.infinevo.payroll.payrun.PayRun;
import com.infinevo.payroll.payrun.PayRunRepository;
import com.infinevo.payroll.payrun.PayRunStatus;
import com.infinevo.payroll.payrun.PayRunType;
import java.time.Clock;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Determines the starting period for posting an approved reimbursement claim (W-114.33):
 * {@code max(claim created month, month after the last APPROVED or PAID regular run)}, capped at
 * the approval month.
 */
@Service
public class ClaimPostingPeriod {

    private static final Set<PayRunStatus> CLOSED_STATUSES = EnumSet.of(PayRunStatus.APPROVED, PayRunStatus.PAID);

    private final PayRunRepository payRunRepository;
    private final Clock clock;
    private TenantClock tenantClock;

    @Autowired(required = false)
    void setTenantClock(TenantClock tenantClock) {
        this.tenantClock = tenantClock;
    }

    @Autowired
    public ClaimPostingPeriod(PayRunRepository payRunRepository) {
        this(payRunRepository, Clock.systemDefaultZone());
    }

    ClaimPostingPeriod(PayRunRepository payRunRepository, Clock clock) {
        this.payRunRepository = Objects.requireNonNull(payRunRepository, "payRunRepository must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public YearMonth startMonth(UUID tenantId, ReimbursementClaim claim) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(claim, "claim must not be null");

        // The tenant's time zone, as the pay run checks use, so a claim near midnight falls in one month.
        ZoneId zone = tenantClock != null && com.infinevo.shared.tenant.TenantContext.isBound()
                ? tenantClock.zone()
                : clock.getZone();
        YearMonth approvalMonth = YearMonth.from(clock.instant().atZone(zone));
        YearMonth claimMonth = claim.getCreatedAt() != null
                ? YearMonth.from(claim.getCreatedAt().atZone(zone))
                : approvalMonth;

        Optional<PayRun> lastClosed = payRunRepository.findFirstByTenantIdAndRunTypeAndStatusInOrderByPeriodDesc(
                tenantId, PayRunType.REGULAR, CLOSED_STATUSES);

        YearMonth earliestOpen =
                lastClosed.map(run -> run.getPeriod().plusMonths(1)).orElse(claimMonth);
        YearMonth start = claimMonth.isAfter(earliestOpen) ? claimMonth : earliestOpen;
        return start.isAfter(approvalMonth) ? approvalMonth : start;
    }
}
