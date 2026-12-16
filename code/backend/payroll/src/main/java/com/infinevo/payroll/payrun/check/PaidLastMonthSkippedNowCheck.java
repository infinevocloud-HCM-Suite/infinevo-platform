package com.infinevo.payroll.payrun.check;

import com.infinevo.payroll.payrun.EmployeePayRun;
import com.infinevo.payroll.payrun.InclusionStatus;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Employees SKIPPED in this run who were INCLUDED in the last PAID regular run (W-114.35). */
@Component
@Order(5)
public class PaidLastMonthSkippedNowCheck implements PayRunCheckRule {

    public static final String CODE = "PAID_LAST_MONTH_SKIPPED_NOW";
    public static final String LINK = "/employees";

    @Override
    public Optional<PayRunCheck> evaluate(PayRunCheckContext context) {
        if (context.lastPaidRun().isEmpty()) {
            return Optional.empty();
        }
        Set<UUID> lastIncluded = context.lastPaidRows().stream()
                .filter(r -> r.getInclusionStatus() == InclusionStatus.INCLUDED && r.getEmployeeId() != null)
                .map(EmployeePayRun::getEmployeeId)
                .collect(Collectors.toSet());
        if (lastIncluded.isEmpty()) {
            return Optional.empty();
        }

        List<EmployeePayRun> matches = context.rows().stream()
                .filter(r -> r.getInclusionStatus() == InclusionStatus.SKIPPED
                        && r.getEmployeeId() != null
                        && lastIncluded.contains(r.getEmployeeId()))
                .toList();
        if (matches.isEmpty()) {
            return Optional.empty();
        }

        List<PayRunCheckItem> items = new ArrayList<>();
        for (EmployeePayRun row : matches) {
            if (items.size() >= PayRunCheck.MAX_ITEMS) {
                break;
            }
            items.add(new PayRunCheckItem(
                    context.employeeNumber(row.getEmployeeId()),
                    context.employeeName(row.getEmployeeId()),
                    row.getSkipReason() != null ? row.getSkipReason().name() : "SKIPPED"));
        }
        return Optional.of(
                new PayRunCheck(CODE, PayRunCheck.BEFORE_COMPUTE, matches.size(), null, PayRunCheck.cap(items), LINK));
    }
}
