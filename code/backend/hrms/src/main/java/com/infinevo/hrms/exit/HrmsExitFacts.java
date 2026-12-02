package com.infinevo.hrms.exit;

import com.infinevo.core.exit.ExitFacts;
import com.infinevo.core.exit.ExitSummary;
import com.infinevo.core.tenant.TenantClock;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * HRMS's answer to core's {@link ExitFacts} port (W-103.4): the confirmed exit payroll's start form fills from.
 * Only a {@code CONFIRMED} or {@code LEFT} exit is told; one still waiting for the manager or HR is not.
 */
@Component
public class HrmsExitFacts implements ExitFacts {

    static final Set<ExitStatus> CONFIRMED_OR_LEFT = EnumSet.of(ExitStatus.CONFIRMED, ExitStatus.LEFT);

    private final EmployeeExitRepository exits;
    private final ExitClearanceRepository clearances;
    private final TenantClock tenantClock;

    public HrmsExitFacts(EmployeeExitRepository exits, ExitClearanceRepository clearances, TenantClock tenantClock) {
        this.exits = Objects.requireNonNull(exits, "exits must not be null");
        this.clearances = Objects.requireNonNull(clearances, "clearances must not be null");
        this.tenantClock = Objects.requireNonNull(tenantClock, "tenantClock must not be null");
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ExitSummary> confirmedExit(UUID tenantId, UUID employeeId) {
        if (tenantId == null || employeeId == null) {
            return Optional.empty();
        }
        return exits.findFirstByTenantIdAndEmployeeIdAndStatusIn(tenantId, employeeId, CONFIRMED_OR_LEFT)
                .map(exit -> new ExitSummary(
                        exit.getId(),
                        exit.getReason(),
                        exit.getNoticeDate(),
                        exit.getLastWorkingDay(),
                        exit.getRequiredNoticeDays(),
                        (int) clearances.countByTenantIdAndExitIdAndStatus(
                                tenantId, exit.getId(), ClearanceStatus.PENDING),
                        exit.getConfirmedAt() == null ? null : tenantClock.dateOf(exit.getConfirmedAt())));
    }
}
