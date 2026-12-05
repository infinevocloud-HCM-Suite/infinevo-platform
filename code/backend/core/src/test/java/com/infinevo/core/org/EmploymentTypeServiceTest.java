package com.infinevo.core.org;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.infinevo.shared.tenant.TenantContext;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * W-125.1 spec section 8 row 2 — the employment type rules: a second default is refused by the service and, when two
 * requests race past it, by the index; the default cannot be deactivated, unset or deleted; the code cannot change;
 * a type employees hold cannot be deleted. And {@link EmploymentNatureQueryImpl}: one query, no type reads EMPLOYEE.
 *
 * <p>The repository is an in-memory stand-in, as {@link OrgMasterServiceTest}'s are. Its {@code saveAndFlush} also
 * plays the partial unique index {@code uk_employment_type_tenant_default}: a second default row in a tenant is a
 * {@link DataIntegrityViolationException} naming it, so the service's own check and the backstop are both exercised.
 *
 * <p>No Spring context. Row-level security is {@link EmploymentTypeRlsIT}, against real Postgres.
 */
class EmploymentTypeServiceTest {

    private static final UUID TENANT_A = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID TENANT_B = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private final Map<UUID, EmploymentType> store = new LinkedHashMap<>();
    private EmploymentTypeRepository repository;
    private EmploymentTypeService service;
    private UUID permanent;
    private UUID contract;

    @BeforeEach
    void setUp() {
        store.clear();
        repository = mock(EmploymentTypeRepository.class);
        wire();
        service = new EmploymentTypeServiceImpl(repository);
        TenantContext.set(TENANT_A);
        permanent = service.create(new EmploymentTypeRequest("PERMANENT", "Permanent", null, true, null))
                .id();
        contract = service.create(new EmploymentTypeRequest("CONTRACT", "Contract", EmploymentNature.EMPLOYEE, null))
                .id();
    }

    @AfterEach
    void unbind() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("create: nature defaults to EMPLOYEE; the first default of a company is accepted")
    void createDefaults() {
        assertThat(store.get(permanent).isDefaultType()).isTrue();
        assertThat(store.get(permanent).getNature()).isEqualTo(EmploymentNature.EMPLOYEE);
        assertThat(store.get(contract).isDefaultType()).isFalse();
    }

    @Test
    @DisplayName("a second default is refused by the service, and nothing is written")
    void secondDefaultRefusedByService() {
        assertThatThrownBy(() -> service.create(new EmploymentTypeRequest("FT", "Fixed-term", null, true, null)))
                .isInstanceOf(EmploymentTypeService.DefaultTypeException.class)
                .hasMessageContaining("PERMANENT is already the company default")
                .hasMessageContaining("Make default");
        assertThatThrownBy(() ->
                        service.update(contract, new EmploymentTypeRequest("CONTRACT", "Contract", null, true, null)))
                .isInstanceOf(EmploymentTypeService.DefaultTypeException.class);

        assertThat(store).hasSize(2);
        assertThat(store.values().stream().filter(EmploymentType::isDefaultType))
                .hasSize(1);
    }

    @Test
    @DisplayName("a second default that races past the service check is refused by the index, as the same exception")
    void secondDefaultRefusedByIndex() {
        // The race: the service's read sees no default, the row written meanwhile is caught by the index.
        when(repository.findByTenantIdAndDefaultTypeTrue(TENANT_A)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(new EmploymentTypeRequest("FT", "Fixed-term", null, true, null)))
                .isInstanceOf(EmploymentTypeService.DefaultTypeException.class)
                .hasMessageContaining("already has a default");
        assertThat(store.values().stream().filter(EmploymentType::isDefaultType))
                .hasSize(1);
    }

    @Test
    @DisplayName("the default cannot be made inactive or unset; an inactive type cannot be made the default")
    void defaultStaysActiveAndSet() {
        assertThatThrownBy(() ->
                        service.update(permanent, new EmploymentTypeRequest("PERMANENT", "Permanent", null, false)))
                .isInstanceOf(EmploymentTypeService.DefaultTypeException.class)
                .hasMessageContaining("cannot be made inactive");
        assertThatThrownBy(() -> service.update(
                        permanent, new EmploymentTypeRequest("PERMANENT", "Permanent", null, false, null)))
                .isInstanceOf(EmploymentTypeService.DefaultTypeException.class)
                .hasMessageContaining("always has one");
        assertThat(store.get(permanent).isActive()).isTrue();
        assertThat(store.get(permanent).isDefaultType()).isTrue();

        service.update(contract, new EmploymentTypeRequest("CONTRACT", "Contract", null, false));
        assertThatThrownBy(() -> service.makeDefault(contract))
                .isInstanceOf(EmploymentTypeService.DefaultTypeException.class)
                .hasMessageContaining("inactive");
        assertThatThrownBy(() -> service.create(new EmploymentTypeRequest("X", "X", null, true, false)))
                .isInstanceOf(EmploymentTypeService.DefaultTypeException.class);
    }

    @Test
    @DisplayName("the default cannot be deleted; a type employees hold cannot be deleted (409); an unused one can")
    void deletes() {
        assertThatThrownBy(() -> service.delete(permanent))
                .isInstanceOf(EmploymentTypeService.DefaultTypeException.class)
                .hasMessageContaining("cannot be deleted");
        assertThat(store).containsKey(permanent);

        when(repository.countHolders(TENANT_A, contract)).thenReturn(2L);
        assertThatThrownBy(() -> service.delete(contract))
                .isInstanceOf(OrgMasterService.RecordInUseException.class)
                .hasMessageContaining("2 employees")
                .hasMessageContaining("Deactivate");
        assertThat(store).containsKey(contract);

        when(repository.countHolders(TENANT_A, contract)).thenReturn(0L);
        service.delete(contract);
        assertThat(store).doesNotContainKey(contract);
    }

    @Test
    @DisplayName("the code is fixed once created; name, nature and active can change")
    void codeIsFixed() {
        assertThatThrownBy(
                        () -> service.update(contract, new EmploymentTypeRequest("CONTRACTOR", "Contract", null, null)))
                .isInstanceOf(OrgMasterService.ValidationException.class)
                .satisfies(e -> assertThat(((OrgMasterService.ValidationException) e).fieldErrors())
                        .containsKey("code"));
        assertThat(store.get(contract).getCode()).isEqualTo("CONTRACT");

        EmploymentTypeResponse renamed = service.update(
                contract, new EmploymentTypeRequest("CONTRACT", "Contractor", EmploymentNature.NON_EMPLOYEE, false));
        assertThat(renamed.code()).isEqualTo("CONTRACT");
        assertThat(renamed.name()).isEqualTo("Contractor");
        assertThat(renamed.nature()).isEqualTo(EmploymentNature.NON_EMPLOYEE);
        assertThat(renamed.paidBySalary()).isFalse();
        assertThat(renamed.active()).isFalse();
    }

    @Test
    @DisplayName("an update that omits nature leaves it where it is")
    void omittedNatureIsNotAChange() {
        service.update(
                contract, new EmploymentTypeRequest("CONTRACT", "Contract", EmploymentNature.NON_EMPLOYEE, null));
        service.update(contract, new EmploymentTypeRequest("CONTRACT", "Contract", null, null));

        assertThat(store.get(contract).getNature()).isEqualTo(EmploymentNature.NON_EMPLOYEE);
    }

    @Test
    @DisplayName("Make default moves the flag: the old default is cleared first, then the new one set")
    void makeDefaultMoves() {
        EmploymentTypeResponse moved = service.makeDefault(contract);

        assertThat(moved.defaultType()).isTrue();
        assertThat(store.get(contract).isDefaultType()).isTrue();
        assertThat(store.get(permanent).isDefaultType()).isFalse();
        // Making the default the default again changes nothing.
        assertThat(service.makeDefault(contract).defaultType()).isTrue();
        assertThat(store.values().stream().filter(EmploymentType::isDefaultType))
                .hasSize(1);
    }

    @Test
    @DisplayName("update, delete and Make default each read the row through the locked read (review F-1)")
    void writesGoThroughTheLockedRead() {
        service.update(contract, new EmploymentTypeRequest("CONTRACT", "Contractor", null, null));
        verify(repository, times(1)).lockByIdAndTenantId(contract, TENANT_A);

        service.makeDefault(contract);
        verify(repository, times(2)).lockByIdAndTenantId(contract, TENANT_A);
        verify(repository, times(1)).lockDefaults(TENANT_A);

        service.delete(permanent);
        verify(repository, times(1)).lockByIdAndTenantId(permanent, TENANT_A);
        assertThat(store).doesNotContainKey(permanent);
    }

    @Test
    @DisplayName("another tenant's type is not found, for update, delete and Make default")
    void otherTenantNotFound() {
        TenantContext.set(TENANT_B);
        assertThatThrownBy(() -> service.makeDefault(contract)).isInstanceOf(OrgMasterService.NotFoundException.class);
        assertThatThrownBy(() -> service.delete(contract)).isInstanceOf(OrgMasterService.NotFoundException.class);
        assertThatThrownBy(() -> service.update(contract, new EmploymentTypeRequest("CONTRACT", "Mine", null, null)))
                .isInstanceOf(OrgMasterService.NotFoundException.class);
    }

    @Test
    @DisplayName("the list carries how many employees hold each type, from one count query")
    void listCountsHolders() {
        List<Object[]> counts = new ArrayList<>();
        counts.add(new Object[] {permanent, 5L});
        when(repository.countHoldersByType(TENANT_A)).thenReturn(counts);

        List<EmploymentTypeResponse> listed = service.list(false);

        assertThat(listed).extracting(EmploymentTypeResponse::code).containsExactly("CONTRACT", "PERMANENT");
        assertThat(listed).extracting(EmploymentTypeResponse::employeeCount).containsExactly(0L, 5L);
        assertThat(listed.get(1).natureLabel()).isEqualTo("Employee");
        verify(repository, times(1)).countHoldersByType(TENANT_A);
    }

    @Test
    @DisplayName("EmploymentNatureQuery: every id asked for is answered in one query; no type reads EMPLOYEE")
    void natureQuery() {
        UUID consultant = UUID.randomUUID();
        UUID apprentice = UUID.randomUUID();
        UUID noType = UUID.randomUUID();
        List<Object[]> rows = new ArrayList<>();
        rows.add(new Object[] {consultant, EmploymentNature.NON_EMPLOYEE});
        rows.add(new Object[] {apprentice, EmploymentNature.APPRENTICE});
        when(repository.naturesOf(eq(TENANT_A), anyCollection())).thenReturn(rows);
        // setUp bound TENANT_A; the query refuses any other binding (see natureQueryFailsClosed).
        EmploymentNatureQuery query = new EmploymentNatureQueryImpl(repository);

        Map<UUID, EmploymentNature> natures = query.naturesOf(TENANT_A, List.of(consultant, apprentice, noType));

        assertThat(natures)
                .containsEntry(consultant, EmploymentNature.NON_EMPLOYEE)
                .containsEntry(apprentice, EmploymentNature.APPRENTICE)
                .containsEntry(noType, EmploymentNature.EMPLOYEE)
                .hasSize(3);
        verify(repository, times(1)).naturesOf(eq(TENANT_A), anyCollection());
        assertThat(query.naturesOf(TENANT_A, List.of())).isEmpty();
        assertThat(query.natureOf(TENANT_A, noType)).isEqualTo(EmploymentNature.EMPLOYEE);

        assertThat(EmploymentNature.EMPLOYEE.paidBySalary()).isTrue();
        assertThat(EmploymentNature.APPRENTICE.paidBySalary()).isTrue();
        assertThat(EmploymentNature.NON_EMPLOYEE.paidBySalary()).isFalse();
        assertThat(EmploymentNature.NON_EXEC_DIRECTOR.paidBySalary()).isFalse();
    }

    @Test
    @DisplayName("EmploymentNatureQuery refuses when no tenant is bound, or another tenant is (review F-2)")
    void natureQueryFailsClosed() {
        EmploymentNatureQuery query = new EmploymentNatureQueryImpl(repository);
        UUID someone = UUID.randomUUID();

        TenantContext.clear();
        assertThatThrownBy(() -> query.naturesOf(TENANT_A, List.of(someone)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(TENANT_A.toString())
                .hasMessageContaining("bound: null");
        assertThatThrownBy(() -> query.natureOf(TENANT_A, someone)).isInstanceOf(IllegalStateException.class);

        TenantContext.set(TENANT_B);
        assertThatThrownBy(() -> query.naturesOf(TENANT_A, List.of(someone)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("bound: " + TENANT_B);
        // Refused before the empty-list shortcut too: a mismatch is a caller bug whatever the list holds.
        assertThatThrownBy(() -> query.naturesOf(TENANT_A, List.of())).isInstanceOf(IllegalStateException.class);
        verify(repository, times(0)).naturesOf(any(), anyCollection());
    }

    /** The in-memory table, with the (tenant_id, code) and (tenant_id) WHERE is_default indexes. */
    private void wire() {
        when(repository.saveAndFlush(any())).thenAnswer(inv -> {
            EmploymentType entity = inv.getArgument(0);
            if (entity.isDefaultType()
                    && store.values().stream()
                            .anyMatch(e ->
                                    e != entity && e.getTenantId().equals(entity.getTenantId()) && e.isDefaultType())) {
                throw new DataIntegrityViolationException("duplicate key value violates unique constraint \""
                        + EmploymentTypeServiceImpl.DEFAULT_INDEX + "\"");
            }
            if (entity.getId() == null) {
                ReflectionTestUtils.setField(entity, "id", UUID.randomUUID());
            }
            store.put(entity.getId(), entity);
            return entity;
        });
        when(repository.findByIdAndTenantId(any(UUID.class), any(UUID.class)))
                .thenAnswer(inv -> Optional.ofNullable(store.get(inv.<UUID>getArgument(0)))
                        .filter(e -> e.getTenantId().equals(inv.getArgument(1))));
        when(repository.existsByTenantIdAndCode(any(UUID.class), anyString())).thenAnswer(inv -> store.values().stream()
                .anyMatch(e -> e.getTenantId().equals(inv.getArgument(0))
                        && e.getCode().equals(inv.getArgument(1))));
        when(repository.existsByTenantIdAndCodeAndIdNot(any(UUID.class), anyString(), any(UUID.class)))
                .thenAnswer(inv -> store.values().stream()
                        .anyMatch(e -> e.getTenantId().equals(inv.getArgument(0))
                                && e.getCode().equals(inv.getArgument(1))
                                && !e.getId().equals(inv.getArgument(2))));
        when(repository.findByTenantIdAndDefaultTypeTrue(any(UUID.class))).thenAnswer(inv -> store.values().stream()
                .filter(e -> e.getTenantId().equals(inv.getArgument(0)) && e.isDefaultType())
                .findFirst());
        // The locked reads answer from the same table: the lock itself is Postgres's, see EmploymentTypeConcurrencyIT.
        when(repository.lockByIdAndTenantId(any(UUID.class), any(UUID.class)))
                .thenAnswer(inv -> Optional.ofNullable(store.get(inv.<UUID>getArgument(0)))
                        .filter(e -> e.getTenantId().equals(inv.getArgument(1))));
        when(repository.lockDefaults(any(UUID.class))).thenAnswer(inv -> store.values().stream()
                .filter(e -> e.getTenantId().equals(inv.getArgument(0)) && e.isDefaultType())
                .toList());
        when(repository.findByTenantIdOrderByCodeAsc(any(UUID.class))).thenAnswer(inv -> store.values().stream()
                .filter(e -> e.getTenantId().equals(inv.getArgument(0)))
                .sorted(Comparator.comparing(OrgMaster::getCode))
                .toList());
        doAnswer(inv -> store.remove(inv.<EmploymentType>getArgument(0).getId()))
                .when(repository)
                .delete(any());
    }
}
