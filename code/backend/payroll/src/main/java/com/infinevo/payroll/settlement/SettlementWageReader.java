package com.infinevo.payroll.settlement;

import com.infinevo.payroll.component.Earning;
import com.infinevo.payroll.component.EarningRepository;
import com.infinevo.payroll.salary.EmployeeSalaryService;
import com.infinevo.payroll.salary.SalaryComponentItemResponse;
import com.infinevo.payroll.salary.SalaryNotFoundException;
import com.infinevo.payroll.salary.SalaryVersionResponse;
import com.infinevo.payroll.taxcalc.EarningKinds;
import com.infinevo.shared.tenant.TenantContext;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads the monthly Basic, DA and gross a settlement is worked out on (W-90), by the same rules as
 * gratuity (W-91): Basic by component code or earning type, DA by code, type or name, and a variable
 * earning (a bonus not paid every month) left out of the gross.
 */
@Component
public class SettlementWageReader {

    private static final Set<String> DA_NAMES = Set.of("DA", "DEARNESS ALLOWANCE");
    private static final int AVERAGE_MONTHS = 10;

    private final EmployeeSalaryService employeeSalaryService;
    private final EarningRepository earningRepository;

    public SettlementWageReader(EmployeeSalaryService employeeSalaryService, EarningRepository earningRepository) {
        this.employeeSalaryService =
                Objects.requireNonNull(employeeSalaryService, "employeeSalaryService must not be null");
        this.earningRepository = Objects.requireNonNull(earningRepository, "earningRepository must not be null");
    }

    /**
     * The wages of the salary in force on that day.
     *
     * @throws SalaryNotFoundException when the employee has no salary in force on that day
     */
    @Transactional(readOnly = true)
    public SettlementWages wagesOn(UUID employeeId, LocalDate day) {
        return wages(employeeSalaryService.getAsOf(employeeId, day), definitions());
    }

    /**
     * Average monthly Basic + DA over the ten months ending with the month of the last working day.
     * A month with no salary in force (before the employee's first salary) is left out of the average.
     */
    @Transactional(readOnly = true)
    public BigDecimal averageBasicAndDa(UUID employeeId, LocalDate lastWorkingDay) {
        Map<UUID, Earning> definitions = definitions();
        // One read of every version, newest first. Asking for each month in turn would throw for a month
        // before the first salary, and a throw inside this transaction spoils it even when caught.
        List<SalaryVersionResponse> versions = employeeSalaryService.listVersions(employeeId);
        YearMonth exitMonth = YearMonth.from(lastWorkingDay);
        BigDecimal sum = BigDecimal.ZERO;
        int months = 0;
        for (int back = 0; back < AVERAGE_MONTHS; back++) {
            YearMonth month = exitMonth.minusMonths(back);
            LocalDate day = back == 0 ? lastWorkingDay : month.atEndOfMonth();
            Optional<SalaryVersionResponse> salary = versions.stream()
                    .filter(version -> !version.cancelled()
                            && version.effectiveFrom() != null
                            && !version.effectiveFrom().isAfter(day))
                    .findFirst();
            if (salary.isEmpty()) {
                continue;
            }
            sum = sum.add(wages(salary.get(), definitions).basicAndDa());
            months++;
        }
        if (months == 0) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        return sum.divide(BigDecimal.valueOf(months), 2, RoundingMode.HALF_UP);
    }

    private Map<UUID, Earning> definitions() {
        Map<UUID, Earning> definitions = new HashMap<>();
        for (Earning earning : earningRepository.findAllByTenantIdAndDeletedFalse(TenantContext.require())) {
            definitions.put(earning.getId(), earning);
        }
        return definitions;
    }

    private static SettlementWages wages(SalaryVersionResponse salary, Map<UUID, Earning> definitions) {
        List<SalaryComponentItemResponse> earnings = salary.earnings() == null ? List.of() : salary.earnings();
        BigDecimal basic = BigDecimal.ZERO;
        BigDecimal da = BigDecimal.ZERO;
        BigDecimal gross = BigDecimal.ZERO;
        for (SalaryComponentItemResponse item : earnings) {
            if (!item.enabled() || item.monthlyAmount() == null) {
                continue;
            }
            Earning definition = definitions.get(item.componentId());
            if (definition != null && definition.isVariable()) {
                continue;
            }
            String earningType = definition != null ? definition.getEarningType() : null;
            gross = gross.add(item.monthlyAmount());
            if (EarningKinds.isBasic(item.componentCode(), earningType)) {
                basic = basic.add(item.monthlyAmount());
            } else if (isDa(item.componentCode()) || isDa(earningType) || isDa(item.componentName())) {
                da = da.add(item.monthlyAmount());
            }
        }
        return new SettlementWages(basic, da, gross);
    }

    private static boolean isDa(String value) {
        return value != null && DA_NAMES.contains(value.trim().toUpperCase(Locale.ROOT));
    }
}
