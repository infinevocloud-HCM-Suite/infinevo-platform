package com.infinevo.payroll.payrun.check;

import com.infinevo.payroll.payrun.EmployeePayRun;
import com.infinevo.payroll.payrun.InclusionStatus;
import com.infinevo.payroll.payrun.PayRunType;
import com.infinevo.payroll.taxdeclaration.FinancialYear;
import com.infinevo.payroll.tds.EmployeeTds;
import com.infinevo.payroll.tds.EmployeeTdsRepository;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * W-128.3: included employees whose TDS figure for the run's financial year was set by an officer and has a
 * newer automatic suggestion waiting (D-151). The pay run keeps using the officer's figure until the
 * suggestion is applied on the employee's TDS card, so the officer is told before computing. Regular runs
 * only: an off-cycle or settlement run carries no monthly TDS line.
 */
@Component
@Order(10)
public class TdsSuggestionPendingCheck implements PayRunCheckRule {

    public static final String CODE = "TDS_SUGGESTION_PENDING";
    public static final String LINK = "/employees";

    private final EmployeeTdsRepository tdsRepository;

    public TdsSuggestionPendingCheck(EmployeeTdsRepository tdsRepository) {
        this.tdsRepository = Objects.requireNonNull(tdsRepository, "tdsRepository must not be null");
    }

    @Override
    public Optional<PayRunCheck> evaluate(PayRunCheckContext context) {
        if (context.payRun().getRunType() != null && context.payRun().getRunType() != PayRunType.REGULAR) {
            return Optional.empty();
        }
        String fy = FinancialYear.of(context.payRun().getPeriod().atDay(1)).label();
        ZoneId zone = context.zone() != null ? context.zone() : ZoneId.of("Asia/Kolkata");

        List<PayRunCheckItem> items = new ArrayList<>();
        int count = 0;
        for (EmployeePayRun row : context.rows()) {
            if (row.getInclusionStatus() != InclusionStatus.INCLUDED || row.getEmployeeId() == null) {
                continue;
            }
            Optional<EmployeeTds> active = tdsRepository.findActive(context.tenantId(), row.getEmployeeId(), fy);
            if (active.isEmpty() || !active.get().hasSuggestion()) {
                continue;
            }
            count++;
            if (items.size() < PayRunCheck.MAX_ITEMS) {
                EmployeeTds tds = active.get();
                LocalDate suggestedOn = tds.getSuggestedAt().atZone(zone).toLocalDate();
                items.add(new PayRunCheckItem(
                        context.employeeNumber(row.getEmployeeId()),
                        context.employeeName(row.getEmployeeId()),
                        "Officer " + plain(tds.getAnnualTax()) + ", suggested " + plain(tds.getSuggestedAnnualTax())
                                + " on " + suggestedOn));
            }
        }
        if (count == 0) {
            return Optional.empty();
        }
        return Optional.of(
                new PayRunCheck(CODE, PayRunCheck.BEFORE_COMPUTE, count, null, PayRunCheck.cap(items), LINK));
    }

    private static String plain(java.math.BigDecimal amount) {
        return amount == null ? "-" : amount.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
