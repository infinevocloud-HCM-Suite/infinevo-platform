package com.infinevo.payroll.payrun.check;

import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.core.tenant.TenantClock;
import com.infinevo.payroll.payrun.EmployeePayRun;
import com.infinevo.payroll.payrun.EmployeePayRunRepository;
import com.infinevo.payroll.payrun.PayRun;
import com.infinevo.payroll.payrun.PayRunNotFoundException;
import com.infinevo.payroll.payrun.PayRunRepository;
import com.infinevo.payroll.payrun.PayRunStatus;
import com.infinevo.payroll.payrun.PayRunType;
import com.infinevo.shared.tenant.TenantContext;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Evaluates all ordered {@link PayRunCheckRule}s for a pay run (W-114.35). */
@Service
public class PayRunCheckService {

    private final PayRunRepository payRunRepository;
    private final EmployeePayRunRepository employeePayRunRepository;
    private final EmployeeService employeeService;
    private final List<PayRunCheckRule> rules;
    private TenantClock tenantClock;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setTenantClock(TenantClock tenantClock) {
        this.tenantClock = tenantClock;
    }

    public PayRunCheckService(
            PayRunRepository payRunRepository,
            EmployeePayRunRepository employeePayRunRepository,
            EmployeeService employeeService,
            List<PayRunCheckRule> rules) {
        this.payRunRepository = Objects.requireNonNull(payRunRepository, "payRunRepository must not be null");
        this.employeePayRunRepository =
                Objects.requireNonNull(employeePayRunRepository, "employeePayRunRepository must not be null");
        this.employeeService = Objects.requireNonNull(employeeService, "employeeService must not be null");
        this.rules = List.copyOf(Objects.requireNonNull(rules, "rules must not be null"));
    }

    @Transactional(readOnly = true)
    public PayRunChecksResponse checks(UUID payRunId) {
        UUID tenantId = TenantContext.require();
        PayRun run = payRunRepository
                .findByIdAndTenantId(payRunId, tenantId)
                .orElseThrow(() -> new PayRunNotFoundException(payRunId));

        List<EmployeePayRun> rows = employeePayRunRepository.findByTenantIdAndPayrunId(tenantId, payRunId);

        // The last paid run before this run's month, not the newest paid run of any month.
        Optional<PayRun> lastPaidRun =
                payRunRepository.findFirstByTenantIdAndRunTypeAndStatusAndPeriodLessThanOrderByPeriodDesc(
                        tenantId,
                        PayRunType.REGULAR,
                        PayRunStatus.PAID,
                        run.getPeriod().toString());

        List<EmployeePayRun> lastPaidRows = lastPaidRun
                .map(prev -> employeePayRunRepository.findByTenantIdAndPayrunId(tenantId, prev.getId()))
                .orElse(List.of());

        Set<UUID> empIds = new HashSet<>();
        for (EmployeePayRun r : rows) {
            if (r.getEmployeeId() != null) {
                empIds.add(r.getEmployeeId());
            }
        }
        for (EmployeePayRun r : lastPaidRows) {
            if (r.getEmployeeId() != null) {
                empIds.add(r.getEmployeeId());
            }
        }
        Map<UUID, EmployeeResponse> employeesById =
                empIds.isEmpty() ? Map.of() : employeeService.findByIdInIncludingDeleted(empIds);

        PayRunCheckContext context =
                new PayRunCheckContext(tenantId, run, rows, lastPaidRun, lastPaidRows, employeesById, zone());

        List<PayRunCheck> results = new ArrayList<>();
        for (PayRunCheckRule rule : rules) {
            rule.evaluate(context).ifPresent(results::add);
        }
        return new PayRunChecksResponse(run.getId(), run.getPeriod().toString(), results);
    }

    private ZoneId zone() {
        return tenantClock != null ? tenantClock.zone() : TenantClock.DEFAULT_ZONE;
    }

    /** Check codes whose item detail is a pay amount (W-114.35). */
    private static final Set<String> AMOUNT_DETAIL_CODES = Set.of(
            LargeChangeCheck.CODE, NegativeNetCheck.CODE, ClaimWaitingCheck.CODE, TdsSuggestionPendingCheck.CODE);

    /**
     * The checks as a caller without {@code payroll.run.view_amounts} may see them: counts and names
     * stay, every amount and amount detail goes.
     */
    public static PayRunChecksResponse mask(PayRunChecksResponse response) {
        List<PayRunCheck> masked = new ArrayList<>(response.checks().size());
        for (PayRunCheck check : response.checks()) {
            List<PayRunCheckItem> items = check.items();
            if (AMOUNT_DETAIL_CODES.contains(check.code())) {
                items = items.stream()
                        .map(i -> new PayRunCheckItem(i.employeeNumber(), i.employeeName(), null))
                        .toList();
            }
            masked.add(new PayRunCheck(check.code(), check.when(), check.count(), null, items, check.link()));
        }
        return new PayRunChecksResponse(response.payRunId(), response.period(), List.copyOf(masked));
    }
}
