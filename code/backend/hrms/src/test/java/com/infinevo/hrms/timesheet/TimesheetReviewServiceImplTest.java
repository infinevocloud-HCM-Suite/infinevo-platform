package com.infinevo.hrms.timesheet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.hrms.project.ValidationException;
import com.infinevo.shared.tenant.TenantContext;
import java.time.LocalDate;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;

/** Unit tests for {@link TimesheetReviewServiceImpl#managed} employee and project filters (D-163). */
class TimesheetReviewServiceImplTest {

    private static final UUID UNUSED = new UUID(0L, 0L);

    private final UUID tenantId = UUID.randomUUID();
    private final UUID managerId = UUID.randomUUID();
    private final UUID projectA = UUID.randomUUID();
    private final UUID projectB = UUID.randomUUID();
    private final UUID employeeId = UUID.randomUUID();

    private TimesheetRepository timesheetRepository;
    private TimesheetAccessResolver accessResolver;
    private EmployeeService employeeService;
    private TimesheetNames names;
    private TimesheetReviewServiceImpl service;

    @BeforeEach
    void setUp() {
        TenantContext.set(tenantId);
        timesheetRepository = mock(TimesheetRepository.class);
        accessResolver = mock(TimesheetAccessResolver.class);
        employeeService = mock(EmployeeService.class);
        names = mock(TimesheetNames.class);
        service = new TimesheetReviewServiceImpl(timesheetRepository, accessResolver, employeeService, names);

        EmployeeResponse caller = mock(EmployeeResponse.class);
        when(caller.id()).thenReturn(managerId);
        when(employeeService.currentEmployee()).thenReturn(Optional.of(caller));
        when(accessResolver.managedProjectIds(tenantId, managerId)).thenReturn(Set.of(projectA));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("managed passes anyEmployee=true when employeeId is null")
    void managedWithoutEmployeeFilter() {
        when(timesheetRepository.pageOnProjects(any(), any(), any(), any(), any(), eq(true), eq(UNUSED), any()))
                .thenReturn(Page.empty());

        TimesheetPage result = service.managed(null, null, TimesheetStatus.APPROVED, null, null, 0, 20);

        assertThat(result.content()).isEmpty();
        verify(timesheetRepository)
                .pageOnProjects(
                        eq(tenantId),
                        eq(Set.of(projectA)),
                        eq(Set.of(TimesheetStatus.APPROVED)),
                        any(LocalDate.class),
                        any(LocalDate.class),
                        eq(true),
                        eq(UNUSED),
                        any());
    }

    @Test
    @DisplayName("managed passes anyEmployee=false and employeeId when filtering by employee and project")
    void managedWithEmployeeAndProjectFilter() {
        when(timesheetRepository.pageOnProjects(any(), any(), any(), any(), any(), eq(false), eq(employeeId), any()))
                .thenReturn(Page.empty());

        TimesheetPage result = service.managed(null, null, TimesheetStatus.APPROVED, projectA, employeeId, 0, 20);

        assertThat(result.content()).isEmpty();
        verify(timesheetRepository)
                .pageOnProjects(
                        eq(tenantId),
                        eq(Set.of(projectA)),
                        eq(Set.of(TimesheetStatus.APPROVED)),
                        any(LocalDate.class),
                        any(LocalDate.class),
                        eq(false),
                        eq(employeeId),
                        any());
    }

    @Test
    @DisplayName("managed rejects unmanaged projectId with ValidationException")
    void managedRejectsUnmanagedProject() {
        assertThatThrownBy(() -> service.managed(null, null, null, projectB, employeeId, 0, 20))
                .isInstanceOf(ValidationException.class);
    }
}
