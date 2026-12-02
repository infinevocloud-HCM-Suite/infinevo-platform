package com.infinevo.payroll.settlement;

import com.infinevo.payroll.payrun.FinalTaxSettled;
import com.infinevo.payroll.payrun.SettledExit;
import com.infinevo.payroll.taxdeclaration.FinancialYear;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * What a monthly pay run needs to know about a settlement that is approved or paid (W-90): who is
 * settled and to which day, and whether the tax of the year was settled. A draft or cancelled
 * settlement says nothing here. The pay run asks with the tenant given, also from the worker, so the
 * tenant is a query parameter and never read from the request.
 */
@Component
public class SettlementPayRunFacts implements FinalTaxSettled, SettledExit {

    private static final List<SettlementStatus> FINAL = List.of(SettlementStatus.APPROVED, SettlementStatus.PAID);

    private final FnfSettlementRepository repository;
    private final FnfSettlementLineRepository lineRepository;

    public SettlementPayRunFacts(FnfSettlementRepository repository, FnfSettlementLineRepository lineRepository) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.lineRepository = Objects.requireNonNull(lineRepository, "lineRepository must not be null");
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, LocalDate> lastWorkingDays(UUID tenantId, LocalDate onOrBefore) {
        Map<UUID, LocalDate> days = new HashMap<>();
        if (tenantId == null || onOrBefore == null) {
            return days;
        }
        for (FnfSettlement settlement :
                repository.findByTenantIdAndStatusInAndLastWorkingDayLessThanEqual(tenantId, FINAL, onOrBefore)) {
            days.put(settlement.getEmployeeId(), settlement.getLastWorkingDay());
        }
        return days;
    }

    /**
     * Settled when the settlement carries a tax line that is switched on, for the exit month and every
     * later month of the same financial year. The exit month keeps the TDS its monthly run had deducted
     * when the settlement was approved; a later month carries none. A settlement with no tax line, or
     * with HR having switched it off, settles nothing: the monthly run deducts as it always does.
     */
    @Override
    @Transactional(readOnly = true)
    public Optional<BigDecimal> regularRunTds(UUID tenantId, UUID employeeId, YearMonth period) {
        if (tenantId == null || employeeId == null || period == null) {
            return Optional.empty();
        }
        FnfSettlement settlement = repository
                .findFirstByTenantIdAndEmployeeIdAndStatusIn(tenantId, employeeId, FINAL)
                .orElse(null);
        if (settlement == null || settlement.getLastWorkingDay() == null) {
            return Optional.empty();
        }
        YearMonth exitMonth = YearMonth.from(settlement.getLastWorkingDay());
        if (period.isBefore(exitMonth)
                || !FinancialYear.of(settlement.getLastWorkingDay())
                        .label()
                        .equals(FinancialYear.of(period.atDay(1)).label())) {
            return Optional.empty();
        }
        boolean taxLineOn = lineRepository
                .findByTenantIdAndSettlementIdOrderBySortOrderAscCreatedAtAscIdAsc(tenantId, settlement.getId())
                .stream()
                .anyMatch(line -> line.getCode() == SettlementLineCode.FINAL_TDS && line.isIncluded());
        if (!taxLineOn) {
            return Optional.empty();
        }
        BigDecimal carried = period.equals(exitMonth) && settlement.getExitMonthRunTds() != null
                ? settlement.getExitMonthRunTds()
                : BigDecimal.ZERO;
        return Optional.of(carried.setScale(2, RoundingMode.HALF_UP));
    }
}
