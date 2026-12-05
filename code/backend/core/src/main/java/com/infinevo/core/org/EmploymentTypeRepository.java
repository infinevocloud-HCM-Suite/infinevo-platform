package com.infinevo.core.org;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Reads and writes {@code core.employment_type} (W-125.1). Every read names the tenant, as
 * {@link OrgMasterRepository} explains.
 */
public interface EmploymentTypeRepository extends OrgMasterRepository<EmploymentType> {

    /** The company's default type. At most one row by the partial unique index in {@code V304}. */
    Optional<EmploymentType> findByTenantIdAndDefaultTypeTrue(UUID tenantId);

    /**
     * This company's type, row-locked until the transaction ends. Every write to a type takes it first,
     * so an update and a {@code makeDefault} on the same row run one after the other and neither writes
     * back a stale {@code is_default} (W-125.1 review F-1: a company left with no default).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from EmploymentType t where t.id = :id and t.tenantId = :tenantId")
    Optional<EmploymentType> lockByIdAndTenantId(@Param("id") UUID id, @Param("tenantId") UUID tenantId);

    /**
     * Every row flagged default, row-locked, for the move in {@code makeDefault}: one, or none in a broken
     * company.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from EmploymentType t where t.tenantId = :tenantId and t.defaultType = true")
    List<EmploymentType> lockDefaults(@Param("tenantId") UUID tenantId);

    /** The type with this code in this company — how a pending AI intent written before W-125.1 is read. */
    Optional<EmploymentType> findByTenantIdAndCode(UUID tenantId, String code);

    /** How many employment records in this company hold each type, in one query: type id and count. */
    @Query("select e.employmentType.id, count(e) from EmployeeEmployment e"
            + " where e.tenantId = :tenantId and e.employmentType is not null group by e.employmentType.id")
    List<Object[]> countHoldersByType(@Param("tenantId") UUID tenantId);

    /** How many employment records in this company hold this type. */
    @Query("select count(e) from EmployeeEmployment e where e.tenantId = :tenantId and e.employmentType.id = :typeId")
    long countHolders(@Param("tenantId") UUID tenantId, @Param("typeId") UUID typeId);

    /** Employee id and the nature of the type they hold, for the employees that hold one. One query. */
    @Query("select e.employee.id, t.nature from EmployeeEmployment e join e.employmentType t"
            + " where e.tenantId = :tenantId and e.employee.id in :employeeIds")
    List<Object[]> naturesOf(@Param("tenantId") UUID tenantId, @Param("employeeIds") Collection<UUID> employeeIds);
}
