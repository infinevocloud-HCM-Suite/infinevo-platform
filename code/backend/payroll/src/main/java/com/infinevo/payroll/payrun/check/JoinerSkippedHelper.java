package com.infinevo.payroll.payrun.check;

import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.payroll.payrun.EmployeePayRun;
import com.infinevo.payroll.payrun.InclusionStatus;
import com.infinevo.payroll.payrun.SkipReason;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

final class JoinerSkippedHelper {

    private JoinerSkippedHelper() {}

    static Optional<PayRunCheck> evaluate(PayRunCheckContext context, String code, SkipReason reason, String link) {
        YearMonth period = context.payRun().getPeriod();
        LocalDate start = period.atDay(1);
        LocalDate end = period.atEndOfMonth();

        List<EmployeePayRun> matches = new ArrayList<>();
        for (EmployeePayRun row : context.rows()) {
            if (row.getInclusionStatus() != InclusionStatus.SKIPPED || row.getSkipReason() != reason) {
                continue;
            }
            EmployeeResponse emp = context.employeesById().get(row.getEmployeeId());
            if (emp == null || emp.dateOfJoining() == null) {
                continue;
            }
            if (!emp.dateOfJoining().isBefore(start) && !emp.dateOfJoining().isAfter(end)) {
                matches.add(row);
            }
        }
        if (matches.isEmpty()) {
            return Optional.empty();
        }

        List<PayRunCheckItem> items = new ArrayList<>();
        for (EmployeePayRun row : matches) {
            if (items.size() >= PayRunCheck.MAX_ITEMS) {
                break;
            }
            EmployeeResponse emp = context.employeesById().get(row.getEmployeeId());
            items.add(new PayRunCheckItem(
                    context.employeeNumber(row.getEmployeeId()),
                    context.employeeName(row.getEmployeeId()),
                    "Joined " + emp.dateOfJoining()));
        }
        return Optional.of(
                new PayRunCheck(code, PayRunCheck.BEFORE_COMPUTE, matches.size(), null, PayRunCheck.cap(items), link));
    }
}
