package com.infinevo.payroll.payrun.check;

import com.infinevo.payroll.payrun.EmployeePayRun;
import com.infinevo.payroll.payrun.InclusionStatus;
import com.infinevo.payroll.payrun.PayRunStatus;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Employees with negative net pay after computation (W-114.35). */
@Component
@Order(9)
public class NegativeNetCheck implements PayRunCheckRule {

    public static final String CODE = "NEGATIVE_NET";
    public static final String LINK = "#lines";

    private static final Set<PayRunStatus> COMPUTED_OR_LATER =
            Set.of(PayRunStatus.COMPUTED, PayRunStatus.APPROVED, PayRunStatus.PAID);

    @Override
    public Optional<PayRunCheck> evaluate(PayRunCheckContext context) {
        if (!COMPUTED_OR_LATER.contains(context.payRun().getStatus())
                || context.payRun().getNegativeNetCount() <= 0) {
            return Optional.empty();
        }

        List<EmployeePayRun> matches = context.rows().stream()
                .filter(r -> r.getInclusionStatus() == InclusionStatus.INCLUDED
                        && r.getNetPay() != null
                        && r.getNetPay().compareTo(BigDecimal.ZERO) < 0)
                .toList();
        int count = !matches.isEmpty() ? matches.size() : context.payRun().getNegativeNetCount();

        List<PayRunCheckItem> items = new ArrayList<>();
        for (EmployeePayRun row : matches) {
            if (items.size() >= PayRunCheck.MAX_ITEMS) {
                break;
            }
            items.add(new PayRunCheckItem(
                    context.employeeNumber(row.getEmployeeId()),
                    context.employeeName(row.getEmployeeId()),
                    row.getNetPay().toPlainString()));
        }
        return Optional.of(new PayRunCheck(CODE, PayRunCheck.AFTER_COMPUTE, count, null, PayRunCheck.cap(items), LINK));
    }
}
