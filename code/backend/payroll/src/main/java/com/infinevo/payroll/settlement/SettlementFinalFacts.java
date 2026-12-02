package com.infinevo.payroll.settlement;

import com.infinevo.core.exit.FinalSettlementFacts;
import com.infinevo.core.tenant.TenantClock;
import com.infinevo.shared.entitlement.EntitlementService;
import com.infinevo.shared.entitlement.PlatformModule;
import com.infinevo.shared.tenant.TenantContext;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Payroll's answer to core's {@link FinalSettlementFacts} port (W-103.4): the latest settlement of a leaver that is
 * not cancelled, as HRMS's exit page, its cancel check and the relieving letter need it. Empty when the bound
 * tenant does not hold Payroll ({@code EntitlementService.holds}), so an HRMS-only company falls back to its own
 * relieving-letter rule.
 */
@Component
public class SettlementFinalFacts implements FinalSettlementFacts {

    private final FnfSettlementRepository settlements;
    private final ObjectProvider<EntitlementService> entitlements;
    private final ObjectProvider<TenantClock> tenantClock;

    public SettlementFinalFacts(
            FnfSettlementRepository settlements,
            ObjectProvider<EntitlementService> entitlements,
            ObjectProvider<TenantClock> tenantClock) {
        this.settlements = Objects.requireNonNull(settlements, "settlements must not be null");
        this.entitlements = entitlements;
        this.tenantClock = tenantClock;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<FinalSettlement> settlementOf(UUID tenantId, UUID employeeId) {
        if (tenantId == null || employeeId == null || !holdsPayroll(tenantId)) {
            return Optional.empty();
        }
        return settlements
                .findFirstByTenantIdAndEmployeeIdAndStatusNot(tenantId, employeeId, SettlementStatus.CANCELLED)
                .map(this::toFacts);
    }

    /** One query for the whole list; at most one settlement per employee is not cancelled (unique index). */
    @Override
    @Transactional(readOnly = true)
    public Map<UUID, Status> statusesOf(UUID tenantId, Collection<UUID> employeeIds) {
        Map<UUID, Status> statuses = new HashMap<>();
        if (tenantId == null || employeeIds == null || employeeIds.isEmpty() || !holdsPayroll(tenantId)) {
            return statuses;
        }
        List<UUID> ids =
                employeeIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return statuses;
        }
        for (FnfSettlement settlement :
                settlements.findByTenantIdAndEmployeeIdInAndStatusNot(tenantId, ids, SettlementStatus.CANCELLED)) {
            statuses.put(settlement.getEmployeeId(), toStatus(settlement.getStatus()));
        }
        return statuses;
    }

    private FinalSettlement toFacts(FnfSettlement settlement) {
        Status status = toStatus(settlement.getStatus());
        TenantClock clock = tenantClock == null ? null : tenantClock.getIfAvailable();
        java.time.LocalDate paidOn = settlement.getPaidAt() == null
                ? null
                : clock == null
                        ? settlement
                                .getPaidAt()
                                .atZone(TenantClock.DEFAULT_ZONE)
                                .toLocalDate()
                        : clock.dateOf(settlement.getPaidAt());
        return new FinalSettlement(status, settlement.getLastWorkingDay(), paidOn);
    }

    /** The three live statuses by name; a cancelled settlement is never read here. */
    static Status toStatus(SettlementStatus status) {
        return switch (status) {
            case DRAFT -> Status.DRAFT;
            case APPROVED -> Status.APPROVED;
            case PAID -> Status.PAID;
            case CANCELLED -> throw new IllegalArgumentException("a cancelled settlement has no live status");
        };
    }

    /**
     * Whether the tenant asked about holds Payroll. The entitlement check reads the bound tenant, so it is asked only
     * when that is the same tenant; with no entitlement service (a unit test) the answer is yes.
     */
    private boolean holdsPayroll(UUID tenantId) {
        EntitlementService service = entitlements == null ? null : entitlements.getIfAvailable();
        if (service == null) {
            return true;
        }
        Optional<UUID> bound = TenantContext.current();
        if (bound.isEmpty() || !bound.get().equals(tenantId)) {
            return true;
        }
        return service.holds(PlatformModule.PAYROLL);
    }
}
