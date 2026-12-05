package com.infinevo.core.org;

import com.infinevo.shared.tenant.TenantContext;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link EmploymentNatureQuery} over {@code core.employee_employment} joined to
 * {@code core.employment_type} — one query whatever the number of employees.
 */
@Service
public class EmploymentNatureQueryImpl implements EmploymentNatureQuery {

    private final EmploymentTypeRepository repository;

    public EmploymentNatureQueryImpl(EmploymentTypeRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, EmploymentNature> naturesOf(UUID tenantId, Collection<UUID> employeeIds) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        // Row-level security filters on the tenant bound to the connection, not on this argument. A
        // mismatch, or no tenant bound (a worker job), would read every type as absent and report every
        // employee as EMPLOYEE: consultants paid by salary. Refuse instead of failing open (review F-2).
        UUID bound = TenantContext.current().orElse(null);
        if (!tenantId.equals(bound)) {
            throw new IllegalStateException(
                    "naturesOf needs tenant " + tenantId + " bound to the request; bound: " + bound);
        }
        if (employeeIds == null || employeeIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, EmploymentNature> natures = new LinkedHashMap<>();
        for (UUID id : employeeIds) {
            if (id != null) {
                natures.put(id, EmploymentNature.EMPLOYEE);
            }
        }
        if (natures.isEmpty()) {
            return Map.of();
        }
        List<Object[]> rows = repository.naturesOf(tenantId, natures.keySet());
        for (Object[] row : rows) {
            if (row[1] != null) {
                natures.put((UUID) row[0], (EmploymentNature) row[1]);
            }
        }
        return natures;
    }

    @Override
    @Transactional(readOnly = true)
    public EmploymentNature natureOf(UUID tenantId, UUID employeeId) {
        Objects.requireNonNull(employeeId, "employeeId must not be null");
        return naturesOf(tenantId, List.of(employeeId)).getOrDefault(employeeId, EmploymentNature.EMPLOYEE);
    }
}
