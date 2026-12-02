package com.infinevo.hrms.exit;

import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.exit.FinalSettlementFacts;
import com.infinevo.shared.entitlement.EntitlementService;
import com.infinevo.shared.entitlement.PlatformModule;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Builds what the exit endpoints return (W-103 §11): names read in one batch (D-79), never one per row, and the
 * clearance counts of a whole list in one query.
 */
@Component
class ExitViews {

    private final ExitPeople people;
    private final ExitClearanceRepository clearances;
    private final ObjectProvider<FinalSettlementFacts> settlementFacts;
    private final ObjectProvider<EntitlementService> entitlements;

    ExitViews(
            ExitPeople people,
            ExitClearanceRepository clearances,
            ObjectProvider<FinalSettlementFacts> settlementFacts,
            ObjectProvider<EntitlementService> entitlements) {
        this.people = Objects.requireNonNull(people, "people must not be null");
        this.clearances = Objects.requireNonNull(clearances, "clearances must not be null");
        this.settlementFacts = settlementFacts;
        this.entitlements = entitlements;
    }

    /**
     * The leaver's final settlement as payroll reports it through core's port (W-103.4), or null: none started, no
     * Payroll in the build, or a tenant without Payroll.
     */
    FinalSettlementFacts.FinalSettlement settlementOf(EmployeeExit exit) {
        FinalSettlementFacts facts = settlementFacts == null ? null : settlementFacts.getIfAvailable();
        if (facts == null) {
            return null;
        }
        return facts.settlementOf(exit.getTenantId(), exit.getEmployeeId()).orElse(null);
    }

    /**
     * The settlement state of each live exit's leaver, for a list, in one call to payroll's port (one query there);
     * only a live exit can have one that matters.
     */
    private Map<UUID, FinalSettlementFacts.Status> settlementStatuses(UUID tenantId, List<EmployeeExit> exits) {
        FinalSettlementFacts facts = settlementFacts == null ? null : settlementFacts.getIfAvailable();
        if (facts == null) {
            return Map.of();
        }
        Set<UUID> live = exits.stream()
                .filter(e -> e.getStatus().isLive())
                .map(EmployeeExit::getEmployeeId)
                .collect(Collectors.toSet());
        if (live.isEmpty()) {
            return Map.of();
        }
        Map<UUID, FinalSettlementFacts.Status> statuses = facts.statusesOf(tenantId, live);
        return statuses == null ? Map.of() : statuses;
    }

    /** Whether the bound tenant holds Payroll: it decides the relieving letter's rule (W-103 §8). */
    boolean payrollModule() {
        EntitlementService service = entitlements == null ? null : entitlements.getIfAvailable();
        return service != null && service.holds(PlatformModule.PAYROLL);
    }

    /** Both letters of the exit, each with whether it can be opened today (W-103.5). */
    List<ExitLetterState> letters(EmployeeExit exit, FinalSettlementFacts.FinalSettlement settlement, boolean payroll) {
        return List.of(
                ExitLetterBuilder.experience(exit, people.today()),
                ExitLetterBuilder.relieving(exit, payroll, settlement));
    }

    /** The exit page's view, for HR and the leaver's manager. */
    ExitResponse full(EmployeeExit exit) {
        return build(exit, false);
    }

    /** The leaver's own view: no manager's or HR's note, no approval id. */
    ExitResponse own(EmployeeExit exit) {
        return build(exit, true);
    }

    private ExitResponse build(EmployeeExit exit, boolean own) {
        UUID tenantId = exit.getTenantId();
        List<ExitClearance> rows = exit.getId() == null
                ? List.of()
                : clearances.findByTenantIdAndExitIdOrderBySortOrderAscTitleAsc(tenantId, exit.getId());
        Set<String> actors = new HashSet<>();
        Stream.of(exit.getConfirmedBy(), exit.getCancelledBy(), exit.getLeftBy())
                .filter(Objects::nonNull)
                .forEach(actors::add);
        rows.stream().map(ExitClearance::getDoneBy).filter(Objects::nonNull).forEach(actors::add);
        Map<String, String> actorNames = people.actorNames(actors);
        Set<UUID> ids = new HashSet<>();
        ids.add(exit.getEmployeeId());
        if (exit.getManagerEmployeeId() != null) {
            ids.add(exit.getManagerEmployeeId());
        }
        Map<UUID, String> names = people.names(ids);
        EmployeeResponse employee =
                people.employees(List.of(exit.getEmployeeId())).get(exit.getEmployeeId());
        LocalDate today = people.today();
        int pending = (int) rows.stream()
                .filter(r -> r.getStatus() == ClearanceStatus.PENDING)
                .count();
        boolean markable = ExitRules.canMarkAsLeft(exit.getStatus(), exit.getLastWorkingDay(), today);
        boolean payroll = payrollModule();
        FinalSettlementFacts.FinalSettlement settlement = exit.getStatus().isLive() ? settlementOf(exit) : null;
        // What the caller may do next, by the rules the server applies on each action; none on the own view.
        ExitStatus status = exit.getStatus();
        boolean manage = !own && people.holds(ExitServiceImpl.MANAGE);
        boolean canAgree = !own
                && status == ExitStatus.SUBMITTED
                && people.holds(ExitServiceImpl.APPROVE)
                && people.callerApproves(exit);
        return new ExitResponse(
                exit.getId(),
                exit.getEmployeeId(),
                names.get(exit.getEmployeeId()),
                employee == null ? null : employee.employeeNumber(),
                employee == null ? null : employee.dateOfJoining(),
                exit.getReason(),
                exit.getSource(),
                exit.getStatus(),
                exit.getNoticeDate(),
                exit.getRequestedLastWorkingDay(),
                exit.getLastWorkingDay(),
                exit.getRequiredNoticeDays(),
                ExitRules.noticeShortfall(
                        exit.getReason(), exit.getRequiredNoticeDays(), exit.getNoticeDate(), exit.getLastWorkingDay()),
                exit.getEmployeeNote(),
                exit.getManagerEmployeeId(),
                exit.getManagerEmployeeId() == null ? null : names.get(exit.getManagerEmployeeId()),
                exit.getManagerDecision(),
                own ? null : exit.getManagerNote(),
                exit.getManagerDecidedAt(),
                own ? null : exit.getApprovalInstanceId(),
                exit.getConfirmedAt(),
                name(actorNames, exit.getConfirmedBy()),
                own ? null : exit.getHrNote(),
                exit.getCancelReason(),
                exit.getCancelledAt(),
                name(actorNames, exit.getCancelledBy()),
                exit.getWithdrawnAt(),
                exit.getLeftAt(),
                name(actorNames, exit.getLeftBy()),
                exit.getClearanceCompletedAt(),
                rows.size(),
                pending,
                rows.stream().map(r -> ClearanceResponse.from(r, actorNames)).toList(),
                !own && markable,
                exit.getLastWorkingDay() == null
                        ? null
                        : exit.getLastWorkingDay().plusDays(1),
                ExitRules.canWithdraw(exit.getSource(), exit.getStatus()),
                own ? null : settlementWarning(exit, settlement),
                exit.getVersion(),
                exit.getCreatedAt(),
                own ? null : settlement,
                payroll,
                letters(exit, settlement, payroll),
                canAgree,
                manage && (status == ExitStatus.SUBMITTED || status == ExitStatus.WAITING_HR),
                manage && status == ExitStatus.CONFIRMED,
                manage && status.isOpen());
    }

    /** One row per exit, with the clearance counts of the whole list read at once. */
    List<ExitListItem> list(List<EmployeeExit> exits) {
        if (exits.isEmpty()) {
            return List.of();
        }
        UUID tenantId = exits.get(0).getTenantId();
        List<UUID> exitIds = exits.stream().map(EmployeeExit::getId).toList();
        Map<UUID, List<ExitClearance>> byExit = clearances.findByTenantIdAndExitIdIn(tenantId, exitIds).stream()
                .collect(Collectors.groupingBy(ExitClearance::getExitId));
        Set<UUID> employeeIds = exits.stream().map(EmployeeExit::getEmployeeId).collect(Collectors.toSet());
        Map<UUID, String> names = people.names(employeeIds);
        Map<UUID, EmployeeResponse> employees = people.employees(employeeIds);
        Map<UUID, FinalSettlementFacts.Status> settlements = settlementStatuses(tenantId, exits);
        LocalDate today = people.today();
        List<ExitListItem> items = new ArrayList<>();
        for (EmployeeExit exit : exits) {
            List<ExitClearance> rows = byExit.getOrDefault(exit.getId(), List.of());
            int done = (int) rows.stream()
                    .filter(r -> r.getStatus() != ClearanceStatus.PENDING)
                    .count();
            EmployeeResponse employee = employees.get(exit.getEmployeeId());
            String number = employee == null ? null : employee.employeeNumber();
            items.add(new ExitListItem(
                    exit.getId(),
                    exit.getEmployeeId(),
                    names.get(exit.getEmployeeId()),
                    number,
                    exit.getReason(),
                    exit.getSource(),
                    exit.getStatus(),
                    exit.getLastWorkingDay(),
                    done,
                    rows.size(),
                    ExitRules.canMarkAsLeft(exit.getStatus(), exit.getLastWorkingDay(), today),
                    exit.getStatus().isLive() ? settlements.get(exit.getEmployeeId()) : null));
        }
        return items;
    }

    /** "The final settlement uses <date>" when payroll worked it out on another last day (W-103 §3). */
    private static String settlementWarning(EmployeeExit exit, FinalSettlementFacts.FinalSettlement settlement) {
        if (settlement == null
                || settlement.lastWorkingDay() == null
                || settlement.lastWorkingDay().equals(exit.getLastWorkingDay())) {
            return null;
        }
        return "The final settlement uses " + ExitNotifier.DATE.format(settlement.lastWorkingDay());
    }

    private static String name(Map<String, String> names, String actor) {
        return actor == null ? null : names.get(actor);
    }
}
