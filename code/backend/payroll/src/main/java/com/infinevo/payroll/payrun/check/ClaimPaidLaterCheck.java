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

/** Approved claims created in this period or earlier that posted to a later month (W-114.35). */
@Component
@Order(2)
public class ClaimPaidLaterCheck implements PayRunCheckRule {

    public static final String CODE = "CLAIM_PAID_LATER";
    public static final String LINK = "/payroll/claims";

    private final ReimbursementClaimRepository claimRepository;

    public ClaimPaidLaterCheck(ReimbursementClaimRepository claimRepository) {
        this.claimRepository = claimRepository;
    }

    @Override
    public Optional<PayRunCheck> evaluate(PayRunCheckContext context) {
        String periodStr = context.payRun().getPeriod().toString();
        Instant periodEnd = context.payRun()
                .getPeriod()
                .atEndOfMonth()
                .plusDays(1)
                .atStartOfDay(ZoneOffset.UTC)
                .toInstant()
                .minusNanos(1);

        List<ReimbursementClaim> later = claimRepository
                .findByTenantIdAndStatusAndPostedPeriodGreaterThan(context.tenantId(), ClaimStatus.APPROVED, periodStr)
                .stream()
                .filter(c -> c.getCreatedAt() == null || !c.getCreatedAt().isAfter(periodEnd))
                .toList();
        if (later.isEmpty()) {
            return Optional.empty();
        }

        BigDecimal total = BigDecimal.ZERO;
        List<PayRunCheckItem> items = new ArrayList<>();
        for (ReimbursementClaim claim : later) {
            BigDecimal amt = claim.getApprovedAmount() != null ? claim.getApprovedAmount() : claim.getRequestedAmount();
            if (amt != null) {
                total = total.add(amt);
            }
            if (items.size() < PayRunCheck.MAX_ITEMS) {
                items.add(new PayRunCheckItem(
                        context.employeeNumber(claim.getEmployeeId()),
                        context.employeeName(claim.getEmployeeId()),
                        "Posted to " + claim.getPostedPeriod()));
            }
        }
        return Optional.of(new PayRunCheck(
                CODE, PayRunCheck.BEFORE_COMPUTE, later.size(), Money.of(total), PayRunCheck.cap(items), LINK));
    }
}
