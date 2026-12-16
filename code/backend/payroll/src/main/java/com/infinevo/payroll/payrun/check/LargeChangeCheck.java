package com.infinevo.payroll.payrun.check;

import com.infinevo.payroll.payrun.EmployeePayRun;
import com.infinevo.payroll.payrun.InclusionStatus;
import com.infinevo.payroll.payrun.LargeChangeRule;
import com.infinevo.payroll.payrun.PayRunStatus;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Employees with a large net-pay change compared to the last PAID regular run (W-114.35). */
@Component
@Order(8)
public class LargeChangeCheck implements PayRunCheckRule {

    public static final String CODE = "LARGE_CHANGE";
    public static final String LINK = "#lines";

    private static final Set<PayRunStatus> COMPUTED_OR_LATER =
            Set.of(PayRunStatus.COMPUTED, PayRunStatus.APPROVED, PayRunStatus.PAID);

    @Override
    public Optional<PayRunCheck> evaluate(PayRunCheckContext context) {
        if (!COMPUTED_OR_LATER.contains(context.payRun().getStatus())
                || context.lastPaidRun().isEmpty()) {
            return Optional.empty();
        }

        Map<UUID, BigDecimal> lastNetByEmp = new HashMap<>();
        for (EmployeePayRun row : context.lastPaidRows()) {
            if (row.getInclusionStatus() == InclusionStatus.INCLUDED && row.getEmployeeId() != null) {
                lastNetByEmp.put(row.getEmployeeId(), row.getNetPay());
            }
        }

        record Match(EmployeePayRun row, BigDecimal lastNet, BigDecimal delta) {}
        List<Match> matches = new ArrayList<>();
        for (EmployeePayRun row : context.rows()) {
            if (row.getInclusionStatus() != InclusionStatus.INCLUDED || row.getEmployeeId() == null) {
                continue;
            }
            BigDecimal lastNet = lastNetByEmp.get(row.getEmployeeId());
            if (lastNet != null && LargeChangeRule.isLargeChange(lastNet, row.getNetPay())) {
                matches.add(new Match(row, lastNet, LargeChangeRule.difference(lastNet, row.getNetPay())));
            }
        }
        if (matches.isEmpty()) {
            return Optional.empty();
        }

        matches.sort(Comparator.comparing((Match m) -> m.delta().abs()).reversed());
        List<PayRunCheckItem> items = new ArrayList<>();
        for (Match m : matches) {
            if (items.size() >= PayRunCheck.MAX_ITEMS) {
                break;
            }
            items.add(new PayRunCheckItem(
                    context.employeeNumber(m.row().getEmployeeId()),
                    context.employeeName(m.row().getEmployeeId()),
                    m.lastNet().toPlainString() + " -> " + m.row().getNetPay().toPlainString()));
        }
        return Optional.of(
                new PayRunCheck(CODE, PayRunCheck.AFTER_COMPUTE, matches.size(), null, PayRunCheck.cap(items), LINK));
    }
}
