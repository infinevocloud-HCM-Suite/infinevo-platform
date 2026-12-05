package com.infinevo.core.employee;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.infinevo.core.employee.detail.EmployeeEmploymentService;
import com.infinevo.core.org.DepartmentRepository;
import com.infinevo.core.org.DesignationRepository;
import com.infinevo.core.org.EmploymentTypeRepository;
import com.infinevo.core.org.WorkLocationRepository;
import com.infinevo.shared.identity.UserAccountRepository;
import com.infinevo.shared.identity.UserProfileSyncService;
import com.infinevo.shared.tenant.TenantContext;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * W-103.3 — {@link EmployeeService#terminate}, the exit process's "Mark as left": one write of the status, date,
 * reason and remarks, {@link EmployeeTerminatedEvent} published once, and an employee already terminated untouched.
 */
class EmployeeTerminateTest {

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final LocalDate JOINED = LocalDate.of(2020, 4, 1);
    private static final LocalDate LAST_DAY = LocalDate.of(2026, 11, 30);

    private EmployeeRepository repository;
    private ApplicationEventPublisher publisher;
    private EmployeeServiceImpl service;
    private Employee employee;

    @BeforeEach
    void setUp() {
        repository = mock(EmployeeRepository.class);
        publisher = mock(ApplicationEventPublisher.class);
        service = new EmployeeServiceImpl(
                repository,
                mock(DepartmentRepository.class),
                mock(DesignationRepository.class),
                mock(WorkLocationRepository.class),
                mock(UserAccountRepository.class),
                mock(UserProfileSyncService.class),
                mock(EmployeeEmploymentService.class),
                mock(EmploymentTypeRepository.class),
                mock(EmployeeLimitGuard.class),
                publisher);
        employee = new Employee(TENANT, "test");
        ReflectionTestUtils.setField(employee, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(employee, "employeeNumber", "E-1");
        ReflectionTestUtils.setField(employee, "firstName", "Asha");
        ReflectionTestUtils.setField(employee, "dateOfJoining", JOINED);
        ReflectionTestUtils.setField(employee, "status", EmploymentStatus.ACTIVE);
        when(repository.findByIdAndTenantIdAndDeletedFalse(employee.getId(), TENANT))
                .thenReturn(Optional.of(employee));
        when(repository.saveAndFlush(any(Employee.class))).thenAnswer(inv -> inv.getArgument(0));
        TenantContext.set(TENANT);
    }

    @AfterEach
    void unbind() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("An active employee becomes TERMINATED on the date, with reason and remarks, and one event")
    void terminatesAndPublishes() {
        EmployeeResponse saved =
                service.terminate(employee.getId(), LAST_DAY, "RESIGNATION", "Exit process", "hr-subject");

        assertThat(saved.status()).isEqualTo(EmploymentStatus.TERMINATED);
        assertThat(saved.terminationDate()).isEqualTo(LAST_DAY);
        assertThat(saved.terminationReason()).isEqualTo("RESIGNATION");
        assertThat(saved.terminationRemarks()).isEqualTo("Exit process");
        assertThat(employee.getUpdatedBy()).isEqualTo("hr-subject");
        ArgumentCaptor<EmployeeTerminatedEvent> event = ArgumentCaptor.forClass(EmployeeTerminatedEvent.class);
        verify(publisher).publishEvent(event.capture());
        assertThat(event.getValue().tenantId()).isEqualTo(TENANT);
        assertThat(event.getValue().employeeId()).isEqualTo(employee.getId());
        assertThat(event.getValue().terminationDate()).isEqualTo(LAST_DAY);
    }

    @Test
    @DisplayName("A suspended employee can be terminated too")
    void suspendedIsTerminated() {
        ReflectionTestUtils.setField(employee, "status", EmploymentStatus.SUSPENDED);

        assertThat(service.terminate(employee.getId(), LAST_DAY, "RETIREMENT", "Exit process", null)
                        .status())
                .isEqualTo(EmploymentStatus.TERMINATED);
    }

    @Test
    @DisplayName("An employee already TERMINATED is returned untouched and nothing is published")
    void alreadyTerminatedIsUntouched() {
        LocalDate earlier = LocalDate.of(2026, 10, 15);
        ReflectionTestUtils.setField(employee, "status", EmploymentStatus.TERMINATED);
        ReflectionTestUtils.setField(employee, "terminationDate", earlier);
        ReflectionTestUtils.setField(employee, "terminationReason", "OTHER");

        EmployeeResponse result = service.terminate(employee.getId(), LAST_DAY, "RESIGNATION", "Exit process", null);

        assertThat(result.terminationDate()).isEqualTo(earlier);
        assertThat(result.terminationReason()).isEqualTo("OTHER");
        verify(repository, never()).saveAndFlush(any(Employee.class));
        verify(publisher, never()).publishEvent(any());
    }

    @Test
    @DisplayName("No date, a date before joining, or a reason over 32 characters is a validation failure")
    void refusesBadInput() {
        assertThatThrownBy(() -> service.terminate(employee.getId(), null, "RESIGNATION", null, null))
                .isInstanceOf(EmployeeService.ValidationException.class);
        assertThatThrownBy(() -> service.terminate(employee.getId(), JOINED.minusDays(1), "RESIGNATION", null, null))
                .isInstanceOf(EmployeeService.ValidationException.class);
        assertThatThrownBy(() -> service.terminate(employee.getId(), LAST_DAY, "R".repeat(33), null, null))
                .isInstanceOf(EmployeeService.ValidationException.class);
        assertThat(employee.getStatus()).isEqualTo(EmploymentStatus.ACTIVE);
        verify(publisher, never()).publishEvent(any());
    }

    @Test
    @DisplayName("Another tenant's employee is not found")
    void otherTenantIsNotFound() {
        TenantContext.set(UUID.randomUUID());

        assertThatThrownBy(() -> service.terminate(employee.getId(), LAST_DAY, "RESIGNATION", null, null))
                .isInstanceOf(EmployeeService.NotFoundException.class);
    }
}
