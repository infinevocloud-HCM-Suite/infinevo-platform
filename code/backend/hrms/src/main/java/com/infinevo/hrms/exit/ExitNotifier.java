package com.infinevo.hrms.exit;

import com.infinevo.core.authz.UsersHoldingAction;
import com.infinevo.core.notification.NotificationEvent;
import com.infinevo.core.notification.NotificationService;
import com.infinevo.shared.tenant.TenantContext;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The exit's notifications (W-103 §10), through {@link NotificationService#compose}, in-app and email. Recipients and
 * names are read in the caller's transaction; each notice is composed once that transaction has committed, in a
 * transaction of its own, as {@code TimesheetNotifier} does: a notice that cannot be composed is logged and never
 * undoes the change it reports.
 */
@Component
class ExitNotifier {

    private static final Logger log = LoggerFactory.getLogger(ExitNotifier.class);

    /** HR recipients: live employees linked to active users holding exit-manage permission (W-126.4). */
    static final Set<String> EXIT_MANAGE_ACTIONS = Set.of("hrms.exit.manage");

    /** Clearance complete goes to exit managers and settlement managers (W-126.4). */
    static final Set<String> CLEARANCE_ACTIONS = Set.of("hrms.exit.manage", "payroll.settlement.manage");

    static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

    private static final String FALLBACK_NAME = "there";

    private final NotificationService notificationService;
    private final UsersHoldingAction usersHoldingAction;
    private final ExitPeople people;
    private final PlatformTransactionManager transactionManager;

    ExitNotifier(
            NotificationService notificationService,
            UsersHoldingAction usersHoldingAction,
            ExitPeople people,
            PlatformTransactionManager transactionManager) {
        this.notificationService = Objects.requireNonNull(notificationService, "notificationService must not be null");
        this.usersHoldingAction = Objects.requireNonNull(usersHoldingAction, "usersHoldingAction must not be null");
        this.people = Objects.requireNonNull(people, "people must not be null");
        this.transactionManager = Objects.requireNonNull(transactionManager, "transactionManager must not be null");
    }

    /** The employee resigned: to the manager, or to HR when there is none. */
    void resigned(UUID tenantId, EmployeeExit exit, UUID managerId) {
        String leaver = leaverName(exit);
        String title = "Resignation of " + leaver + ", last working day " + DATE.format(exit.getLastWorkingDay());
        List<UUID> to =
                managerId != null ? List.of(managerId) : usersHoldingAction.employeeIds(tenantId, EXIT_MANAGE_ACTIONS);
        pending(tenantId, to, leaver, title);
    }

    /** The manager answered, or the AI helper recorded an exit: HR is asked to confirm. */
    void confirmationDue(UUID tenantId, EmployeeExit exit) {
        String leaver = leaverName(exit);
        String title = "Confirm the exit of " + leaver + ", last working day " + DATE.format(exit.getLastWorkingDay());
        pending(tenantId, usersHoldingAction.employeeIds(tenantId, EXIT_MANAGE_ACTIONS), leaver, title);
    }

    /** HR confirmed a resignation: the employee is told. */
    void confirmed(UUID tenantId, EmployeeExit exit) {
        UUID employee = exit.getEmployeeId();
        Map<String, Object> data = Map.of(
                "employee_name",
                nameOr(people.names(List.of(employee)), employee),
                "request_title",
                "Resignation",
                "decision",
                "confirmed, last working day " + DATE.format(exit.getLastWorkingDay()));
        afterCommit(tenantId, NotificationEvent.APPROVAL_DECIDED, List.of(Map.entry(employee, data)));
    }

    /** Every clearance item is done or waived: exit managers and settlement managers, once. */
    void cleared(UUID tenantId, EmployeeExit exit) {
        String leaver = leaverName(exit);
        List<UUID> to = usersHoldingAction.employeeIds(tenantId, CLEARANCE_ACTIONS);
        Map<UUID, String> names = people.names(to);
        List<Map.Entry<UUID, Map<String, Object>>> notices = new ArrayList<>();
        for (UUID recipient : to) {
            notices.add(Map.entry(
                    recipient,
                    Map.of(
                            "employee_name", nameOr(names, recipient),
                            "leaver_name", leaver,
                            "last_working_day", DATE.format(exit.getLastWorkingDay()))));
        }
        afterCommit(tenantId, NotificationEvent.EXIT_CLEARED, notices);
    }

    private void pending(UUID tenantId, List<UUID> to, String requester, String title) {
        Map<UUID, String> names = people.names(to);
        List<Map.Entry<UUID, Map<String, Object>>> notices = new ArrayList<>();
        for (UUID recipient : to) {
            notices.add(Map.entry(
                    recipient,
                    Map.of(
                            "employee_name", nameOr(names, recipient),
                            "requester_name", requester,
                            "request_title", title)));
        }
        afterCommit(tenantId, NotificationEvent.APPROVAL_PENDING, notices);
    }

    private String leaverName(EmployeeExit exit) {
        return nameOr(people.names(List.of(exit.getEmployeeId())), exit.getEmployeeId());
    }

    private static String nameOr(Map<UUID, String> names, UUID id) {
        String name = names.get(id);
        return name == null || name.isBlank() ? FALLBACK_NAME : name;
    }

    private void afterCommit(
            UUID tenantId, NotificationEvent event, List<Map.Entry<UUID, Map<String, Object>>> notices) {
        if (notices.isEmpty()) {
            return;
        }
        Runnable compose = () -> compose(tenantId, event, notices);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    compose.run();
                }
            });
        } else {
            compose.run();
        }
    }

    private void compose(UUID tenantId, NotificationEvent event, List<Map.Entry<UUID, Map<String, Object>>> notices) {
        boolean boundHere = false;
        if (!TenantContext.isBound()) {
            TenantContext.set(tenantId);
            boundHere = true;
        }
        try {
            TransactionTemplate tx = new TransactionTemplate(transactionManager);
            tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            for (Map.Entry<UUID, Map<String, Object>> notice : notices) {
                try {
                    tx.executeWithoutResult(
                            status -> notificationService.compose(event, notice.getKey(), notice.getValue()));
                } catch (RuntimeException e) {
                    log.warn("{} not composed for employee {} in tenant {}", event, notice.getKey(), tenantId, e);
                }
            }
        } finally {
            if (boundHere) {
                TenantContext.clear();
            }
        }
    }
}
