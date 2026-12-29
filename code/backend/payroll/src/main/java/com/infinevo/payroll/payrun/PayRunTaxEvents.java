package com.infinevo.payroll.payrun;

import com.infinevo.payroll.taxcalc.recalc.event.TaxablePayChangedEvent;
import java.util.List;
import java.util.Locale;
import org.springframework.context.ApplicationEventPublisher;

/** Asks for a tax recalculation of everyone a pay run pays (W-128.2). */
final class PayRunTaxEvents {

    private PayRunTaxEvents() {}

    /**
     * One event per row, from the run's period start. Call inside the transaction that changed the run: the
     * listener acts only after it commits.
     *
     * @param change what happened to the run: {@code approved} or {@code computed}
     */
    static void publish(ApplicationEventPublisher publisher, PayRun run, List<EmployeePayRun> included, String change) {
        String type = run.getRunType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
        String reason = run.getPeriod() + " " + type + " run " + change;
        for (EmployeePayRun row : included) {
            publisher.publishEvent(
                    new TaxablePayChangedEvent(run.getTenantId(), row.getEmployeeId(), run.getPeriodStart(), reason));
        }
    }
}
