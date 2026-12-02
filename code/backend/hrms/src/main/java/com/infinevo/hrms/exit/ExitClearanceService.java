package com.infinevo.hrms.exit;

import com.infinevo.shared.authz.PermissionService;
import com.infinevo.shared.tenant.TenantContext;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The clearance checklist on an exit (W-103.2 §4): built when HR confirms, ticked, waived or reopened by HR and the
 * tenant admin, and the items marked "the manager may tick this" by the leaver's manager on the day. When no item is
 * pending the exit records it, and {@code EXIT_CLEARED} goes out once. Clearance blocks nothing: not the leaving step
 * and not the settlement.
 */
@Service
public class ExitClearanceService {

    private final EmployeeExitRepository exits;
    private final ExitClearanceRepository clearances;
    private final ExitChecklistItemRepository items;
    private final PermissionService permissions;
    private final ExitPeople people;
    private final ExitViews views;
    private final ExitNotifier notifier;

    public ExitClearanceService(
            EmployeeExitRepository exits,
            ExitClearanceRepository clearances,
            ExitChecklistItemRepository items,
            PermissionService permissions,
            ExitPeople people,
            ExitViews views,
            ExitNotifier notifier) {
        this.exits = Objects.requireNonNull(exits, "exits must not be null");
        this.clearances = Objects.requireNonNull(clearances, "clearances must not be null");
        this.items = Objects.requireNonNull(items, "items must not be null");
        this.permissions = Objects.requireNonNull(permissions, "permissions must not be null");
        this.people = Objects.requireNonNull(people, "people must not be null");
        this.views = Objects.requireNonNull(views, "views must not be null");
        this.notifier = Objects.requireNonNull(notifier, "notifier must not be null");
    }

    /**
     * Copies the company's active items onto a confirmed exit, once: a snapshot. An exit that already has its rows
     * keeps them. With no active item there is nothing to clear, and the exit is clear at once, with no notice.
     */
    @Transactional
    void build(EmployeeExit exit) {
        if (clearances.existsByTenantIdAndExitId(exit.getTenantId(), exit.getId())) {
            return;
        }
        String actor = ExitActor.current();
        List<ExitChecklistItem> active =
                items.findByTenantIdAndActiveTrueOrderBySortOrderAscTitleAsc(exit.getTenantId());
        if (active.isEmpty()) {
            exit.clearanceComplete(Instant.now());
            exits.saveAndFlush(exit);
            return;
        }
        clearances.saveAll(active.stream()
                .map(item -> ExitClearance.copyOf(exit, item, actor))
                .toList());
        clearances.flush();
    }

    /**
     * Ticks, waives or reopens one item. HR and the tenant admin ({@code hrms.exit.manage}) change any item; the
     * leaver's manager on the day only an item the manager may tick. Anyone else gets 404.
     */
    @Transactional
    public ExitResponse update(UUID exitId, UUID itemId, ClearanceUpdateRequest request) {
        UUID tenantId = TenantContext.require();
        EmployeeExit exit = exits.findByTenantIdAndId(tenantId, exitId)
                .orElseThrow(() -> new ExitNotFoundException("No exit " + exitId + " in this tenant"));
        boolean manage = permissions.holds(ExitServiceImpl.MANAGE);
        boolean manager =
                !manage && permissions.holds(ExitServiceImpl.APPROVE) && people.callerManages(exit.getEmployeeId());
        if (!manage && !manager) {
            throw new ExitNotFoundException("No exit " + exitId + " in this tenant");
        }
        ExitClearance row = clearances
                .findByTenantIdAndIdAndExitId(tenantId, itemId, exitId)
                .orElseThrow(() -> new ExitNotFoundException("No clearance item " + itemId + " on this exit"));
        if (manager && !row.isManagerMayTick()) {
            throw new AccessDeniedException("Only HR can change this item");
        }
        if (exit.getStatus() != ExitStatus.CONFIRMED && exit.getStatus() != ExitStatus.LEFT) {
            throw new ExitConflictException("The clearance can be changed only on a confirmed exit");
        }
        Map<String, String> errors = new LinkedHashMap<>();
        if (request == null || request.status() == null) {
            errors.put("status", "status is required: DONE, WAIVED or PENDING");
        }
        String note = ExitRules.text(errors, "note", request == null ? null : request.note(), ExitClearance.MAX_NOTE);
        if (request != null && request.status() == ClearanceStatus.WAIVED && note == null) {
            errors.put("note", "A waiver needs a reason");
        }
        if (!errors.isEmpty()) {
            throw new ExitValidationException(errors);
        }
        String actor = ExitActor.current();
        Instant now = Instant.now();
        row.mark(request.status(), note, actor, now);
        clearances.saveAndFlush(row);

        long pending = clearances.countByTenantIdAndExitIdAndStatus(tenantId, exitId, ClearanceStatus.PENDING);
        if (pending == 0) {
            if (exit.clearanceComplete(now)) {
                notifier.cleared(tenantId, exit);
            }
        } else {
            exit.clearanceReopened();
        }
        exit.touchedBy(actor);
        return views.full(exits.saveAndFlush(exit));
    }
}
