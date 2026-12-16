package com.infinevo.payroll.payrun.check;

import com.infinevo.payroll.payrun.SkipReason;
import java.util.Optional;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Employees who joined in the period and were skipped for NO_BANK_DETAILS (W-114.35). */
@Component
@Order(7)
public class JoinerNoBankCheck implements PayRunCheckRule {

    public static final String CODE = "JOINER_NO_BANK";
    public static final String LINK = "/employees";

    @Override
    public Optional<PayRunCheck> evaluate(PayRunCheckContext context) {
        return JoinerSkippedHelper.evaluate(context, CODE, SkipReason.NO_BANK_DETAILS, LINK);
    }
}
