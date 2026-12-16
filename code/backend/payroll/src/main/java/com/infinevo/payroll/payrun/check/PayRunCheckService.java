package com.infinevo.payroll.payrun.check;

import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.payroll.payrun.EmployeePayRun;
import com.infinevo.payroll.payrun.EmployeePayRunRepository;
import com.infinevo.payroll.payrun.PayRun;
import com.infinevo.payroll.payrun.PayRunNotFoundException;
import com.infinevo.payroll.payrun.PayRunRepository;
import com.infinevo.payroll.payrun.PayRunStatus;
import com.infinevo.payroll.payrun.PayRunType;
import com.infinevo.shared.tenant.TenantContext;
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

        Optional<PayRun> lastPaidRun = payRunRepository
                .findFirstByTenantIdAndRunTypeAndStatusInOrderByPeriodDesc(
                        tenantId, PayRunType.REGULAR, Set.of(PayRunStatus.PAID))
                .filter(prev -> !prev.getId().equals(payRunId));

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
                new PayRunCheckContext(tenantId, run, rows, lastPaidRun, lastPaidRows, employeesById);

        List<PayRunCheck> results = new ArrayList<>();
        for (PayRunCheckRule rule : rules) {
            rule.evaluate(context).ifPresent(results::add);
        }
        return new PayRunChecksResponse(run.getId(), run.getPeriod().toString(), results);
    }
}
