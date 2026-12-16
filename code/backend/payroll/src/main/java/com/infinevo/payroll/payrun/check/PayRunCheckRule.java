package com.infinevo.payroll.payrun.check;

import java.util.Optional;

/** One deterministic check evaluated for a pay run (W-114.35). */
public interface PayRunCheckRule {

    Optional<PayRunCheck> evaluate(PayRunCheckContext context);
}
