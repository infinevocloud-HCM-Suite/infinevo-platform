package com.infinevo.core.authz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.infinevo.core.employee.EmployeeRepository;
import com.infinevo.core.employee.EmploymentStatus;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Unit tests for {@link UsersHoldingActionImpl} (W-126.4). */
class UsersHoldingActionImplTest {

    private final RoleActionRepository roleActionRepository = mock(RoleActionRepository.class);
    private final EmployeeRepository employeeRepository = mock(EmployeeRepository.class);
    private final UsersHoldingActionImpl service = new UsersHoldingActionImpl(roleActionRepository, employeeRepository);

    private final UUID tenantId = UUID.randomUUID();

    @Test
    @DisplayName("returns empty lists without querying when actions is empty or null")
    void emptyActionsReturnsEmptyWithoutQueries() {
        assertThat(service.userAccountIds(tenantId, List.of())).isEmpty();
        assertThat(service.employeeIds(tenantId, null)).isEmpty();
        verifyNoInteractions(roleActionRepository, employeeRepository);
    }

    @Test
    @DisplayName("userAccountIds trims actions and delegates to RoleActionRepository")
    void userAccountIdsTrimsAndQueries() {
        UUID accountId = UUID.randomUUID();
        when(roleActionRepository.findActiveUserAccountIdsHoldingAnyAction(
                        tenantId, Set.of("hrms.exit.manage", "payroll.settlement.manage")))
                .thenReturn(List.of(accountId));

        assertThat(service.userAccountIds(tenantId, List.of(" hrms.exit.manage ", "", "payroll.settlement.manage")))
                .containsExactly(accountId);
    }

    @Test
    @DisplayName("employeeIds resolves live non-terminated employees for matched user accounts")
    void employeeIdsResolvesLiveEmployees() {
        UUID accountId = UUID.randomUUID();
        UUID employeeId = UUID.randomUUID();
        when(roleActionRepository.findActiveUserAccountIdsHoldingAnyAction(tenantId, Set.of("hrms.exit.manage")))
                .thenReturn(List.of(accountId));
        when(employeeRepository.findIdsByTenantIdAndDeletedFalseAndStatusNotAndUserAccountIdIn(
                        tenantId, EmploymentStatus.TERMINATED, List.of(accountId)))
                .thenReturn(List.of(employeeId));

        assertThat(service.employeeIds(tenantId, Set.of("hrms.exit.manage"))).containsExactly(employeeId);
        verify(employeeRepository)
                .findIdsByTenantIdAndDeletedFalseAndStatusNotAndUserAccountIdIn(
                        eq(tenantId), eq(EmploymentStatus.TERMINATED), any());
    }
}
