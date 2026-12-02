package com.infinevo.hrms.exit;

import com.infinevo.core.approval.ApprovalDecideRequest;
import com.infinevo.core.approval.ApprovalDecision;
import com.infinevo.core.approval.ApprovalFlowType;
import com.infinevo.core.approval.ApprovalService;
import com.infinevo.core.approval.ApprovalStepResponse;
import com.infinevo.core.approval.InstanceStatus;
import com.infinevo.core.approval.SubjectRef;
import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.core.employee.EmploymentStatus;
import com.infinevo.core.exit.ExitReason;
import com.infinevo.core.exit.FinalSettlementFacts;
import com.infinevo.shared.authz.PermissionService;
import com.infinevo.shared.tenant.TenantContext;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Implementation of {@link ExitService} (W-103.1, .3). The exit row and its approval instance are written in one
 * transaction, as {@code RegularizationServiceImpl} does: if the engine refuses, nothing is saved.
 */
@Service
public class ExitServiceImpl implements ExitService {

    static final String READ = "hrms.exit.read";
    static final String MANAGE = "hrms.exit.manage";
    static final String APPROVE = "hrms.exit.approve";

    /** The approval engine's subject table for an exit. */
    static final String SUBJECT_TABLE = "employee_exit";

    /** The partial unique index: one live exit per employee (V288). */
    static final String INDEX_LIVE = "uk_employee_exit_live";

    static final String TERMINATION_REMARKS = "Exit process";

    private static final String NO_ACTIVE_DEFINITION = "No active approval definition found";
    private static final String ALREADY_OPEN = "An exit is already open for this employee";

    private final EmployeeExitRepository exits;
    private final ExitClearanceService clearance;
    private final ApprovalService approvalService;
    private final EmployeeService employeeService;
    private final PermissionService permissions;
    private final ExitPeople people;
    private final ExitViews views;
    private final ExitNotifier notifier;
    private final ObjectProvider<FinalSettlementFacts> settlementFacts;

    public ExitServiceImpl(
            EmployeeExitRepository exits,
            ExitClearanceService clearance,
            ApprovalService approvalService,
            EmployeeService employeeService,
            PermissionService permissions,
            ExitPeople people,
            ExitViews views,
            ExitNotifier notifier,
            ObjectProvider<FinalSettlementFacts> settlementFacts) {
        this.exits = Objects.requireNonNull(exits, "exits must not be null");
        this.clearance = Objects.requireNonNull(clearance, "clearance must not be null");
        this.approvalService = Objects.requireNonNull(approvalService, "approvalService must not be null");
        this.employeeService = Objects.requireNonNull(employeeService, "employeeService must not be null");
        this.permissions = Objects.requireNonNull(permissions, "permissions must not be null");
        this.people = Objects.requireNonNull(people, "people must not be null");
        this.views = Objects.requireNonNull(views, "views must not be null");
        this.notifier = Objects.requireNonNull(notifier, "notifier must not be null");
        this.settlementFacts = settlementFacts;
    }

    // ── The employee's own ──────────────────────────────────────────────

    @Override
    @Transactional(readOnly = true)
    public MyExitResponse mine() {
        EmployeeResponse me = requireMe();
        UUID tenantId = TenantContext.require();
        Optional<EmployeeExit> live =
                exits.findFirstByTenantIdAndEmployeeIdAndStatusIn(tenantId, me.id(), ExitStatus.LIVE);
        Integer noticeDays = people.noticePeriodDays(me.id());
        return new MyExitResponse(
                live.map(views::own).orElse(null),
                ExitRules.suggestedLastDay(people.today(), noticeDays),
                noticeDays,
                live.isEmpty() && ExitRules.CAN_RESIGN.contains(me.status()));
    }

    @Override
    @Transactional
    public ExitResponse resign(ResignRequest request) {
        EmployeeResponse me = requireMe();
        UUID tenantId = TenantContext.require();
        if (!ExitRules.CAN_RESIGN.contains(me.status())) {
            throw new ExitConflictException("Only an active or suspended employee can resign");
        }
        LocalDate today = people.today();
        Integer noticeDays = people.noticePeriodDays(me.id());
        Map<String, String> errors = new LinkedHashMap<>();
        LocalDate lastDay = request != null && request.lastWorkingDay() != null
                ? request.lastWorkingDay()
                : ExitRules.suggestedLastDay(today, noticeDays);
        String note = ExitRules.text(errors, "note", request == null ? null : request.note(), EmployeeExit.MAX_NOTE);
        if (lastDay == null) {
            errors.put("lastWorkingDay", "lastWorkingDay is required: no notice period is on record");
        } else if (lastDay.isBefore(today)) {
            errors.put("lastWorkingDay", "lastWorkingDay must be today or later");
        }
        ExitRules.checkLastDay(errors, me.dateOfJoining(), today, lastDay);
        throwIf(errors);
        refuseSecondLiveExit(tenantId, me.id());

        String actor = ExitActor.current();
        EmployeeExit exit = new EmployeeExit(
                tenantId,
                me.id(),
                ExitReason.RESIGNATION,
                ExitSource.EMPLOYEE,
                ExitStatus.SUBMITTED,
                today,
                lastDay,
                noticeDays,
                note,
                actor);
        Optional<UUID> manager = people.managerOnTheDay(me.id());
        if (manager.isEmpty()) {
            // No manager on the day: no approval is started and HR confirms (decision 2).
            exit.waitForHr(actor);
        }
        exit = saveNew(exit);
        if (manager.isPresent()) {
            UUID instanceId = startApproval(exit);
            exit.awaitManager(manager.get(), instanceId);
            exit = exits.saveAndFlush(exit);
        }
        notifier.resigned(tenantId, exit, manager.orElse(null));
        return views.own(exit);
    }

    @Override
    @Transactional
    public ExitResponse withdraw() {
        EmployeeResponse me = requireMe();
        UUID tenantId = TenantContext.require();
        EmployeeExit exit = exits.findFirstByTenantIdAndEmployeeIdAndStatusIn(tenantId, me.id(), ExitStatus.LIVE)
                .orElseThrow(() -> new ExitNotFoundException("You have no open resignation"));
        if (!ExitRules.canWithdraw(exit.getSource(), exit.getStatus())) {
            throw new ExitConflictException(
                    exit.getSource() != ExitSource.EMPLOYEE
                            ? "This exit was recorded by HR. Ask HR to cancel it."
                            : "Your resignation is confirmed and can no longer be withdrawn. Ask HR.");
        }
        closeApproval(exit, "Withdrawn by the employee");
        exit.withdraw(Instant.now(), ExitActor.current());
        return views.own(exits.saveAndFlush(exit));
    }

    // ── HR and the manager ──────────────────────────────────────────────

    @Override
    @Transactional(readOnly = true)
    public List<ExitListItem> list(ExitStatus status, boolean openOnly, boolean dueOnly) {
        UUID tenantId = TenantContext.require();
        boolean readAll = permissions.holds(READ);
        if (!readAll && !permissions.holds(APPROVE)) {
            return List.of();
        }
        LocalDate today = people.today();
        Stream<EmployeeExit> rows = exits.findByTenantIdOrderByCreatedAtDesc(tenantId).stream()
                .filter(e -> status == null || e.getStatus() == status)
                .filter(e -> !openOnly || e.getStatus().isOpen())
                .filter(e -> !dueOnly || ExitRules.canMarkAsLeft(e.getStatus(), e.getLastWorkingDay(), today));
        if (!readAll) {
            // An approver sees their own direct reports on the day (W-103 §7), and any exit whose open step the
            // approval engine lets them decide (escalated, reassigned, delegated). Worked out once for the list.
            ExitPeople.ApproverScope scope = people.approverScope();
            rows = rows.filter(scope::admits);
        }
        return views.list(rows.toList());
    }

    @Override
    @Transactional(readOnly = true)
    public ExitResponse get(UUID id) {
        return views.full(readable(id));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ExitResponse> latestFor(UUID employeeId) {
        UUID tenantId = TenantContext.require();
        if (employeeId == null) {
            return Optional.empty();
        }
        boolean readAll = permissions.holds(READ);
        if (!readAll && !permissions.holds(APPROVE)) {
            return Optional.empty();
        }
        return exits.findFirstByTenantIdAndEmployeeIdAndStatusIn(tenantId, employeeId, ExitStatus.LIVE)
                .or(() -> exits.findFirstByTenantIdAndEmployeeIdOrderByCreatedAtDesc(tenantId, employeeId))
                .filter(exit -> readAll || people.callerApproves(exit))
                .map(views::full);
    }

    @Override
    @Transactional
    public ExitResponse record(ExitRecordRequest request) {
        return doRecord(request, ExitSource.HR);
    }

    @Override
    @Transactional
    public ExitResponse recordForConfirmation(ExitRecordRequest request) {
        return doRecord(request, ExitSource.AI);
    }

    private ExitResponse doRecord(ExitRecordRequest request, ExitSource source) {
        UUID tenantId = TenantContext.require();
        Map<String, String> errors = new LinkedHashMap<>();
        if (request == null || request.employeeId() == null) {
            errors.put("employeeId", "employeeId is required");
        }
        if (request == null || request.reason() == null) {
            errors.put("reason", "reason is required");
        }
        throwIf(errors);
        EmployeeResponse employee = people.employee(request.employeeId());
        LocalDate today = people.today();
        ExitReason reason = request.reason();
        LocalDate noticeDate = ExitRules.noticeDateApplies(reason) ? request.noticeDate() : null;
        if (noticeDate == null && ExitRules.noticeDateRequired(reason)) {
            errors.put("noticeDate", "noticeDate is required for " + reason);
        }
        if (noticeDate != null && noticeDate.isAfter(today)) {
            errors.put("noticeDate", "noticeDate must not be after today");
        }
        ExitRules.checkLastDay(errors, employee.dateOfJoining(), noticeDate, request.lastWorkingDay());
        ExitRules.checkNoticeDays(errors, request.requiredNoticeDays());
        String note = ExitRules.text(errors, "note", request.note(), EmployeeExit.MAX_NOTE);
        boolean alreadyLeft = employee.status() == EmploymentStatus.TERMINATED;
        checkTerminationDate(errors, employee, request.lastWorkingDay());
        throwIf(errors);
        refuseSecondLiveExit(tenantId, employee.id());

        Integer noticeDays = request.requiredNoticeDays() != null
                ? request.requiredNoticeDays()
                : people.noticePeriodDays(employee.id());
        String actor = ExitActor.current();
        Instant now = Instant.now();
        EmployeeExit exit = new EmployeeExit(
                tenantId,
                employee.id(),
                reason,
                source,
                ExitStatus.WAITING_HR,
                noticeDate,
                request.lastWorkingDay(),
                noticeDays,
                null,
                actor);
        if (source == ExitSource.AI) {
            exit.change(reason, noticeDate, request.lastWorkingDay(), noticeDays, note, actor);
            exit = saveNew(exit);
            notifier.confirmationDue(tenantId, exit);
            return views.full(exit);
        }
        // Recorded on the screen by HR, the confirming party: confirmed at once (P4).
        exit.confirm(request.lastWorkingDay(), noticeDays, note, actor, now);
        exit = saveNew(exit);
        clearance.build(exit);
        if (alreadyLeft) {
            // Terminated by hand before the exit was recorded: the record is not touched, the exit is LEFT.
            exit.markLeft(now, actor);
            exit = exits.saveAndFlush(exit);
        }
        return views.full(exit);
    }

    @Override
    @Transactional
    public ExitResponse update(UUID id, ExitUpdateRequest request) {
        EmployeeExit exit = find(id);
        if (!exit.getStatus().isOpen()) {
            throw new ExitConflictException("This exit is " + label(exit.getStatus()) + " and cannot be changed");
        }
        Map<String, String> errors = new LinkedHashMap<>();
        if (request == null) {
            throw new ExitValidationException("request", "A request body is required");
        }
        EmployeeResponse employee = people.employee(exit.getEmployeeId());
        LocalDate today = people.today();
        ExitReason reason = request.reason() != null ? request.reason() : exit.getReason();
        LocalDate noticeDate = request.noticeDate() != null ? request.noticeDate() : exit.getNoticeDate();
        if (!ExitRules.noticeDateApplies(reason)) {
            noticeDate = null;
        }
        if (noticeDate == null && ExitRules.noticeDateRequired(reason)) {
            errors.put("noticeDate", "noticeDate is required for " + reason);
        }
        if (request.noticeDate() != null && request.noticeDate().isAfter(today)) {
            errors.put("noticeDate", "noticeDate must not be after today");
        }
        LocalDate lastDay = request.lastWorkingDay() != null ? request.lastWorkingDay() : exit.getLastWorkingDay();
        ExitRules.checkLastDay(errors, employee.dateOfJoining(), noticeDate, lastDay);
        ExitRules.checkNoticeDays(errors, request.requiredNoticeDays());
        if (request.lastWorkingDay() != null) {
            checkTerminationDate(errors, employee, lastDay);
        }
        Integer noticeDays =
                request.requiredNoticeDays() != null ? request.requiredNoticeDays() : exit.getRequiredNoticeDays();
        String note = request.note() != null
                ? ExitRules.text(errors, "note", request.note(), EmployeeExit.MAX_NOTE)
                : exit.getHrNote();
        throwIf(errors);
        exit.change(reason, noticeDate, lastDay, noticeDays, note, ExitActor.current());
        return views.full(exits.saveAndFlush(exit));
    }

    @Override
    @Transactional
    public ExitResponse agree(UUID id, ExitAgreeRequest request) {
        EmployeeExit exit = find(id);
        people.myId().orElseThrow(() -> notFound(id));
        // The reporting manager on the day, or whoever may decide the open step now (escalated, delegate).
        if (!people.callerApproves(exit)) {
            throw notFound(id);
        }
        if (exit.getStatus() != ExitStatus.SUBMITTED) {
            throw new ExitConflictException("This exit is not waiting for the manager");
        }
        Map<String, String> errors = new LinkedHashMap<>();
        String note = ExitRules.text(errors, "note", request == null ? null : request.note(), EmployeeExit.MAX_NOTE);
        LocalDate newDay = request == null ? null : request.lastWorkingDay();
        if (newDay != null) {
            if (newDay.isBefore(people.today())) {
                errors.put("lastWorkingDay", "lastWorkingDay must be today or later");
            }
            ExitRules.checkLastDay(
                    errors, people.employee(exit.getEmployeeId()).dateOfJoining(), exit.getNoticeDate(), newDay);
        }
        throwIf(errors);
        if (newDay != null) {
            exit.moveLastWorkingDay(newDay);
        }
        String actor = ExitActor.current();
        exit.managerAnswered(ManagerDecision.AGREED, note, Instant.now(), actor);
        exit = exits.saveAndFlush(exit);
        decideStep(exit, note);
        notifier.confirmationDue(exit.getTenantId(), exit);
        return views.full(exit);
    }

    @Override
    @Transactional
    public ExitResponse confirm(UUID id, ExitConfirmRequest request) {
        EmployeeExit exit = find(id);
        if (exit.getStatus() != ExitStatus.SUBMITTED && exit.getStatus() != ExitStatus.WAITING_HR) {
            throw new ExitConflictException("This exit is " + label(exit.getStatus()) + " and cannot be confirmed");
        }
        Map<String, String> errors = new LinkedHashMap<>();
        LocalDate lastDay = request != null && request.lastWorkingDay() != null
                ? request.lastWorkingDay()
                : exit.getLastWorkingDay();
        Integer noticeDays = request != null && request.requiredNoticeDays() != null
                ? request.requiredNoticeDays()
                : exit.getRequiredNoticeDays();
        ExitRules.checkNoticeDays(errors, noticeDays);
        String note = ExitRules.text(errors, "note", request == null ? null : request.note(), EmployeeExit.MAX_NOTE);
        EmployeeResponse employee = people.employee(exit.getEmployeeId());
        ExitRules.checkLastDay(errors, employee.dateOfJoining(), exit.getNoticeDate(), lastDay);
        checkTerminationDate(errors, employee, lastDay);
        throwIf(errors);
        if (exit.getStatus() == ExitStatus.SUBMITTED) {
            // P2: HR confirms over a manager who has not answered; the manager's step closes.
            closeApproval(exit, "Confirmed by HR");
        }
        exit.confirm(lastDay, noticeDays, note, ExitActor.current(), Instant.now());
        exit = exits.saveAndFlush(exit);
        clearance.build(exit);
        if (exit.getSource() == ExitSource.EMPLOYEE) {
            notifier.confirmed(exit.getTenantId(), exit);
        }
        return views.full(exit);
    }

    @Override
    @Transactional
    public ExitResponse cancel(UUID id, ExitCancelRequest request) {
        Map<String, String> errors = new LinkedHashMap<>();
        String reason =
                ExitRules.text(errors, "reason", request == null ? null : request.reason(), EmployeeExit.MAX_REASON);
        if (reason == null) {
            errors.put("reason", "reason is required");
        }
        throwIf(errors);
        EmployeeExit exit = find(id);
        if (!exit.getStatus().isOpen()) {
            throw new ExitConflictException("This exit is " + label(exit.getStatus()) + " and cannot be cancelled");
        }
        FinalSettlementFacts facts = settlementFacts == null ? null : settlementFacts.getIfAvailable();
        if (facts != null
                && facts.settlementOf(exit.getTenantId(), exit.getEmployeeId()).isPresent()) {
            throw new ExitConflictException("Cancel the final settlement first.");
        }
        closeApproval(exit, "Exit cancelled by HR");
        exit.cancel(reason, Instant.now(), ExitActor.current());
        return views.full(exits.saveAndFlush(exit));
    }

    @Override
    @Transactional
    public ExitResponse markLeft(UUID id) {
        EmployeeExit exit = find(id);
        if (exit.getStatus() == ExitStatus.LEFT) {
            throw new ExitConflictException("Already marked as left");
        }
        if (exit.getStatus() != ExitStatus.CONFIRMED) {
            throw new ExitConflictException("Only a confirmed exit can be marked as left");
        }
        LocalDate today = people.today();
        if (!ExitRules.canMarkAsLeft(exit.getStatus(), exit.getLastWorkingDay(), today)) {
            throw new ExitConflictException("The employee works until " + exit.getLastWorkingDay()
                    + ". Mark as left from " + exit.getLastWorkingDay().plusDays(1) + ".");
        }
        String actor = ExitActor.current();
        exit.markLeft(Instant.now(), actor);
        // Flushed first: a second press at the same moment fails here on the version, before anything else moves.
        exit = exits.saveAndFlush(exit);
        EmployeeResponse employee = people.employee(exit.getEmployeeId());
        if (employee.status() != EmploymentStatus.TERMINATED) {
            employeeService.terminate(
                    employee.id(), exit.getLastWorkingDay(), exit.getReason().name(), TERMINATION_REMARKS, actor);
        }
        return views.full(exit);
    }

    // ── Helpers ─────────────────────────────────────────────────────────

    /**
     * The exit for {@code hrms.exit.read}, or for its approver with {@code hrms.exit.approve}: the leaver's manager on
     * the day, or whoever may decide its open step now ({@link ExitPeople#callerApproves}); 404 for anyone else.
     */
    EmployeeExit readable(UUID id) {
        EmployeeExit exit = find(id);
        if (permissions.holds(READ)) {
            return exit;
        }
        if (permissions.holds(APPROVE) && people.callerApproves(exit)) {
            return exit;
        }
        throw notFound(id);
    }

    /**
     * An employee already {@code TERMINATED} (by hand, before or during the exit) left on the termination date on
     * record: the exit's last working day must be that day, on record, on confirm and on a change of the day.
     */
    private static void checkTerminationDate(Map<String, String> errors, EmployeeResponse employee, LocalDate lastDay) {
        if (employee.status() == EmploymentStatus.TERMINATED
                && lastDay != null
                && !lastDay.equals(employee.terminationDate())) {
            errors.put(
                    "lastWorkingDay",
                    "lastWorkingDay must be the termination date on record, " + employee.terminationDate());
        }
    }

    private EmployeeExit find(UUID id) {
        UUID tenantId = TenantContext.require();
        if (id == null) {
            throw notFound(null);
        }
        return exits.findByTenantIdAndId(tenantId, id).orElseThrow(() -> notFound(id));
    }

    private static ExitNotFoundException notFound(UUID id) {
        return new ExitNotFoundException("No exit " + id + " in this tenant");
    }

    private EmployeeResponse requireMe() {
        return people.me()
                .orElseThrow(() -> new AccessDeniedException("No employee profile linked to current user account"));
    }

    private void refuseSecondLiveExit(UUID tenantId, UUID employeeId) {
        if (exits.existsByTenantIdAndEmployeeIdAndStatusIn(tenantId, employeeId, ExitStatus.LIVE)) {
            throw new ExitConflictException(ALREADY_OPEN);
        }
    }

    /** Saves a new exit; two at the same moment both pass the exists check, and the index decides. */
    private EmployeeExit saveNew(EmployeeExit exit) {
        try {
            return exits.saveAndFlush(exit);
        } catch (DataIntegrityViolationException e) {
            if (namesIndex(e, INDEX_LIVE)) {
                throw new ExitConflictException(ALREADY_OPEN);
            }
            throw e;
        }
    }

    private UUID startApproval(EmployeeExit exit) {
        try {
            return approvalService.start(
                    ApprovalFlowType.EXIT, new SubjectRef(SUBJECT_TABLE, exit.getId()), exit.getEmployeeId());
        } catch (IllegalStateException e) {
            // The tenant has no active EXIT definition: the state of the tenant, a 409; the transaction rolls back.
            if (e.getMessage() != null && e.getMessage().startsWith(NO_ACTIVE_DEFINITION)) {
                throw new ExitConflictException(e.getMessage());
            }
            throw e;
        }
    }

    /**
     * The approver agreed on the exit page: the open inbox step is decided {@code APPROVED} when the engine lets the
     * caller decide it (the assignee, after an escalation or as a delegate too), so it leaves the inbox as an answer.
     * A step held by someone else (the reporting manager agreed after an escalation took the step away) is closed.
     */
    private void decideStep(EmployeeExit exit, String note) {
        if (exit.getApprovalInstanceId() == null) {
            return;
        }
        Optional<ApprovalStepResponse> step;
        try {
            var instance = approvalService.getInstance(exit.getApprovalInstanceId());
            if (instance.status() != InstanceStatus.PENDING) {
                return;
            }
            step = instance.steps().stream().filter(s -> s.decision() == null).findFirst();
        } catch (NoSuchElementException e) {
            return;
        }
        if (step.isPresent() && approvalService.callerMayDecide(exit.getApprovalInstanceId())) {
            approvalService.decide(
                    step.get().id(),
                    new ApprovalDecideRequest(ApprovalDecision.APPROVED, note == null ? "Agreed" : note));
        } else {
            approvalService.closeInstance(exit.getTenantId(), exit.getApprovalInstanceId(), "Agreed on the exit page");
        }
    }

    /** Closes the manager's step, so the exit leaves the inbox. Nothing to do when there is none. */
    private void closeApproval(EmployeeExit exit, String comment) {
        if (exit.getApprovalInstanceId() != null) {
            approvalService.closeInstance(exit.getTenantId(), exit.getApprovalInstanceId(), comment);
        }
    }

    private static void throwIf(Map<String, String> errors) {
        if (!errors.isEmpty()) {
            throw new ExitValidationException(errors);
        }
    }

    private static String label(ExitStatus status) {
        return switch (status) {
            case SUBMITTED -> "waiting for the manager";
            case WAITING_HR -> "waiting for HR";
            case CONFIRMED -> "confirmed";
            case LEFT -> "closed: the employee has left";
            case WITHDRAWN -> "withdrawn";
            case CANCELLED -> "cancelled";
        };
    }

    /** Whether an index name appears anywhere in a throwable's cause chain. */
    static boolean namesIndex(Throwable e, String indexName) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            String message = t.getMessage();
            if (message != null && message.contains(indexName)) {
                return true;
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return false;
    }
}
