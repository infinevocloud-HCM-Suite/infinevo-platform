package com.infinevo.payroll.payrun.check;

import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.tenant.TenantClock;
import com.infinevo.payroll.payrun.EmployeePayRun;
import com.infinevo.payroll.payrun.PayRun;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Shared pre-loaded data for all {@link PayRunCheckRule} evaluations on a single pay run. */
public record PayRunCheckContext(
        UUID tenantId,
        PayRun payRun,
        List<EmployeePayRun> rows,
        Optional<PayRun> lastPaidRun,
        List<EmployeePayRun> lastPaidRows,
        Map<UUID, EmployeeResponse> employeesById,
        ZoneId zone) {

    public PayRunCheckContext(
            UUID tenantId,
            PayRun payRun,
            List<EmployeePayRun> rows,
            Optional<PayRun> lastPaidRun,
            List<EmployeePayRun> lastPaidRows,
            Map<UUID, EmployeeResponse> employeesById) {
        this(tenantId, payRun, rows, lastPaidRun, lastPaidRows, employeesById, TenantClock.DEFAULT_ZONE);
    }

    /** The last instant of the run's period in the tenant's time zone (W-114.35). */
    public Instant periodEndInstant() {
        ZoneId z = zone != null ? zone : TenantClock.DEFAULT_ZONE;
        return payRun.getPeriod()
                .atEndOfMonth()
                .plusDays(1)
                .atStartOfDay(z)
                .toInstant()
                .minusNanos(1);
    }

    public String employeeName(UUID employeeId) {
        EmployeeResponse emp = employeesById.get(employeeId);
        if (emp == null) {
            return "";
        }
        String first = emp.firstName() != null ? emp.firstName().trim() : "";
        String last = emp.lastName() != null ? emp.lastName().trim() : "";
        return (first + " " + last).trim();
    }

    public String employeeNumber(UUID employeeId) {
        EmployeeResponse emp = employeesById.get(employeeId);
        return emp != null && emp.employeeNumber() != null ? emp.employeeNumber() : "";
    }
}
