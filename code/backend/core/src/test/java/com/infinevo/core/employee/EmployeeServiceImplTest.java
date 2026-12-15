package com.infinevo.core.employee;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.infinevo.core.employee.detail.EmployeeEmploymentRequest;
import com.infinevo.core.employee.detail.EmployeeEmploymentResponse;
import com.infinevo.core.employee.detail.EmployeeEmploymentService;
import com.infinevo.core.org.DepartmentRepository;
import com.infinevo.core.org.DesignationRepository;
import com.infinevo.core.org.EmploymentType;
import com.infinevo.core.org.EmploymentTypeRepository;
import com.infinevo.core.org.WorkLocationRepository;
import com.infinevo.shared.identity.UserAccount;
import com.infinevo.shared.identity.UserAccountRepository;
import com.infinevo.shared.identity.UserProfileSyncService;
import com.infinevo.shared.impersonation.ActingAs;
import com.infinevo.shared.tenant.TenantContext;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * W-13.1 — validation, "soft delete excludes from read", and the status transitions (spec section 7).
 *
 * <p>The repository is a small in-memory stand-in rather than a set of one-shot stubs. The point of
 * the soft-delete test is that a delete followed by a read finds nothing, and a stub told to return
 * empty proves only that it was told to. Here the store keeps the row, the finder applies the same
 * {@code deleted} and {@code tenantId} predicates the generated query does, and the test fails if
 * {@link EmployeeServiceImpl} ever reads through a path that does not.
 *
 * <p>No Spring context, as {@code docs/CONVENTIONS.md} section 3 requires of a {@code *Test}. Row-level
 * security is not in scope here and cannot be — that is {@link EmployeeRlsIT}, against real Postgres.
 */
class EmployeeServiceImplTest {

    private static final UUID TENANT_A = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID TENANT_B = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final LocalDate JOINED = LocalDate.of(2026, 4, 1);

    private final Map<UUID, Employee> store = new LinkedHashMap<>();
    private EmployeeRepository repository;
    private DepartmentRepository departmentRepository;
    private DesignationRepository designationRepository;
    private WorkLocationRepository workLocationRepository;
    private UserAccountRepository userAccountRepository;
    private UserProfileSyncService userProfileSyncService;
    private EmployeeEmploymentService employmentService;
    private EmploymentTypeRepository employmentTypeRepository;
    private EmploymentType permanent;
    private EmploymentType contract;
    private EmployeeLimitGuard limitGuard;
    private EmployeeServiceImpl service;

    @BeforeEach
    void setUp() {
        store.clear();
        repository = mock(EmployeeRepository.class);
        departmentRepository = mock(DepartmentRepository.class);
        designationRepository = mock(DesignationRepository.class);
        workLocationRepository = mock(WorkLocationRepository.class);
        userAccountRepository = mock(UserAccountRepository.class);
        userProfileSyncService = mock(UserProfileSyncService.class);
        employmentService = mock(EmployeeEmploymentService.class);
        limitGuard = mock(EmployeeLimitGuard.class);
        when(employmentService.find(any(UUID.class))).thenReturn(Optional.empty());
        // W-125.1: tenant A's list holds PERMANENT (the default) and CONTRACT.
        employmentTypeRepository = mock(EmploymentTypeRepository.class);
        permanent = employmentType("PERMANENT", true, true);
        contract = employmentType("CONTRACT", false, true);
        when(employmentTypeRepository.findByTenantIdAndDefaultTypeTrue(TENANT_A))
                .thenReturn(Optional.of(permanent));
        for (EmploymentType t : List.of(permanent, contract)) {
            when(employmentTypeRepository.findByIdAndTenantId(t.getId(), TENANT_A))
                    .thenReturn(Optional.of(t));
        }
        service = new EmployeeServiceImpl(
                repository,
                departmentRepository,
                designationRepository,
                workLocationRepository,
                userAccountRepository,
                userProfileSyncService,
                employmentService,
                employmentTypeRepository,
                limitGuard);

        when(repository.saveAndFlush(any(Employee.class))).thenAnswer(inv -> put(inv.getArgument(0)));
        when(repository.save(any(Employee.class))).thenAnswer(inv -> put(inv.getArgument(0)));
        when(repository.findByIdAndTenantIdAndDeletedFalse(any(UUID.class), any(UUID.class)))
                .thenAnswer(inv -> {
                    UUID id = inv.getArgument(0);
                    UUID tenantId = inv.getArgument(1);
                    return Optional.ofNullable(store.get(id))
                            .filter(e -> e.getTenantId().equals(tenantId))
                            .filter(e -> !e.isDeleted());
                });
        when(repository.existsByTenantIdAndEmployeeNumber(any(UUID.class), anyString()))
                .thenAnswer(inv -> store.values().stream()
                        .anyMatch(e -> e.getTenantId().equals(inv.getArgument(0))
                                && e.getEmployeeNumber().equals(inv.getArgument(1))));
        when(repository.existsByTenantIdAndEmployeeNumberAndIdNot(any(UUID.class), anyString(), any(UUID.class)))
                .thenAnswer(inv -> store.values().stream()
                        .anyMatch(e -> e.getTenantId().equals(inv.getArgument(0))
                                && e.getEmployeeNumber().equals(inv.getArgument(1))
                                && !e.getId().equals(inv.getArgument(2))));
        when(repository.existsByTenantIdAndWorkEmailIgnoreCaseAndDeletedFalse(any(UUID.class), anyString()))
                .thenAnswer(inv -> store.values().stream()
                        .anyMatch(e -> e.getTenantId().equals(inv.getArgument(0))
                                && !e.isDeleted()
                                && e.getWorkEmail() != null
                                && e.getWorkEmail().equalsIgnoreCase(inv.getArgument(1))));
        when(repository.existsByTenantIdAndWorkEmailIgnoreCaseAndIdNotAndDeletedFalse(
                        any(UUID.class), anyString(), any(UUID.class)))
                .thenAnswer(inv -> store.values().stream()
                        .anyMatch(e -> e.getTenantId().equals(inv.getArgument(0))
                                && !e.isDeleted()
                                && e.getWorkEmail() != null
                                && e.getWorkEmail().equalsIgnoreCase(inv.getArgument(1))
                                && !e.getId().equals(inv.getArgument(2))));

        TenantContext.set(TENANT_A);
    }

    @AfterEach
    void unbind() {
        TenantContext.clear();
    }

    private static EmploymentType employmentType(String code, boolean isDefault, boolean active) {
        EmploymentType t = mock(EmploymentType.class);
        UUID id = UUID.randomUUID();
        when(t.getId()).thenReturn(id);
        when(t.getCode()).thenReturn(code);
        when(t.isDefaultType()).thenReturn(isDefault);
        when(t.isActive()).thenReturn(active);
        return t;
    }

    /** Stands in for the database default on {@code id}; Hibernate assigns it in the real thing. */
    private Employee put(Employee employee) {
        if (employee.getId() == null) {
            ReflectionTestUtils.setField(employee, "id", UUID.randomUUID());
        }
        store.put(employee.getId(), employee);
        return employee;
    }

    private static EmployeeRequest request(String employeeNumber) {
        return new EmployeeRequest(
                employeeNumber, "Asha", null, "Rao", "F", JOINED, null, null, null, null, null, null, null, null);
    }

    /** The same request, naming all three masters, for the tenant-scoped-finder test. */
    private static EmployeeRequest requestWithMasters(
            String employeeNumber, UUID departmentId, UUID designationId, UUID workLocationId) {
        return new EmployeeRequest(
                employeeNumber,
                "Asha",
                null,
                "Rao",
                "F",
                JOINED,
                null,
                null,
                null,
                null,
                null,
                departmentId,
                designationId,
                workLocationId);
    }

    // --- the tenant is never the caller's to state -------------------------------------------

    @Test
    @DisplayName("EmployeeRequest carries no tenant field — the tenant cannot be stated by a caller")
    void requestHasNoTenantField() {
        assertThat(EmployeeRequest.class.getRecordComponents())
                .extracting(java.lang.reflect.RecordComponent::getName)
                .noneMatch(name -> name.toLowerCase(java.util.Locale.ROOT).contains("tenant"));
    }

    @Test
    @DisplayName("With no tenant bound, nothing can be created or read")
    void unboundTenantIsRefused() {
        TenantContext.clear();

        assertThatThrownBy(() -> service.create(request("E-1")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("No tenant bound");
        assertThatThrownBy(() -> service.get(UUID.randomUUID())).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("An employee of another tenant is not readable, even by id")
    void anotherTenantsEmployeeIsNotReadable() {
        UUID otherId = service.create(request("E-1")).id();
        TenantContext.set(TENANT_B);

        assertThatThrownBy(() -> service.get(otherId)).isInstanceOf(EmployeeService.NotFoundException.class);
    }

    // --- validation ---------------------------------------------------------------------------

    @Test
    @DisplayName("Create returns the stored employee, defaulting status to ACTIVE and the portal to on")
    void createAppliesTheDefaults() {
        EmployeeResponse created = service.create(request("E-1"));

        assertThat(created.id()).isNotNull();
        assertThat(created.tenantId()).isEqualTo(TENANT_A);
        assertThat(created.employeeNumber()).isEqualTo("E-1");
        assertThat(created.status()).isEqualTo(EmploymentStatus.ACTIVE);
        assertThat(created.portalEnabled()).isTrue();
        assertThat(created.dateOfJoining()).isEqualTo(JOINED);
        assertThat(created.terminationDate()).isNull();
    }

    @Test
    @DisplayName("A blank employee number and a missing joining date are both reported, by field")
    void requiredFieldsAreReported() {
        EmployeeRequest bad = new EmployeeRequest(
                "   ", null, null, null, null, null, null, null, null, null, null, null, null, null);

        assertThatThrownBy(() -> service.create(bad))
                .isInstanceOf(EmployeeService.ValidationException.class)
                .extracting(e -> ((EmployeeService.ValidationException) e).fieldErrors())
                .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP)
                .containsKeys("employeeNumber", "firstName", "dateOfJoining");
    }

    @Test
    @DisplayName("A work email that is not an address is refused")
    void workEmailIsChecked() {
        EmployeeRequest bad = new EmployeeRequest(
                "E-1", "Asha", null, "Rao", null, JOINED, null, null, "asha-at-work", null, null, null, null, null);

        assertThatThrownBy(() -> service.create(bad)).isInstanceOf(EmployeeService.ValidationException.class);
    }

    @Test
    @DisplayName("Duplicate work email in the same tenant is rejected with a validation error")
    void duplicateWorkEmailIsRejected() {
        EmployeeRequest first = new EmployeeRequest(
                "E-1", "Asha", null, "Rao", null, JOINED, null, null, "asha@company.com", null, null, null, null, null);
        service.create(first);

        EmployeeRequest duplicate = new EmployeeRequest(
                "E-2", "Usha", null, "Rao", null, JOINED, null, null, "ASHA@company.com", null, null, null, null, null);

        assertThatThrownBy(() -> service.create(duplicate))
                .isInstanceOf(EmployeeService.ValidationException.class)
                .extracting(e -> ((EmployeeService.ValidationException) e).fieldErrors())
                .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP)
                .containsKey("workEmail");
    }

    @Test
    @DisplayName("A name typed in lower case is capitalised; a name with its own capitals is kept as typed")
    void employeeNamesAreFormattedToTitleCase() {
        EmployeeRequest request = new EmployeeRequest(
                "E-1",
                "asha",
                "a.K.",
                "d'Souza-McDonald",
                null,
                JOINED,
                null,
                null,
                "eng@company.com",
                null,
                null,
                null,
                null,
                null);
        EmployeeResponse response = service.create(request);

        assertThat(response.firstName()).isEqualTo("Asha");
        assertThat(response.middleName()).isEqualTo("a.K.");
        assertThat(response.lastName()).isEqualTo("d'Souza-McDonald");
    }

    @Test
    @DisplayName("BUG-D4-20: the termination reason and remarks are stored with the date and come back on the record")
    void terminationReasonAndRemarksAreStored() {
        UUID id = service.create(request("E-1")).id();

        EmployeeResponse left = service.update(id, terminated(JOINED.plusYears(1), "RESIGNATION", "Moved abroad."));

        assertThat(left.terminationReason()).isEqualTo("RESIGNATION");
        assertThat(left.terminationRemarks()).isEqualTo("Moved abroad.");
        assertThat(store.get(id).getTerminationReason()).isEqualTo("RESIGNATION");
    }

    @Test
    @DisplayName("BUG-D4-20: a reason or remarks on an employee who is not TERMINATED is a field error")
    void terminationReasonRefusedUnlessTerminated() {
        UUID id = service.create(request("E-1")).id();
        EmployeeRequest active = new EmployeeRequest(
                "E-1",
                "Asha",
                null,
                "Rao",
                null,
                JOINED,
                null,
                EmploymentStatus.ACTIVE,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                "RESIGNATION",
                null);

        assertThatThrownBy(() -> service.update(id, active))
                .isInstanceOf(EmployeeService.ValidationException.class)
                .hasMessageContaining("terminationReason");
    }

    @Test
    @DisplayName("An employee number longer than the column is refused before it reaches the database")
    void employeeNumberLengthIsChecked() {
        EmployeeRequest bad = request("E".repeat(65));

        assertThatThrownBy(() -> service.create(bad)).isInstanceOf(EmployeeService.ValidationException.class);
    }

    @Test
    @DisplayName("The same employee number twice in one tenant is a conflict, not a stack trace")
    void duplicateEmployeeNumberInOneTenant() {
        service.create(request("E-1"));

        assertThatThrownBy(() -> service.create(request("E-1")))
                .isInstanceOf(EmployeeService.DuplicateEmployeeNumberException.class)
                .hasMessageContaining("E-1")
                .hasMessageContaining("this tenant");
    }

    @Test
    @DisplayName("The same employee number in another tenant is legal — uniqueness is per tenant")
    void sameEmployeeNumberInAnotherTenantIsFine() {
        service.create(request("E-1"));
        TenantContext.set(TENANT_B);

        EmployeeResponse other = service.create(request("E-1"));

        assertThat(other.tenantId()).isEqualTo(TENANT_B);
        assertThat(other.employeeNumber()).isEqualTo("E-1");
    }

    // --- soft delete --------------------------------------------------------------------------

    @Test
    @DisplayName("Delete hides the employee from every read, and does not remove the row")
    void softDeleteExcludesFromRead() {
        UUID id = service.create(request("E-1")).id();

        service.delete(id);

        assertThatThrownBy(() -> service.get(id)).isInstanceOf(EmployeeService.NotFoundException.class);
        assertThat(store).containsKey(id);
        assertThat(store.get(id).isDeleted()).isTrue();
    }

    @Test
    @DisplayName("A deleted employee cannot be updated or deleted again")
    void deletedEmployeeIsGoneForEveryOperation() {
        UUID id = service.create(request("E-1")).id();
        service.delete(id);

        assertThatThrownBy(() -> service.update(id, request("E-1")))
                .isInstanceOf(EmployeeService.NotFoundException.class);
        assertThatThrownBy(() -> service.delete(id)).isInstanceOf(EmployeeService.NotFoundException.class);
    }

    @Test
    @DisplayName("A deleted employee keeps its number — the index covers deleted rows too")
    void aDeletedNumberStaysSpent() {
        UUID id = service.create(request("E-1")).id();
        service.delete(id);

        assertThatThrownBy(() -> service.create(request("E-1")))
                .isInstanceOf(EmployeeService.DuplicateEmployeeNumberException.class);
    }

    @Test
    @DisplayName("Only the employee-number index means duplicate; any other constraint is rethrown")
    void unrelatedConstraintViolationIsNotReportedAsADuplicate() {
        // The catch in save() used to translate EVERY DataIntegrityViolationException into
        // DuplicateEmployeeNumberException. A foreign-key failure on tenant_id — a token naming a
        // tenant with no core.tenant row, which V010__employee.sql:6 allows — was then reported as
        // "employee number E-1 is already in use in this tenant". The cause was swallowed and the
        // message was false. This asserts the real exception now escapes instead.
        DataIntegrityViolationException foreignKeyFailure = new DataIntegrityViolationException(
                "could not execute statement",
                new RuntimeException("ERROR: insert or update on table \"employee\" violates foreign key"
                        + " constraint \"employee_tenant_id_fkey\""));
        when(repository.saveAndFlush(any(Employee.class))).thenThrow(foreignKeyFailure);

        assertThatThrownBy(() -> service.create(request("E-1")))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("could not execute statement");
    }

    @Test
    @DisplayName("A violation naming the employee-number index is still reported as a duplicate")
    void theEmployeeNumberIndexIsStillTranslated() {
        DataIntegrityViolationException duplicate = new DataIntegrityViolationException(
                "could not execute statement",
                new RuntimeException("ERROR: duplicate key value violates unique constraint"
                        + " \"idx_employee_tenant_employee_number\""));
        when(repository.saveAndFlush(any(Employee.class))).thenThrow(duplicate);

        assertThatThrownBy(() -> service.create(request("E-1")))
                .isInstanceOf(EmployeeService.DuplicateEmployeeNumberException.class);
    }

    @Test
    @DisplayName("All three masters are looked up by id AND the BOUND tenant — never findById")
    void allThreeMastersAreResolvedThroughTheTenantScopedFinder() {
        // This exists because EmployeeAssignmentIT cannot prove it. That test runs as app_user,
        // where row-level security hides another tenant's master regardless of what the service
        // does — swapping findByIdAndTenantId for findById was tried and the IT stayed green. RLS is
        // the boundary that matters and it works; this asserts the service is not leaning on it.
        //
        // Each mock answers findById with a row and findByIdAndTenantId with nothing, which is what
        // a cross-tenant id looks like to a caller that is NOT relying on the database to filter.
        //
        // The tenant is asserted as TENANT_A, not any(UUID.class). An earlier version of this test
        // used the loose matcher and so proved only the finder's NAME — passing a wrong tenant id
        // would have kept it green, which is most of what could go wrong here. It also covered
        // department alone, so specialising designation or work-location resolution later would have
        // gone unnoticed; all three go through one generic resolve() today and this holds them there.
        UUID foreignDepartment = UUID.randomUUID();
        UUID foreignDesignation = UUID.randomUUID();
        UUID foreignWorkLocation = UUID.randomUUID();
        when(departmentRepository.findById(any(UUID.class)))
                .thenReturn(Optional.of(mock(com.infinevo.core.org.Department.class)));
        when(designationRepository.findById(any(UUID.class)))
                .thenReturn(Optional.of(mock(com.infinevo.core.org.Designation.class)));
        when(workLocationRepository.findById(any(UUID.class)))
                .thenReturn(Optional.of(mock(com.infinevo.core.org.WorkLocation.class)));
        when(departmentRepository.findByIdAndTenantId(any(UUID.class), any(UUID.class)))
                .thenReturn(Optional.empty());
        when(designationRepository.findByIdAndTenantId(any(UUID.class), any(UUID.class)))
                .thenReturn(Optional.empty());
        when(workLocationRepository.findByIdAndTenantId(any(UUID.class), any(UUID.class)))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(
                        requestWithMasters("E-1", foreignDepartment, foreignDesignation, foreignWorkLocation)))
                .isInstanceOf(EmployeeService.ValidationException.class);

        verify(departmentRepository).findByIdAndTenantId(eq(foreignDepartment), eq(TENANT_A));
        verify(designationRepository).findByIdAndTenantId(eq(foreignDesignation), eq(TENANT_A));
        verify(workLocationRepository).findByIdAndTenantId(eq(foreignWorkLocation), eq(TENANT_A));
        verify(departmentRepository, never()).findById(any(UUID.class));
        verify(designationRepository, never()).findById(any(UUID.class));
        verify(workLocationRepository, never()).findById(any(UUID.class));
    }

    // --- status transitions -------------------------------------------------------------------

    @Test
    @DisplayName("ACTIVE to SUSPENDED and back again")
    void suspendAndReinstate() {
        UUID id = service.create(request("E-1")).id();

        assertThat(service.update(id, withStatus(EmploymentStatus.SUSPENDED, null))
                        .status())
                .isEqualTo(EmploymentStatus.SUSPENDED);
        assertThat(service.update(id, withStatus(EmploymentStatus.ACTIVE, null)).status())
                .isEqualTo(EmploymentStatus.ACTIVE);
    }

    @Test
    @DisplayName("Termination needs a termination date")
    void terminationRequiresADate() {
        UUID id = service.create(request("E-1")).id();

        assertThatThrownBy(() -> service.update(id, withStatus(EmploymentStatus.TERMINATED, null)))
                .isInstanceOf(EmployeeService.ValidationException.class)
                .hasMessageContaining("terminationDate");
    }

    @Test
    @DisplayName("A termination date before the joining date is refused")
    void terminationCannotPrecedeJoining() {
        UUID id = service.create(request("E-1")).id();

        assertThatThrownBy(() -> service.update(id, withStatus(EmploymentStatus.TERMINATED, JOINED.minusDays(1))))
                .isInstanceOf(EmployeeService.ValidationException.class)
                .hasMessageContaining("cannot precede");
    }

    @Test
    @DisplayName("A termination date on a still-employed person is refused")
    void terminationDateWithoutTermination() {
        UUID id = service.create(request("E-1")).id();

        assertThatThrownBy(() -> service.update(id, withStatus(EmploymentStatus.ACTIVE, JOINED.plusDays(30))))
                .isInstanceOf(EmployeeService.ValidationException.class);
    }

    @Test
    @DisplayName("A terminated employee can be reactivated to ACTIVE")
    void reactivateTerminatedEmployee() {
        UUID id = service.create(request("E-1")).id();
        service.update(id, withStatus(EmploymentStatus.TERMINATED, JOINED.plusYears(1)));

        EmployeeResponse reactivated = service.update(id, withStatus(EmploymentStatus.ACTIVE, null));
        assertThat(reactivated.status()).isEqualTo(EmploymentStatus.ACTIVE);
        assertThat(reactivated.terminationDate()).isNull();
    }

    @Test
    @DisplayName(
            "W-73.6: the transition into TERMINATED publishes EmployeeTerminatedEvent once, with the tenant and date")
    void terminationPublishesOneEvent() {
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
        service = new EmployeeServiceImpl(
                repository,
                departmentRepository,
                designationRepository,
                workLocationRepository,
                userAccountRepository,
                userProfileSyncService,
                employmentService,
                employmentTypeRepository,
                limitGuard,
                publisher);
        UUID id = service.create(request("E-1")).id();
        service.update(id, withStatus(EmploymentStatus.SUSPENDED, null));
        verify(publisher, never()).publishEvent(any(EmployeeTerminatedEvent.class));

        LocalDate left = JOINED.plusYears(1);
        service.update(id, withStatus(EmploymentStatus.TERMINATED, left));
        // A later update of a leaver that keeps TERMINATED is not a second transition.
        service.update(id, withStatus(EmploymentStatus.TERMINATED, left));

        // The create also published W-102's EmployeeCreatedEvent; only the termination events count here.
        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(publisher, org.mockito.Mockito.atLeastOnce()).publishEvent(events.capture());
        List<EmployeeTerminatedEvent> terminated = events.getAllValues().stream()
                .filter(EmployeeTerminatedEvent.class::isInstance)
                .map(EmployeeTerminatedEvent.class::cast)
                .toList();
        assertThat(terminated).hasSize(1);
        assertThat(terminated.get(0).tenantId()).isEqualTo(TENANT_A);
        assertThat(terminated.get(0).employeeId()).isEqualTo(id);
        assertThat(terminated.get(0).terminationDate()).isEqualTo(left);
    }

    @Test
    @DisplayName("W-102: create publishes EmployeeCreatedEvent once, with the tenant and the saved employee's id")
    void createPublishesOneCreatedEvent() {
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
        service = new EmployeeServiceImpl(
                repository,
                departmentRepository,
                designationRepository,
                workLocationRepository,
                userAccountRepository,
                userProfileSyncService,
                employmentService,
                employmentTypeRepository,
                limitGuard,
                publisher);
        UUID id = service.create(request("E-1")).id();
        service.update(id, withStatus(EmploymentStatus.SUSPENDED, null));

        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(publisher, org.mockito.Mockito.atLeastOnce()).publishEvent(events.capture());
        List<EmployeeCreatedEvent> created = events.getAllValues().stream()
                .filter(EmployeeCreatedEvent.class::isInstance)
                .map(EmployeeCreatedEvent.class::cast)
                .toList();
        assertThat(created).singleElement().satisfies(e -> {
            assertThat(e.tenantId()).isEqualTo(TENANT_A);
            assertThat(e.employeeId()).isEqualTo(id);
        });
    }

    @Test
    @DisplayName("An update that omits the status leaves it alone, rather than reviving a leaver")
    void omittedStatusIsNotAChange() {
        UUID id = service.create(request("E-1")).id();
        service.update(id, withStatus(EmploymentStatus.SUSPENDED, null));

        EmployeeResponse updated = service.update(
                id,
                new EmployeeRequest(
                        "E-1", "Asha", null, "Rao", null, JOINED, null, null, null, null, null, null, null, null));

        assertThat(updated.status()).isEqualTo(EmploymentStatus.SUSPENDED);
    }

    @Test
    @DisplayName("The portal flag can be turned off, and stays off")
    void portalFlagIsSettable() {
        UUID id = service.create(request("E-1")).id();

        EmployeeResponse updated = service.update(
                id,
                new EmployeeRequest(
                        "E-1", "Asha", null, "Rao", null, JOINED, null, null, null, null, false, null, null, null));

        assertThat(updated.portalEnabled()).isFalse();
    }

    @Test
    @DisplayName("currentEmployee returns empty when no authenticated user or no link")
    void currentEmployeeReturnsEmptyWhenNoLink() {
        assertThat(service.currentEmployee()).isEmpty();
    }

    @Test
    @DisplayName("D-170: currentEmployee is the acting-as target's employee, not the real login's")
    void currentEmployeeFollowsActingAsTarget() {
        UUID targetAccountId = UUID.randomUUID();
        UUID targetId = service.create(request("E-9")).id();
        Employee target = store.get(targetId);
        target.setUserAccountId(targetAccountId);
        when(repository.findByTenantIdAndUserAccountIdAndDeletedFalse(TENANT_A, targetAccountId))
                .thenReturn(Optional.of(target));
        ActingAs.set(new ActingAs.Impersonation(
                UUID.randomUUID(), targetAccountId, UUID.randomUUID(), "target@example.com", Set.of()));
        try {
            assertThat(service.currentEmployee()).isPresent();
            assertThat(service.currentEmployee().get().employeeNumber()).isEqualTo("E-9");
        } finally {
            ActingAs.clear();
        }
    }

    @Test
    @DisplayName("D-170: a bootstrap acting-as session has no employee")
    void currentEmployeeEmptyForBootstrapActingAs() {
        ActingAs.set(new ActingAs.Impersonation(UUID.randomUUID(), null, UUID.randomUUID(), null, Set.of()));
        try {
            assertThat(service.currentEmployee()).isEmpty();
        } finally {
            ActingAs.clear();
        }
    }

    @Test
    @DisplayName("linkLogin throws ValidationException when user account not found in tenant")
    void linkLoginThrowsValidationExceptionWhenUserAccountNotFound() {
        UUID empId = service.create(request("E-1")).id();
        UUID userAccountId = UUID.randomUUID();
        when(userAccountRepository.findById(userAccountId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.linkLogin(empId, userAccountId))
                .isInstanceOf(EmployeeService.ValidationException.class);
    }

    @Test
    @DisplayName("Delete releases the login link, so a rehire's new record can take the same account")
    void deleteClearsTheLoginLink() {
        UUID userAccountId = UUID.randomUUID();
        UserAccount account = mock(UserAccount.class);
        when(account.getTenantId()).thenReturn(TENANT_A);
        when(userAccountRepository.findById(userAccountId)).thenReturn(Optional.of(account));

        UUID first = service.create(request("E-1")).id();
        assertThat(service.linkLogin(first, userAccountId).userAccountId()).isEqualTo(userAccountId);

        service.delete(first);
        assertThat(store.get(first).getUserAccountId()).isNull();

        // Postgres would now find no live row for this account; the stub mirrors that.
        when(repository.findByTenantIdAndUserAccountIdAndDeletedFalse(TENANT_A, userAccountId))
                .thenReturn(Optional.empty());
        UUID rehire = service.create(request("E-2")).id();
        assertThat(service.linkLogin(rehire, userAccountId).userAccountId()).isEqualTo(userAccountId);
    }

    // --- D-40: gender vocabulary and the employment terms on create ------------------------------

    @Test
    @DisplayName("D-40: gender is stored as one of the four names, whatever unambiguous spelling arrives")
    void genderIsNormalised() {
        assertThat(service.create(withGender("E-1", "F")).gender()).isEqualTo("FEMALE");
        assertThat(service.create(withGender("E-2", "male")).gender()).isEqualTo("MALE");
        assertThat(service.create(withGender("E-3", "Other")).gender()).isEqualTo("OTHER");
        assertThat(service.create(withGender("E-4", "UNDISCLOSED")).gender()).isEqualTo("UNDISCLOSED");
        assertThat(service.create(withGender("E-5", null)).gender()).isNull();
    }

    @Test
    @DisplayName("D-40: a gender outside the vocabulary is a field error")
    void unknownGenderIsRefused() {
        assertThat(fieldErrors(() -> service.create(withGender("E-1", "Martian"))))
                .containsEntry("gender", "gender must be one of MALE, FEMALE, OTHER, UNDISCLOSED");
    }

    @Test
    @DisplayName("D-40: the notice period is 0 to 365 days, both ends included")
    void noticePeriodBounds() {
        assertThat(fieldErrors(() -> service.create(withTerms("E-1", null, null, -1))))
                .containsKey("noticePeriodDays");
        assertThat(fieldErrors(() -> service.create(withTerms("E-1", null, null, 366))))
                .containsKey("noticePeriodDays");

        assertThat(service.create(withTerms("E-1", null, null, 0)).id()).isNotNull();
        assertThat(service.create(withTerms("E-2", null, null, 365)).id()).isNotNull();
    }

    @Test
    @DisplayName("D-40: probation cannot end before the joining date; ending on it is allowed")
    void probationCannotPrecedeJoining() {
        assertThat(fieldErrors(() -> service.create(withTerms("E-1", null, JOINED.minusDays(1), null))))
                .containsEntry("probationEndDate", "probationEndDate cannot precede dateOfJoining");
        verify(employmentService, never()).put(any(UUID.class), any(EmployeeEmploymentRequest.class));

        assertThat(service.create(withTerms("E-1", null, JOINED, null)).id()).isNotNull();
    }

    @Test
    @DisplayName("D-40: create writes the three terms to the Employment section, and only those")
    void createWritesTheEmploymentSection() {
        UUID id = service.create(withTerms("E-1", contract.getId(), JOINED.plusMonths(6), 30))
                .id();

        ArgumentCaptor<EmployeeEmploymentRequest> sent = ArgumentCaptor.forClass(EmployeeEmploymentRequest.class);
        verify(employmentService).put(eq(id), sent.capture());
        assertThat(sent.getValue().employmentTypeId()).isEqualTo(contract.getId());
        assertThat(sent.getValue().probationEndDate()).isEqualTo(JOINED.plusMonths(6));
        assertThat(sent.getValue().noticePeriodDays()).isEqualTo(30);
        assertThat(sent.getValue().timeZone()).isNull();
        assertThat(sent.getValue().shiftStartTime()).isNull();
    }

    @Test
    @DisplayName("W-125.1: a create without a type stores the company default, so every new employee has a section")
    void createWithoutTypeStoresTheDefault() {
        UUID id = service.create(request("E-1")).id();

        ArgumentCaptor<EmployeeEmploymentRequest> sent = ArgumentCaptor.forClass(EmployeeEmploymentRequest.class);
        verify(employmentService).put(eq(id), sent.capture());
        assertThat(sent.getValue().employmentTypeId()).isEqualTo(permanent.getId());
        assertThat(sent.getValue().probationEndDate()).isNull();
        assertThat(sent.getValue().noticePeriodDays()).isNull();
    }

    @Test
    @DisplayName("W-125.1: a company with no default and no term given still writes no section")
    void noDefaultAndNoTermsWritesNoSection() {
        when(employmentTypeRepository.findByTenantIdAndDefaultTypeTrue(TENANT_A))
                .thenReturn(Optional.empty());

        service.create(request("E-1"));

        verify(employmentService, never()).put(any(UUID.class), any(EmployeeEmploymentRequest.class));
    }

    @Test
    @DisplayName("W-125.1: another tenant's type id is a 400 naming employmentTypeId; nothing is saved")
    void otherTenantsTypeIsRefused() {
        EmploymentType theirs = employmentType("PERMANENT", true, true);
        UUID otherTenantsType = theirs.getId();
        when(employmentTypeRepository.findByIdAndTenantId(otherTenantsType, TENANT_B))
                .thenReturn(Optional.of(theirs));

        assertThat(fieldErrors(() -> service.create(withTerms("E-1", otherTenantsType, null, null))))
                .containsEntry("employmentTypeId", "No employment type " + otherTenantsType + " in this tenant");
        assertThat(store).isEmpty();
        verify(employmentService, never()).put(any(UUID.class), any(EmployeeEmploymentRequest.class));
        // The AI helper's check before its card refuses it the same way.
        assertThat(fieldErrors(() -> service.checkCreate(withTerms("E-1", otherTenantsType, null, null))))
                .containsKey("employmentTypeId");
    }

    @Test
    @DisplayName("W-125.1: an inactive type cannot be given to a new employee")
    void inactiveTypeIsRefused() {
        EmploymentType retired = employmentType("PROBATION", false, false);
        when(employmentTypeRepository.findByIdAndTenantId(retired.getId(), TENANT_A))
                .thenReturn(Optional.of(retired));

        assertThat(fieldErrors(() -> service.create(withTerms("E-1", retired.getId(), null, null))))
                .containsEntry("employmentTypeId", "The employment type PROBATION is inactive and cannot be assigned");
        assertThat(store).isEmpty();
    }

    @Test
    @DisplayName("D-40: moving the joining date past the probation end is refused")
    void joiningCannotMovePastProbationEnd() {
        UUID id = service.create(request("E-1")).id();
        when(employmentService.find(id)).thenReturn(Optional.of(employmentWithProbationEnd(id, JOINED.plusDays(10))));

        assertThat(fieldErrors(() -> service.update(id, withJoining(JOINED.plusDays(11)))))
                .containsKey("dateOfJoining");
        assertThat(service.update(id, withJoining(JOINED.plusDays(10))).dateOfJoining())
                .isEqualTo(JOINED.plusDays(10));
    }

    @Test
    @DisplayName("D-40: the terms are ignored on update, so a root replace cannot clear the section")
    void termsAreIgnoredOnUpdate() {
        UUID id = service.create(request("E-1")).id();

        // The create wrote the section once, with the default; the update writes nothing more.
        org.mockito.Mockito.clearInvocations(employmentService);
        service.update(id, withTerms("E-1", contract.getId(), JOINED.minusDays(5), 999));

        verify(employmentService, never()).put(any(UUID.class), any(EmployeeEmploymentRequest.class));
    }

    private static Map<String, String> fieldErrors(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        try {
            call.call();
        } catch (EmployeeService.ValidationException e) {
            return e.fieldErrors();
        } catch (Throwable t) {
            throw new AssertionError("expected a ValidationException, got " + t, t);
        }
        throw new AssertionError("expected a ValidationException, got none");
    }

    private static EmployeeRequest withGender(String employeeNumber, String gender) {
        return new EmployeeRequest(
                employeeNumber, "Asha", null, "Rao", gender, JOINED, null, null, null, null, null, null, null, null);
    }

    private static EmployeeRequest withTerms(
            String employeeNumber, UUID type, LocalDate probationEnd, Integer noticePeriodDays) {
        return new EmployeeRequest(
                employeeNumber,
                "Asha",
                null,
                "Rao",
                "F",
                JOINED,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                type,
                probationEnd,
                noticePeriodDays);
    }

    private static EmployeeRequest withJoining(LocalDate dateOfJoining) {
        return new EmployeeRequest(
                "E-1", "Asha", null, "Rao", "F", dateOfJoining, null, null, null, null, null, null, null, null);
    }

    private static EmployeeEmploymentResponse employmentWithProbationEnd(UUID employeeId, LocalDate probationEnd) {
        return new EmployeeEmploymentResponse(
                UUID.randomUUID(),
                TENANT_A,
                employeeId,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                probationEnd,
                null,
                null,
                null);
    }

    private static EmployeeRequest terminated(LocalDate terminationDate, String reason, String remarks) {
        return new EmployeeRequest(
                "E-1",
                "Asha",
                null,
                "Rao",
                null,
                JOINED,
                terminationDate,
                EmploymentStatus.TERMINATED,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                reason,
                remarks);
    }

    // --- W-84.2: the employee limit -------------------------------------------------------------

    @Test
    @DisplayName("W-84.2: create at the limit is refused and nothing is saved")
    void createAtTheLimitSavesNothing() {
        doThrow(new EmployeeService.EmployeeLimitReachedException(2, 2))
                .when(limitGuard)
                .checkRoomFor(1);

        assertThatThrownBy(() -> service.create(request("E-1")))
                .isInstanceOf(EmployeeService.EmployeeLimitReachedException.class)
                .hasMessage("Your plan allows 2 employees and 2 are in use. Contact Infinevo to raise the limit.");
        verify(repository, never()).save(any(Employee.class));
        verify(repository, never()).saveAndFlush(any(Employee.class));
        assertThat(store).isEmpty();
    }

    // --- W-114.20: checkCreate, the AI helper's preview of create --------------------------------

    @Test
    @DisplayName("W-114.20: checkCreate refuses exactly what create refuses - bad field, number taken, limit - and"
            + " writes nothing")
    void checkCreateRefusesWhatCreateRefuses() {
        EmployeeRequest tooLong = request("E".repeat(65));
        assertThatThrownBy(() -> service.checkCreate(tooLong)).isInstanceOf(EmployeeService.ValidationException.class);
        assertThatThrownBy(() -> service.create(tooLong)).isInstanceOf(EmployeeService.ValidationException.class);

        service.create(request("E-1"));
        assertThatThrownBy(() -> service.checkCreate(request("E-1")))
                .isInstanceOf(EmployeeService.DuplicateEmployeeNumberException.class)
                .hasMessageContaining("E-1");

        doThrow(new EmployeeService.EmployeeLimitReachedException(1, 1))
                .when(limitGuard)
                .checkRoomFor(1);
        assertThatThrownBy(() -> service.checkCreate(request("E-2")))
                .isInstanceOf(EmployeeService.EmployeeLimitReachedException.class);
        assertThatThrownBy(() -> service.create(request("E-2")))
                .isInstanceOf(EmployeeService.EmployeeLimitReachedException.class);
        assertThat(store).hasSize(1);
    }

    @Test
    @DisplayName("W-114.20: checkCreate on an acceptable request saves nothing and publishes nothing")
    void checkCreateWritesNothing() {
        service.checkCreate(request("E-9"));

        verify(repository, never()).save(any(Employee.class));
        verify(repository, never()).saveAndFlush(any(Employee.class));
        assertThat(store).isEmpty();
    }

    @Test
    @DisplayName("W-84.2: a record created straight as TERMINATED adds nobody, so the limit is not looked at")
    void createAsTerminatedIsNotGated() {
        service.create(withStatus(EmploymentStatus.TERMINATED, JOINED.plusYears(1)));

        verify(limitGuard, never()).checkRoomFor(anyInt());
    }

    @Test
    @DisplayName("W-84.2: a duplicate number is reported as a duplicate, before the limit is looked at")
    void duplicateBeforeLimit() {
        service.create(request("E-1"));
        doThrow(new EmployeeService.EmployeeLimitReachedException(1, 1))
                .when(limitGuard)
                .checkRoomFor(1);

        assertThatThrownBy(() -> service.create(request("E-1")))
                .isInstanceOf(EmployeeService.DuplicateEmployeeNumberException.class);
    }

    @Test
    @DisplayName("W-84.2: TERMINATED to ACTIVE at the limit is refused and the employee stays terminated")
    void reactivationFromTerminatedAtTheLimitIsRefused() {
        UUID id = service.create(request("E-1")).id();
        service.update(id, withStatus(EmploymentStatus.TERMINATED, JOINED.plusYears(1)));
        doThrow(new EmployeeService.EmployeeLimitReachedException(1, 1))
                .when(limitGuard)
                .checkRoomFor(1);

        assertThatThrownBy(() -> service.update(id, withStatus(EmploymentStatus.ACTIVE, null)))
                .isInstanceOf(EmployeeService.EmployeeLimitReachedException.class);
        assertThat(store.get(id).getStatus()).isEqualTo(EmploymentStatus.TERMINATED);
    }

    @Test
    @DisplayName("W-84.2: SUSPENDED to ACTIVE is not checked; it already counts")
    void reactivationFromSuspendedIsNotChecked() {
        UUID id = service.create(request("E-1")).id();
        service.update(id, withStatus(EmploymentStatus.SUSPENDED, null));
        org.mockito.Mockito.clearInvocations(limitGuard);

        service.update(id, withStatus(EmploymentStatus.ACTIVE, null));

        verify(limitGuard, never()).checkRoomFor(anyInt());
    }

    @Test
    @DisplayName("W-84.2: terminating, an edit that keeps the status, and a soft delete are not checked")
    void leavingOrStayingIsNotChecked() {
        UUID id = service.create(request("E-1")).id();
        org.mockito.Mockito.clearInvocations(limitGuard);

        service.update(id, withStatus(EmploymentStatus.ACTIVE, null));
        service.update(id, withStatus(EmploymentStatus.TERMINATED, JOINED.plusYears(1)));
        service.update(id, withStatus(EmploymentStatus.TERMINATED, JOINED.plusYears(1)));
        service.delete(id);

        verify(limitGuard, never()).checkRoomFor(anyInt());
    }

    private static EmployeeRequest withStatus(EmploymentStatus status, LocalDate terminationDate) {
        return new EmployeeRequest(
                "E-1", "Asha", null, "Rao", null, JOINED, terminationDate, status, null, null, null, null, null, null);
    }
}
