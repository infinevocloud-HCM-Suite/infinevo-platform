package com.infinevo.payroll.payrun;

import com.infinevo.core.org.EmploymentNature;
import com.infinevo.core.org.EmploymentNatureQuery;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * W-125.3: a stand-in for core's {@link EmploymentNatureQuery} that answers from a map (no entry is
 * {@code EMPLOYEE}, as core's) and records every call, so a test can assert one read per run.
 */
final class RecordingNatureQuery implements EmploymentNatureQuery {

    final Map<UUID, EmploymentNature> natures = new HashMap<>();
    final List<List<UUID>> calls = new ArrayList<>();

    RecordingNatureQuery with(UUID employeeId, EmploymentNature nature) {
        natures.put(employeeId, nature);
        return this;
    }

    @Override
    public Map<UUID, EmploymentNature> naturesOf(UUID tenantId, Collection<UUID> employeeIds) {
        calls.add(List.copyOf(employeeIds));
        Map<UUID, EmploymentNature> answer = new LinkedHashMap<>();
        for (UUID id : employeeIds) {
            // Leave a no-type employee out of the answer entirely: the caller must read a gap as EMPLOYEE.
            if (natures.containsKey(id)) {
                answer.put(id, natures.get(id));
            }
        }
        return answer;
    }

    @Override
    public EmploymentNature natureOf(UUID tenantId, UUID employeeId) {
        return natures.getOrDefault(employeeId, EmploymentNature.EMPLOYEE);
    }
}
