package com.infinevo.hrms.performance;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.infinevo.core.employee.Employee;
import com.infinevo.core.employee.EmployeeRepository;
import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.core.employee.EmploymentStatus;
import com.infinevo.core.org.ReportingLine;
import com.infinevo.core.org.ReportingLineRepository;
import com.infinevo.core.tenant.TenantClock;
import com.infinevo.shared.authz.ActionSource;
import com.infinevo.shared.authz.PermissionService;
import com.infinevo.shared.tenant.TenantContext;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * The service's collaborators as mocks, for the W-106.1 unit tests: a tenant, a clock fixed on {@link #TODAY}, the
 * caller as an employee, the actions the caller holds, and the reviews and cycles the repositories answer.
 */
final class PerformanceFixture {

    static final LocalDate TODAY = LocalDate.of(2026, 11, 20);

    final UUID tenantId = UUID.randomUUID();
    final PerformanceCycleRepository cycles = mock(PerformanceCycleRepository.class);
    final PerformanceReviewRepository reviews = mock(PerformanceReviewRepository.class);
    final EmployeeRepository employees = mock(EmployeeRepository.class);
    final ReportingLineRepository lines = mock(ReportingLineRepository.class);
    final EmployeeService employeeService = mock(EmployeeService.class);
    final PermissionService permissions = mock(PermissionService.class);
    final TenantClock clock = mock(TenantClock.class);
    final ActionSource actionSource = mock(ActionSource.class);
    /** Employees whose sign-in lacks {@code review_team}; everyone else's holds it. A sign-in's id is the employee's. */
    final Set<UUID> nonRaters = new HashSet<>();

    final Set<String> held = new HashSet<>();
    final PerformanceReviewServiceImpl service;

    PerformanceFixture() {
        TenantContext.set(tenantId);
        when(clock.today()).thenAnswer(inv -> today);
        when(permissions.holds(any())).thenAnswer(inv -> held.contains(inv.getArgument(0, String.class)));
        when(employeeService.currentEmployee()).thenAnswer(inv -> Optional.ofNullable(caller));
        when(cycles.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(reviews.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(reviews.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));
        when(employees.findByTenantIdAndIdIn(eq(tenantId), anyCollection())).thenReturn(List.of());
        when(actionSource.actionsOf(eq(tenantId), any()))
                .thenAnswer(inv -> nonRaters.contains(inv.getArgument(1, UUID.class))
                        ? Set.of()
                        : Set.of(PerformanceReviewServiceImpl.REVIEW_TEAM));
        service = new PerformanceReviewServiceImpl(
                cycles, reviews, employees, lines, employeeService, permissions, actionSource, clock);
    }

    LocalDate today = TODAY;
    EmployeeResponse caller;

    void close() {
        TenantContext.clear();
    }

    /** The caller is the employee {@code id}, holding {@code actions}. */
    void actAs(UUID id, String... actions) {
        caller = mock(EmployeeResponse.class);
        when(caller.id()).thenReturn(id);
        held.clear();
        held.addAll(List.of(actions));
    }

    /** An ACTIVE cycle: self-review due 30 November, manager review due 10 December. */
    PerformanceCycle activeCycle() {
        PerformanceCycle cycle = draftCycle();
        cycle.activate(Instant.now(), "hr");
        return cycle;
    }

    PerformanceCycle draftCycle() {
        PerformanceCycle cycle = new PerformanceCycle(
                tenantId,
                "FY 2026 annual",
                LocalDate.of(2026, 4, 1),
                LocalDate.of(2027, 3, 31),
                LocalDate.of(2026, 11, 30),
                LocalDate.of(2026, 12, 10),
                "hr");
        ReflectionTestUtils.setField(cycle, "id", UUID.randomUUID());
        when(cycles.findByIdAndTenantId(cycle.getId(), tenantId)).thenReturn(Optional.of(cycle));
        when(cycles.findLockedByIdAndTenantId(cycle.getId(), tenantId)).thenReturn(Optional.of(cycle));
        when(cycles.findByTenantIdAndIdIn(eq(tenantId), anyCollection())).thenReturn(List.of(cycle));
        return cycle;
    }

    PerformanceReview review(PerformanceCycle cycle, UUID employeeId, UUID managerId) {
        PerformanceReview review = new PerformanceReview(tenantId, cycle.getId(), employeeId, managerId, "system");
        ReflectionTestUtils.setField(review, "id", UUID.randomUUID());
        when(reviews.findByIdAndTenantId(review.getId(), tenantId)).thenReturn(Optional.of(review));
        return review;
    }

    /** A review whose self-review is in, waiting for the manager. */
    PerformanceReview selfReviewed(PerformanceCycle cycle, UUID employeeId, UUID managerId) {
        PerformanceReview review = review(cycle, employeeId, managerId);
        review.submitSelfReview(4, "Good year", Instant.now(), "employee");
        return review;
    }

    Employee employee(UUID id, EmploymentStatus status) {
        Employee e = mock(Employee.class);
        when(e.getId()).thenReturn(id);
        when(e.getStatus()).thenReturn(status);
        when(e.getUserAccountId()).thenReturn(id);
        when(e.getFirstName()).thenReturn("Person");
        when(e.getLastName()).thenReturn(id.toString().substring(0, 4));
        when(employees.findByIdAndTenantIdAndDeletedFalse(id, tenantId)).thenReturn(Optional.of(e));
        return e;
    }

    ReportingLine line(UUID employeeId, UUID managerId) {
        Employee e = mock(Employee.class);
        when(e.getId()).thenReturn(employeeId);
        Employee m = mock(Employee.class);
        when(m.getId()).thenReturn(managerId);
        when(m.getUserAccountId()).thenReturn(managerId);
        ReportingLine line = mock(ReportingLine.class);
        when(line.getEmployee()).thenReturn(e);
        when(line.getManager()).thenReturn(m);
        return line;
    }

    List<ReportingLine> lines(ReportingLine... all) {
        return new ArrayList<>(List.of(all));
    }
}
