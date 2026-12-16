package com.infinevo.payroll.payrun.check;

import com.infinevo.payroll.payrun.PayRun;
import com.infinevo.payroll.salary.CtcStructure;
import com.infinevo.payroll.salary.CtcStructureRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Salary versions created since the last PAID run with {@code effective_from} after period end (W-114.35). */
@Component
@Order(4)
public class RevisionAfterMonthCheck implements PayRunCheckRule {

    public static final String CODE = "REVISION_AFTER_MONTH";
    public static final String LINK = "/employees";

    private final CtcStructureRepository ctcRepository;

    public RevisionAfterMonthCheck(CtcStructureRepository ctcRepository) {
        this.ctcRepository = ctcRepository;
    }

    @Override
    public Optional<PayRunCheck> evaluate(PayRunCheckContext context) {
        LocalDate periodEnd = context.payRun().getPeriod().atEndOfMonth();
        Optional<PayRun> lastPaid = context.lastPaidRun();

        List<CtcStructure> versions;
        if (lastPaid.isPresent()) {
            Instant since = lastPaid.get().getApprovedAt() != null
                    ? lastPaid.get().getApprovedAt()
                    : lastPaid.get().getCreatedAt();
            versions = since != null
                    ? ctcRepository.findByTenantIdAndCancelledFalseAndEffectiveFromGreaterThanAndCreatedAtAfter(
                            context.tenantId(), periodEnd, since)
                    : ctcRepository.findByTenantIdAndCancelledFalseAndEffectiveFromGreaterThan(
                            context.tenantId(), periodEnd);
        } else {
            versions = ctcRepository.findByTenantIdAndCancelledFalseAndEffectiveFromGreaterThan(
                    context.tenantId(), periodEnd);
        }

        if (versions.isEmpty()) {
            return Optional.empty();
        }

        List<PayRunCheckItem> items = new ArrayList<>();
        for (CtcStructure v : versions) {
            if (items.size() >= PayRunCheck.MAX_ITEMS) {
                break;
            }
            items.add(new PayRunCheckItem(
                    context.employeeNumber(v.getEmployeeId()),
                    context.employeeName(v.getEmployeeId()),
                    "Effective " + v.getEffectiveFrom()));
        }
        return Optional.of(
                new PayRunCheck(CODE, PayRunCheck.BEFORE_COMPUTE, versions.size(), null, PayRunCheck.cap(items), LINK));
    }
}
