package com.infinevo.payroll.payrun;

import java.util.Objects;
import java.util.UUID;

/**
 * A pay run reached {@code APPROVED}, {@code PAID} or {@code CANCELLED} (W-90.3). Published through
 * Spring's {@code ApplicationEventPublisher} inside the transaction that changes the status, so a
 * plain {@code @EventListener} runs in that transaction - its writes commit or roll back with the
 * status change - and a {@code @TransactionalEventListener} runs after it commits.
 *
 * @param from the status before the change
 * @param to the status after it: {@code APPROVED}, {@code PAID} or {@code CANCELLED}
 */
public record PayRunStatusChangedEvent(
        UUID tenantId, UUID payRunId, PayRunType type, PayRunStatus from, PayRunStatus to) {

    public PayRunStatusChangedEvent {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(payRunId, "payRunId must not be null");
        Objects.requireNonNull(type, "type must not be null");
        Objects.requireNonNull(from, "from must not be null");
        Objects.requireNonNull(to, "to must not be null");
    }
}
