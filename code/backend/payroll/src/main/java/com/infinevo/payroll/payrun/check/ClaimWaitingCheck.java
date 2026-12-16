package com.infinevo.payroll.payrun.check;

import com.infinevo.payroll.reimbursement.ClaimStatus;
import com.infinevo.payroll.reimbursement.ReimbursementClaim;
import com.infinevo.payroll.reimbursement.ReimbursementClaimRepository;
import com.infinevo.shared.money.Money;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Claims still SUBMITTED and created on or before the pay run period end (W-114.35). */
@Component
@Order(1)
public class ClaimWaitingCheck implements PayRunCheckRule {

    public static final String CODE = "CLAIM_WAITING";
    public static final String LINK = "/approvals";

    private final ReimbursementClaimRepository claimRepository;

    public ClaimWaitingCheck(ReimbursementClaimRepository claimRepository) {
        this.claimRepository = claimRepository;
    }

    @Override
    public Optional<PayRunCheck> evaluate(PayRunCheckContext context) {
        Instant periodEnd = context.payRun()
                .getPeriod()
                .atEndOfMonth()
                .plusDays(1)
                .atStartOfDay(ZoneOffset.UTC)
                .toInstant()
                .minusNanos(1);

        List<ReimbursementClaim> waiting = claimRepository.findByTenantIdAndStatusAndCreatedAtLessThanEqual(
                context.tenantId(), ClaimStatus.SUBMITTED, periodEnd);
        if (waiting.isEmpty()) {
            return Optional.empty();
        }

        BigDecimal total = BigDecimal.ZERO;
        List<PayRunCheckItem> items = new ArrayList<>();
        for (ReimbursementClaim claim : waiting) {
            BigDecimal req = claim.getRequestedAmount() != null ? claim.getRequestedAmount() : BigDecimal.ZERO;
            total = total.add(req);
            if (items.size() < PayRunCheck.MAX_ITEMS) {
                items.add(new PayRunCheckItem(
                        context.employeeNumber(claim.getEmployeeId()),
                        context.employeeName(claim.getEmployeeId()),
                        Money.of(req).toAmount().toPlainString()));
            }
        }
        return Optional.of(new PayRunCheck(
                CODE, PayRunCheck.BEFORE_COMPUTE, waiting.size(), Money.of(total), PayRunCheck.cap(items), LINK));
    }
}
