package com.infinevo.core.authz;

import com.infinevo.core.employee.EmployeeRepository;
import com.infinevo.core.employee.EmploymentStatus;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Resolves active users and live employees holding at least one requested action code (W-126.4).
 */
@Service
public class UsersHoldingActionImpl implements UsersHoldingAction {

    private final RoleActionRepository roleActionRepository;
    private final EmployeeRepository employeeRepository;

    @Autowired
    public UsersHoldingActionImpl(
            RoleActionRepository roleActionRepository, ObjectProvider<EmployeeRepository> employeeRepository) {
        this(roleActionRepository, employeeRepository.getIfAvailable());
    }

    public UsersHoldingActionImpl(RoleActionRepository roleActionRepository, EmployeeRepository employeeRepository) {
        this.roleActionRepository =
                Objects.requireNonNull(roleActionRepository, "roleActionRepository must not be null");
        this.employeeRepository = employeeRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public List<UUID> userAccountIds(UUID tenantId, Collection<String> actions) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Set<String> clean = clean(actions);
        if (clean.isEmpty()) {
            return List.of();
        }
        return roleActionRepository.findActiveUserAccountIdsHoldingAnyAction(tenantId, clean);
    }

    @Override
    @Transactional(readOnly = true)
    public List<UUID> employeeIds(UUID tenantId, Collection<String> actions) {
        if (employeeRepository == null) {
            return List.of();
        }
        List<UUID> accountIds = userAccountIds(tenantId, actions);
        if (accountIds.isEmpty()) {
            return List.of();
        }
        return employeeRepository.findIdsByTenantIdAndDeletedFalseAndStatusNotAndUserAccountIdIn(
                tenantId, EmploymentStatus.TERMINATED, accountIds);
    }

    private static Set<String> clean(Collection<String> actions) {
        if (actions == null || actions.isEmpty()) {
            return Set.of();
        }
        return actions.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }
}
