package com.infinevo.payroll.settlement;

import com.infinevo.payroll.payrun.SalaryHold;
import java.time.YearMonth;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The salary of the exit month is held out of the monthly run while a settlement that is not cancelled
 * says it pays that salary itself (W-90.3). The pay run asks with the tenant given, also from the
 * worker, so the tenant is a query parameter and never read from the request.
 */
@Component
public class SettlementSalaryHold implements SalaryHold {

    private static final List<SettlementStatus> HOLDING =
            List.of(SettlementStatus.DRAFT, SettlementStatus.APPROVED, SettlementStatus.PAID);

    private final FnfSettlementRepository repository;

    public SettlementSalaryHold(FnfSettlementRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isHeld(UUID tenantId, UUID employeeId, YearMonth period) {
        if (tenantId == null || employeeId == null || period == null) {
            return false;
        }
        return repository.existsByTenantIdAndEmployeeIdAndSalaryHeldTrueAndStatusInAndLastWorkingDayBetween(
                tenantId, employeeId, HOLDING, period.atDay(1), period.atEndOfMonth());
    }
}
