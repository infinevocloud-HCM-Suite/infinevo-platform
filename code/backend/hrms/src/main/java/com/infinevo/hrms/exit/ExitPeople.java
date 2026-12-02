package com.infinevo.hrms.exit;

import com.infinevo.core.approval.ApprovalFlowType;
import com.infinevo.core.approval.ApprovalService;
import com.infinevo.core.employee.Employee;
import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.core.employee.detail.EmployeeEmploymentResponse;
import com.infinevo.core.employee.detail.EmployeeEmploymentService;
import com.infinevo.core.org.ReportingLineService;
import com.infinevo.core.tenant.TenantClock;
import com.infinevo.core.user.ActorNameService;
import com.infinevo.shared.authz.PermissionService;
import com.infinevo.shared.tenant.TenantContext;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Who is who in an exit (W-103): the leaver, the caller, the reporting manager on the day in the tenant's date, the
 * notice period on record, display names, and who may act as the exit's approver. {@code core} answers every one;
 * nothing here reads a table.
 *
 * <p>The approver of an exit is the leaver's reporting manager on the day, or whoever the approval engine says may
 * decide the exit's open {@code EXIT} step now: after an escalation (V289: three days) or a reassignment that is the
 * new assignee, and a delegate is written on the step when it starts ({@link ApprovalService#callerMayDecide}).
 */
@Component
class ExitPeople {

    private final EmployeeService employeeService;
    private final ReportingLineService reportingLines;
    private final TenantClock tenantClock;
    private final ObjectProvider<EmployeeEmploymentService> employment;
    private final ObjectProvider<ActorNameService> actorNames;
    // Read lazily: the approval engine reaches the exit outcome handler, which reaches this class.
    private final ObjectProvider<ApprovalService> approvals;
    private final PermissionService permissions;

    ExitPeople(
            EmployeeService employeeService,
            ReportingLineService reportingLines,
            TenantClock tenantClock,
            ObjectProvider<EmployeeEmploymentService> employment,
            ObjectProvider<ActorNameService> actorNames,
            ObjectProvider<ApprovalService> approvals,
            PermissionService permissions) {
        this.employeeService = Objects.requireNonNull(employeeService, "employeeService must not be null");
        this.reportingLines = Objects.requireNonNull(reportingLines, "reportingLines must not be null");
        this.tenantClock = Objects.requireNonNull(tenantClock, "tenantClock must not be null");
        this.employment = employment;
        this.actorNames = actorNames;
        this.approvals = Objects.requireNonNull(approvals, "approvals must not be null");
        this.permissions = Objects.requireNonNull(permissions, "permissions must not be null");
    }

    /** Whether the caller holds this action. */
    boolean holds(String action) {
        return permissions.holds(action);
    }

    /** Today in the bound tenant's time zone ({@code TenantClock}), never the server's date. */
    LocalDate today() {
        return tenantClock.today();
    }

    /** The employee in the bound tenant; {@code EmployeeService.NotFoundException} (404) when there is none. */
    EmployeeResponse employee(UUID employeeId) {
        return employeeService.get(employeeId);
    }

    /** These employees, soft-deleted ones included, in one read: a list names its leavers without a 404 midway. */
    Map<UUID, EmployeeResponse> employees(Collection<UUID> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        Map<UUID, EmployeeResponse> found = employeeService.findByIdInIncludingDeleted(
                ids.stream().filter(Objects::nonNull).toList());
        return found == null ? Map.of() : found;
    }

    Optional<EmployeeResponse> me() {
        return employeeService.currentEmployee();
    }

    Optional<UUID> myId() {
        return me().map(EmployeeResponse::id);
    }

    /** The leaver's reporting manager today, in the tenant's date. */
    Optional<UUID> managerOnTheDay(UUID employeeId) {
        List<Employee> chain = reportingLines.chainAbove(employeeId, today());
        if (chain == null || chain.isEmpty() || chain.get(0) == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(chain.get(0).getId());
    }

    /** Whether the caller is the leaver's reporting manager today. */
    boolean callerManages(UUID employeeId) {
        Optional<UUID> caller = myId();
        return caller.isPresent()
                && managerOnTheDay(employeeId).map(caller.get()::equals).orElse(false);
    }

    /**
     * Whether the caller acts as this exit's approver: the leaver's reporting manager today, or the one the approval
     * engine lets decide the exit's open step (an escalated approver, a reassignee or a delegate). The caller's
     * {@code hrms.exit.approve} is checked by the caller of this method.
     */
    boolean callerApproves(EmployeeExit exit) {
        if (exit == null) {
            return false;
        }
        if (callerManages(exit.getEmployeeId())) {
            return true;
        }
        return exit.getApprovalInstanceId() != null
                && approvals.getObject().callerMayDecide(exit.getApprovalInstanceId());
    }

    /**
     * What a list may show a caller who is an approver only: their direct reports today (one reporting-line read)
     * and the exits whose open step the engine lets them decide (one read of their pending steps). Never one read
     * per row.
     */
    ApproverScope approverScope() {
        Optional<UUID> caller = myId();
        Set<UUID> reports = new HashSet<>();
        if (caller.isPresent()) {
            List<UUID> direct = reportingLines.directReportIds(caller.get(), today());
            if (direct != null) {
                direct.stream().filter(Objects::nonNull).forEach(reports::add);
            }
        }
        Set<UUID> awaiting =
                approvals.getObject().subjectsCallerMayDecide(ApprovalFlowType.EXIT, ExitServiceImpl.SUBJECT_TABLE);
        return new ApproverScope(reports, awaiting == null ? Set.of() : awaiting);
    }

    /** See {@link #approverScope()}. */
    record ApproverScope(Set<UUID> reports, Set<UUID> awaitingExitIds) {

        boolean admits(EmployeeExit exit) {
            return reports.contains(exit.getEmployeeId()) || awaitingExitIds.contains(exit.getId());
        }
    }

    /** The notice period on the employee's employment terms, or null. */
    Integer noticePeriodDays(UUID employeeId) {
        EmployeeEmploymentService service = employment == null ? null : employment.getIfAvailable();
        if (service == null) {
            return null;
        }
        return service.find(employeeId)
                .map(EmployeeEmploymentResponse::noticePeriodDays)
                .orElse(null);
    }

    Map<UUID, String> names(Collection<UUID> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        Map<UUID, String> names = employeeService.displayNames(
                ids.stream().filter(Objects::nonNull).toList());
        return names == null ? Map.of() : names;
    }

    /** Display names for the subjects audit columns store (D-79); a subject with no account is absent. */
    Map<String, String> actorNames(Collection<String> actors) {
        ActorNameService service = actorNames == null ? null : actorNames.getIfAvailable();
        if (service == null || actors == null || actors.isEmpty()) {
            return Map.of();
        }
        return service.displayNames(actors.stream().filter(Objects::nonNull).toList());
    }

    UUID tenant() {
        return TenantContext.require();
    }
}
