package com.infinevo.hrms.exit;

import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.infinevo.core.authz.UsersHoldingAction;
import com.infinevo.core.notification.NotificationEvent;
import com.infinevo.core.notification.NotificationService;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

/** Unit tests for {@link ExitNotifier} permission-based recipient lookup (W-126.4). */
class ExitNotifierTest {

    private final NotificationService notificationService = mock(NotificationService.class);
    private final UsersHoldingAction usersHoldingAction = mock(UsersHoldingAction.class);
    private final ExitPeople people = mock(ExitPeople.class);
    private final PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
    private final ExitNotifier notifier = new ExitNotifier(notificationService, usersHoldingAction, people, txManager);

    @Test
    @DisplayName("resignation with no manager notifies every employee holding hrms.exit.manage")
    void resignationWithoutManagerNotifiesExitManagers() {
        UUID tenantId = UUID.randomUUID();
        UUID leaverId = UUID.randomUUID();
        UUID jrHrId = UUID.randomUUID();
        EmployeeExit exit = mock(EmployeeExit.class);
        when(exit.getEmployeeId()).thenReturn(leaverId);
        when(exit.getLastWorkingDay()).thenReturn(LocalDate.of(2026, 12, 31));
        when(txManager.getTransaction(org.mockito.ArgumentMatchers.any())).thenReturn(new SimpleTransactionStatus());
        when(usersHoldingAction.employeeIds(tenantId, Set.of("hrms.exit.manage")))
                .thenReturn(List.of(jrHrId));
        when(people.names(List.of(leaverId))).thenReturn(Map.of(leaverId, "Alex Leaver"));
        when(people.names(List.of(jrHrId))).thenReturn(Map.of(jrHrId, "Junior HR"));

        notifier.resigned(tenantId, exit, null);

        verify(usersHoldingAction).employeeIds(tenantId, Set.of("hrms.exit.manage"));
        verify(notificationService).compose(eq(NotificationEvent.APPROVAL_PENDING), eq(jrHrId), anyMap());
    }

    @Test
    @DisplayName("clearance complete notifies employees holding hrms.exit.manage or payroll.settlement.manage")
    void clearanceNotifiesExitAndSettlementManagers() {
        UUID tenantId = UUID.randomUUID();
        UUID leaverId = UUID.randomUUID();
        UUID payrollLeadId = UUID.randomUUID();
        EmployeeExit exit = mock(EmployeeExit.class);
        when(exit.getEmployeeId()).thenReturn(leaverId);
        when(exit.getLastWorkingDay()).thenReturn(LocalDate.of(2026, 12, 31));
        when(txManager.getTransaction(org.mockito.ArgumentMatchers.any())).thenReturn(new SimpleTransactionStatus());
        when(usersHoldingAction.employeeIds(tenantId, Set.of("hrms.exit.manage", "payroll.settlement.manage")))
                .thenReturn(List.of(payrollLeadId));
        when(people.names(List.of(leaverId))).thenReturn(Map.of(leaverId, "Alex Leaver"));
        when(people.names(List.of(payrollLeadId))).thenReturn(Map.of(payrollLeadId, "Payroll Lead"));

        notifier.cleared(tenantId, exit);

        verify(usersHoldingAction).employeeIds(tenantId, Set.of("hrms.exit.manage", "payroll.settlement.manage"));
        verify(notificationService).compose(eq(NotificationEvent.EXIT_CLEARED), eq(payrollLeadId), anyMap());
    }
}
