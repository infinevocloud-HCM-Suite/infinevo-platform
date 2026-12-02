package com.infinevo.payroll.settlement;

import com.infinevo.payroll.payrun.PayRunStatusChangedEvent;
import com.infinevo.payroll.payrun.PayRunType;
import java.util.Objects;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Hears a final settlement pay run being paid or cancelled and moves its settlement (W-90.3). A plain
 * listener: it runs inside the transaction that changed the pay run, so both commit or neither does.
 */
@Component
public class SettlementPayRunListener {

    private final SettlementService settlementService;

    public SettlementPayRunListener(SettlementService settlementService) {
        this.settlementService = Objects.requireNonNull(settlementService, "settlementService must not be null");
    }

    @EventListener
    public void on(PayRunStatusChangedEvent event) {
        if (event.type() != PayRunType.FINAL_SETTLEMENT) {
            return;
        }
        settlementService.payRunStatusChanged(event);
    }
}
