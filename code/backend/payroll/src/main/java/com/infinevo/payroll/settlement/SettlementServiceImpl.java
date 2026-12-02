package com.infinevo.payroll.settlement;

import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.core.exit.ExitFacts;
import com.infinevo.core.exit.ExitSummary;
import com.infinevo.core.leave.LeaveConsumptionService;
import com.infinevo.core.leave.LeaveEncashmentResult;
import com.infinevo.core.payinput.PayInputKind;
import com.infinevo.core.user.ActorNameService;
import com.infinevo.payroll.gratuity.GratuityConflictException;
import com.infinevo.payroll.gratuity.GratuityService;
import com.infinevo.payroll.gratuity.GratuitySettlementCreateRequest;
import com.infinevo.payroll.gratuity.GratuitySettlementResponse;
import com.infinevo.payroll.gratuity.GratuitySettlementStatus;
import com.infinevo.payroll.gratuity.GratuityValidationException;
import com.infinevo.payroll.payrun.EmployeeNotInRunException;
import com.infinevo.payroll.payrun.EmployeePayRunResponse;
import com.infinevo.payroll.payrun.InclusionStatus;
import com.infinevo.payroll.payrun.PayRunResponse;
import com.infinevo.payroll.payrun.PayRunService;
import com.infinevo.payroll.payrun.PayRunSettlementInput;
import com.infinevo.payroll.payrun.PayRunStatus;
import com.infinevo.payroll.payrun.PayRunStatusChangedEvent;
import com.infinevo.payroll.payrun.PayRunType;
import com.infinevo.payroll.payrun.SalaryHoldRelease;
import com.infinevo.payroll.payrun.SkipReason;
import com.infinevo.payroll.schedule.NoPayScheduleException;
import com.infinevo.shared.tenant.TenantContext;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Implementation of {@link SettlementService} (W-90.3).
 *
 * <p>After every change to a draft the final tax line and the four totals are worked out again from the
 * included lines.
 *
 * <p>The methods that draft or work out tax are not {@code @Transactional}, as those of
 * {@code PayRunServiceImpl} are not: the settlement is read, the lines and the tax are worked out with no
 * transaction open - so a missing salary or declaration is an answer and never a transaction marked for
 * rollback, and one database connection is in use at a time - and the result is then saved in one short
 * transaction. The version of the settlement guards that save: a settlement changed or approved in
 * between is refused. Cancelling and the pay run listener are each one transaction. Approval works the
 * tax out again first, the same way, and is then one transaction.
 */
@Service
public class SettlementServiceImpl implements SettlementService {

    private static final Logger log = LoggerFactory.getLogger(SettlementServiceImpl.class);
    private static final int MAX_REASON_LENGTH = 500;
    private static final int MAX_LABEL_LENGTH = 120;
    private static final int MAX_NOTICE_DAYS = 365;
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("999999999999.99");
    private static final DateTimeFormatter MONTH_NAME = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);
    private static final String TAX_FREE_SUFFIX = " (tax-free)";
    static final String TAX_CHANGED =
            "The tax figure changed since this settlement was last worked out. Review it and approve again.";
    static final String LEAVE_CHANGED = "The leave balance changed since this settlement was last worked out."
            + " Review the leave line and approve again.";
    private static final Comparator<FnfSettlementLine> STATEMENT_ORDER = Comparator.comparingInt(
                    FnfSettlementLine::getSortOrder)
            .thenComparing(FnfSettlementLine::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(line -> String.valueOf(line.getId()));

    private final FnfSettlementRepository settlements;
    private final FnfSettlementLineRepository lineRepository;
    private final EmployeeService employeeService;
    private final SettlementDrafter drafter;
    private final SettlementTaxCalculator taxCalculator;
    private final PayRunService payRunService;
    private final GratuityService gratuityService;
    private final TransactionTemplate readTransaction;
    private final TransactionTemplate writeTransaction;

    public SettlementServiceImpl(
            FnfSettlementRepository settlements,
            FnfSettlementLineRepository lineRepository,
            EmployeeService employeeService,
            SettlementDrafter drafter,
            SettlementTaxCalculator taxCalculator,
            PayRunService payRunService,
            GratuityService gratuityService,
            PlatformTransactionManager transactionManager) {
        this.settlements = Objects.requireNonNull(settlements, "settlements must not be null");
        this.lineRepository = Objects.requireNonNull(lineRepository, "lineRepository must not be null");
        this.employeeService = Objects.requireNonNull(employeeService, "employeeService must not be null");
        this.drafter = Objects.requireNonNull(drafter, "drafter must not be null");
        this.taxCalculator = Objects.requireNonNull(taxCalculator, "taxCalculator must not be null");
        this.payRunService = Objects.requireNonNull(payRunService, "payRunService must not be null");
        this.gratuityService = Objects.requireNonNull(gratuityService, "gratuityService must not be null");
        // Null only in a unit test with no database: the work then runs as it is.
        if (transactionManager == null) {
            this.readTransaction = null;
            this.writeTransaction = null;
        } else {
            this.readTransaction = new TransactionTemplate(transactionManager);
            this.readTransaction.setReadOnly(true);
            this.writeTransaction = new TransactionTemplate(transactionManager);
        }
    }

    // ── preview and start

    /**
     * D-79: names the people a settlement records (who approved, cancelled, created it, who changed a
     * line) in its reply; the columns keep the account id. Setter-injected and optional, as in
     * {@code PayRunServiceImpl}; {@code null} sends the names as null.
     */
    private ActorNameService actorNameService;

    @Autowired(required = false)
    void setActorNameService(ActorNameService actorNameService) {
        this.actorNameService = actorNameService;
    }

    /**
     * Takes the encashed leave days off the balance when a settlement is paid (W-90 §3). Setter-injected
     * and optional the same way; {@code null} (a unit test) leaves the balance alone.
     */
    private LeaveConsumptionService leaveConsumptionService;

    @Autowired(required = false)
    void setLeaveConsumptionService(LeaveConsumptionService leaveConsumptionService) {
        this.leaveConsumptionService = leaveConsumptionService;
    }

    /** The company name on the statement. Optional the same way; {@code null} sends no company block. */
    private SettlementCompanyReader companyReader;

    @Autowired(required = false)
    void setCompanyReader(SettlementCompanyReader companyReader) {
        this.companyReader = companyReader;
    }

    /**
     * W-103.4: the leaver's confirmed exit in HRMS, through core's port. Setter-injected and optional; {@code null}
     * (no HRMS in the build, or a unit test) fills nothing.
     */
    private ExitFacts exitFacts;

    @Autowired(required = false)
    void setExitFacts(ExitFacts exitFacts) {
        this.exitFacts = exitFacts;
    }

    @Override
    public Optional<ExitSummary> exitOf(UUID employeeId) {
        UUID tenantId = TenantContext.require();
        if (employeeId == null || exitFacts == null) {
            return Optional.empty();
        }
        return exitFacts.confirmedExit(tenantId, employeeId);
    }

    /**
     * The request with the fields it leaves empty filled from the confirmed exit (W-103.4): last working day, notice
     * date, reason and notice days. A value the request sends wins. The exit is returned beside it when it filled
     * anything, so the statement can say so.
     */
    private Filled fillFromExit(SettlementRequest request) {
        if (request == null || request.employeeId() == null || exitFacts == null) {
            return new Filled(request, null);
        }
        Optional<ExitSummary> found = exitFacts.confirmedExit(TenantContext.require(), request.employeeId());
        if (found.isEmpty()) {
            return new Filled(request, null);
        }
        ExitSummary exit = found.get();
        boolean any = (request.lastWorkingDay() == null && exit.lastWorkingDay() != null)
                || (request.noticeGivenOn() == null && exit.noticeDate() != null)
                || (request.reason() == null && exit.reason() != null)
                || (request.requiredNoticeDays() == null && exit.requiredNoticeDays() != null);
        if (!any) {
            return new Filled(request, null);
        }
        SettlementRequest filled = new SettlementRequest(
                request.employeeId(),
                request.lastWorkingDay() != null ? request.lastWorkingDay() : exit.lastWorkingDay(),
                request.noticeGivenOn() != null ? request.noticeGivenOn() : exit.noticeDate(),
                request.reason() != null ? request.reason() : toSettlementReason(exit.reason()),
                request.requiredNoticeDays() != null ? request.requiredNoticeDays() : exit.requiredNoticeDays(),
                request.salaryHeld());
        return new Filled(filled, exit);
    }

    /** Core's exit reason as payroll's: the same five names (W-103 §5). */
    static SettlementReason toSettlementReason(com.infinevo.core.exit.ExitReason reason) {
        return reason == null ? null : SettlementReason.valueOf(reason.name());
    }

    /** The note on the statement of a settlement filled from the exit. */
    static String filledNote(ExitSummary exit) {
        return exit.confirmedOn() == null
                ? "Filled from the confirmed exit."
                : "Filled from the exit confirmed on " + exit.confirmedOn().format(DAY) + ".";
    }

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH);

    private record Filled(SettlementRequest request, ExitSummary exit) {}

    /** Puts the "filled from the exit" note first on the draft's notes. */
    private static void noteFilled(FnfSettlement settlement, ExitSummary exit) {
        if (exit == null) {
            return;
        }
        List<String> notes = new ArrayList<>();
        notes.add(filledNote(exit));
        notes.addAll(SettlementJson.readNotes(settlement.getDraftNotes()));
        settlement.setDraftNotes(SettlementJson.write(notes));
    }

    @Override
    public SettlementResponse preview(SettlementRequest original) {
        UUID tenantId = TenantContext.require();
        Filled filled = fillFromExit(original);
        SettlementRequest request = filled.request();
        EmployeeResponse employee = validate(request, request == null ? null : request.employeeId());
        String actor = SettlementActor.current();

        FnfSettlement settlement = new FnfSettlement(tenantId, employee.id(), actor);
        applyHeader(settlement, request, Boolean.TRUE.equals(request.salaryHeld()));
        List<FnfSettlementLine> lines = new ArrayList<>();
        redraft(settlement, employee, lines, new ArrayList<>(), actor);
        noteFilled(settlement, filled.exit());
        return toResponse(settlement, employee, lines, false);
    }

    @Override
    public SettlementResponse start(SettlementRequest original) {
        UUID tenantId = TenantContext.require();
        Filled filled = fillFromExit(original);
        SettlementRequest request = filled.request();
        EmployeeResponse employee = validate(request, request == null ? null : request.employeeId());
        boolean salaryHeld = Boolean.TRUE.equals(request.salaryHeld());

        if (inRead(() -> settlements
                .findFirstByTenantIdAndEmployeeIdAndStatusNot(tenantId, employee.id(), SettlementStatus.CANCELLED)
                .isPresent())) {
            throw alreadyExists();
        }
        if (salaryHeld) {
            refuseHoldWhenMonthIsPaid(employee.id(), request.lastWorkingDay());
        }

        String actor = SettlementActor.current();
        FnfSettlement settlement = new FnfSettlement(tenantId, employee.id(), actor);
        applyHeader(settlement, request, salaryHeld);
        // Drafted before the first write: a missing salary is a 400 with nothing saved.
        List<FnfSettlementLine> lines = new ArrayList<>();
        redraft(settlement, employee, lines, new ArrayList<>(), actor);
        noteFilled(settlement, filled.exit());
        try {
            settlement = save(settlement, lines, List.of(), actor);
        } catch (DataIntegrityViolationException e) {
            // Two requests at once: the unique index let only one through.
            throw alreadyExists();
        }
        log.info(
                "Settlement started: tenant {}, employee {}, settlement {}, last working day {}, salary held {}, actor"
                        + " {}",
                tenantId,
                employee.id(),
                settlement.getId(),
                settlement.getLastWorkingDay(),
                salaryHeld,
                actor);
        return toResponse(settlement, employee, lines, false);
    }

    // ── reads

    @Override
    @Transactional(readOnly = true)
    public SettlementResponse get(UUID id) {
        FnfSettlement settlement = require(id);
        return toResponse(settlement, employeeOf(settlement), linesOf(settlement), false);
    }

    @Override
    @Transactional(readOnly = true)
    public List<SettlementListItem> list(SettlementStatus status) {
        UUID tenantId = TenantContext.require();
        List<FnfSettlement> found = status == null
                ? settlements.findByTenantIdOrderByCreatedAtDesc(tenantId)
                : settlements.findByTenantIdAndStatusOrderByCreatedAtDesc(tenantId, status);
        if (found.isEmpty()) {
            return List.of();
        }
        // Deleted and terminated employees too: a leaver must still be named.
        Map<UUID, EmployeeResponse> employees = employeeService.findByIdInIncludingDeleted(
                found.stream().map(FnfSettlement::getEmployeeId).collect(Collectors.toSet()));
        return found.stream()
                .map(settlement -> toListItem(settlement, employees.get(settlement.getEmployeeId())))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SettlementListItem> latestForEmployee(UUID employeeId) {
        UUID tenantId = TenantContext.require();
        Objects.requireNonNull(employeeId, "employeeId must not be null");
        Optional<FnfSettlement> found = settlements
                .findFirstByTenantIdAndEmployeeIdAndStatusNot(tenantId, employeeId, SettlementStatus.CANCELLED)
                .or(() -> settlements.findFirstByTenantIdAndEmployeeIdOrderByCreatedAtDesc(tenantId, employeeId));
        if (found.isEmpty()) {
            return Optional.empty();
        }
        EmployeeResponse employee =
                employeeService.findByIdInIncludingDeleted(List.of(employeeId)).get(employeeId);
        return Optional.of(toListItem(found.get(), employee));
    }

    private static SettlementListItem toListItem(FnfSettlement settlement, EmployeeResponse employee) {
        return new SettlementListItem(
                settlement.getId(),
                employeeSummary(settlement.getEmployeeId(), employee),
                settlement.getLastWorkingDay(),
                settlement.getReason(),
                settlement.isSalaryHeld(),
                settlement.getStatus(),
                totalsOf(settlement),
                settlement.getPayrunId(),
                settlement.getApprovedAt(),
                settlement.getPaidAt(),
                settlement.getCreatedAt(),
                settlement.getUnpaidSalaryMonth());
    }

    @Override
    @Transactional(readOnly = true)
    public SettlementResponse ownSettlement() {
        UUID tenantId = TenantContext.require();
        EmployeeResponse employee = employeeService
                .currentEmployee()
                .orElseThrow(() -> new SettlementNotFoundException("No settlement statement is available"));
        FnfSettlement settlement = settlements
                .findFirstByTenantIdAndEmployeeIdAndStatusNot(tenantId, employee.id(), SettlementStatus.CANCELLED)
                .filter(found ->
                        found.getStatus() == SettlementStatus.APPROVED || found.getStatus() == SettlementStatus.PAID)
                .orElseThrow(() -> new SettlementNotFoundException("No settlement statement is available"));
        return toResponse(settlement, employee, linesOf(settlement), true);
    }

    // ── changes to a draft

    @Override
    public SettlementResponse updateHeader(UUID id, SettlementRequest request) {
        FnfSettlement settlement = requireDraft(id);
        EmployeeResponse employee = validate(request, settlement.getEmployeeId());
        boolean salaryHeld = request.salaryHeld() == null ? settlement.isSalaryHeld() : request.salaryHeld();
        if (salaryHeld) {
            refuseHoldWhenMonthIsPaid(employee.id(), request.lastWorkingDay());
        }
        // The month whose salary this settlement held until now, when this change lets it go: the hold
        // switched off, or the last working day moved to another month.
        YearMonth heldUntilNow = settlement.isSalaryHeld() && settlement.getLastWorkingDay() != null
                ? YearMonth.from(settlement.getLastWorkingDay())
                : null;
        boolean letsGo =
                heldUntilNow != null && (!salaryHeld || !heldUntilNow.equals(YearMonth.from(request.lastWorkingDay())));
        String actor = SettlementActor.current();
        applyHeader(settlement, request, salaryHeld);

        List<FnfSettlementLine> lines = linesOf(settlement);
        List<FnfSettlementLine> removed = new ArrayList<>();
        redraft(settlement, employee, lines, removed, actor);
        if (letsGo) {
            // After drafting, so a 400 from the draft changes nothing; before the save, so a refusal
            // saves nothing. Should the save then fail, the monthly run drops a held employee again
            // when it is locked.
            releaseHoldOrRefuse(employee.id(), heldUntilNow);
        }
        settlement = save(settlement, lines, removed, actor);
        return toResponse(settlement, employee, lines, false);
    }

    /**
     * The monthly run of {@code month} takes the employee back when it is still a draft. One that is
     * locked or further has left them out for good, so the salary can only be paid here.
     */
    private void releaseHoldOrRefuse(UUID employeeId, YearMonth month) {
        if (payRunService.releaseSalaryHold(employeeId, month) == SalaryHoldRelease.LEFT_OUT) {
            throw new SettlementConflictException("The monthly run for " + month.format(MONTH_NAME)
                    + " has already left this person out, so the salary must stay in this settlement.");
        }
    }

    @Override
    public SettlementResponse recalculate(UUID id) {
        FnfSettlement settlement = requireDraft(id);
        EmployeeResponse employee = employeeService.get(settlement.getEmployeeId());
        String actor = SettlementActor.current();

        List<FnfSettlementLine> lines = linesOf(settlement);
        List<FnfSettlementLine> removed = new ArrayList<>();
        redraft(settlement, employee, lines, removed, actor);
        settlement = save(settlement, lines, removed, actor);
        return toResponse(settlement, employee, lines, false);
    }

    @Override
    public SettlementResponse updateLine(UUID id, UUID lineId, SettlementLineUpdateRequest request) {
        FnfSettlement settlement = requireDraft(id);
        if (request == null) {
            throw new SettlementValidationException("Request body must not be null", Map.of("request", "required"));
        }
        List<FnfSettlementLine> lines = linesOf(settlement);
        FnfSettlementLine line = lines.stream()
                .filter(candidate -> candidate.getId().equals(lineId))
                .findFirst()
                .orElseThrow(() -> new SettlementNotFoundException("Settlement line not found: " + lineId));

        Map<String, String> errors = new LinkedHashMap<>();
        boolean included = request.included() == null ? line.isIncluded() : request.included();
        BigDecimal amount = line.getAmount();
        if (request.amount() != null) {
            String amountError = amountError(request.amount(), false);
            if (amountError != null) {
                errors.put("amount", amountError);
            } else {
                amount = scale(request.amount());
            }
        }
        boolean amountChanged = amount.compareTo(line.getDraftedAmount()) != 0;
        boolean changed = !included || amountChanged;
        String reason = clean(request.reason());
        if (changed && reason == null) {
            errors.put(
                    "reason",
                    "give a reason when a line is switched off or its amount differs from the drafted amount");
        } else if (reason != null && reason.length() > MAX_REASON_LENGTH) {
            errors.put("reason", "must be at most " + MAX_REASON_LENGTH + " characters");
        }
        if (!errors.isEmpty()) {
            throw new SettlementValidationException("Invalid settlement line", errors);
        }

        String actor = SettlementActor.current();
        line.setIncluded(included);
        line.setAmount(amount);
        line.setAmountChanged(amountChanged);
        line.setTaxExemptAmount(exemptFor(line, amount));
        if (changed) {
            line.setChangeReason(reason);
            line.setChangedBy(actor);
            line.setChangedAt(Instant.now());
        } else if (line.getOrigin() == SettlementLineOrigin.SYSTEM) {
            // Back on and back at the drafted amount: nothing of HR's is left on the line.
            line.setChangeReason(null);
            line.setChangedBy(null);
            line.setChangedAt(null);
        } else if (reason != null) {
            // A line HR added keeps the reason it was added with unless a new one is given.
            line.setChangeReason(reason);
            line.setChangedBy(actor);
            line.setChangedAt(Instant.now());
        }
        line.setUpdatedBy(actor);

        List<FnfSettlementLine> removed = new ArrayList<>();
        applyTaxAndTotals(settlement, lines, removed, actor);
        settlement = save(settlement, lines, removed, actor);
        return toResponse(settlement, employeeOf(settlement), lines, false);
    }

    @Override
    public SettlementResponse addLine(UUID id, SettlementLineAddRequest request) {
        FnfSettlement settlement = requireDraft(id);
        if (request == null) {
            throw new SettlementValidationException("Request body must not be null", Map.of("request", "required"));
        }
        Map<String, String> errors = new LinkedHashMap<>();
        if (request.code() == null || !request.code().isManual()) {
            errors.put("code", "must be OTHER_EARNING or DEDUCTION_RECOVERY");
        }
        String label = clean(request.label());
        if (label == null) {
            errors.put("label", "must not be blank");
        } else if (label.length() > MAX_LABEL_LENGTH) {
            errors.put("label", "must be at most " + MAX_LABEL_LENGTH + " characters");
        }
        String amountError = request.amount() == null ? "must not be null" : amountError(request.amount(), true);
        if (amountError != null) {
            errors.put("amount", amountError);
        }
        if (request.code() == SettlementLineCode.DEDUCTION_RECOVERY && request.deductionType() == null) {
            errors.put(
                    "deductionType",
                    "must be ADVANCE_RECOVERY, LOAN_RECOVERY, ASSET_RECOVERY, DAMAGE, EXCESS_PAYMENT or OTHER");
        }
        String reason = clean(request.reason());
        if (reason == null) {
            errors.put("reason", "must not be blank");
        } else if (reason.length() > MAX_REASON_LENGTH) {
            errors.put("reason", "must be at most " + MAX_REASON_LENGTH + " characters");
        }
        if (!errors.isEmpty()) {
            throw new SettlementValidationException("Invalid settlement line", errors);
        }

        String actor = SettlementActor.current();
        boolean earning = request.code() == SettlementLineCode.OTHER_EARNING;
        FnfSettlementLine line = new FnfSettlementLine(
                settlement.getTenantId(),
                settlement.getId(),
                request.code(),
                earning ? SettlementLineKind.EARNING : SettlementLineKind.DEDUCTION,
                SettlementLineOrigin.MANUAL,
                actor);
        line.setLabel(label);
        line.setDeductionType(earning ? null : request.deductionType());
        line.setDraftedAmount(scale(request.amount()));
        line.setAmount(scale(request.amount()));
        line.setTaxExemptAmount(zero());
        line.setTaxable(earning && !Boolean.FALSE.equals(request.taxable()));
        line.setChangeReason(reason);
        line.setChangedBy(actor);
        line.setChangedAt(Instant.now());

        List<FnfSettlementLine> lines = linesOf(settlement);
        lines.add(line);
        List<FnfSettlementLine> removed = new ArrayList<>();
        applyTaxAndTotals(settlement, lines, removed, actor);
        settlement = save(settlement, lines, removed, actor);
        return toResponse(settlement, employeeOf(settlement), lines, false);
    }

    @Override
    public SettlementResponse deleteLine(UUID id, UUID lineId) {
        FnfSettlement settlement = requireDraft(id);
        List<FnfSettlementLine> lines = linesOf(settlement);
        FnfSettlementLine line = lines.stream()
                .filter(candidate -> candidate.getId().equals(lineId))
                .findFirst()
                .orElseThrow(() -> new SettlementNotFoundException("Settlement line not found: " + lineId));
        if (line.getOrigin() != SettlementLineOrigin.MANUAL) {
            throw new SettlementConflictException(
                    "Only a line added by hand can be deleted. Switch a drafted line off instead.");
        }
        String actor = SettlementActor.current();
        lines.remove(line);
        List<FnfSettlementLine> removed = new ArrayList<>();
        removed.add(line);
        applyTaxAndTotals(settlement, lines, removed, actor);
        settlement = save(settlement, lines, removed, actor);
        return toResponse(settlement, employeeOf(settlement), lines, false);
    }

    // ── status changes

    @Override
    @Transactional
    public SettlementResponse cancel(UUID id, SettlementCancelRequest request) {
        FnfSettlement settlement = require(id);
        switch (settlement.getStatus()) {
            case APPROVED ->
                throw new SettlementConflictException(
                        "This settlement is approved. Cancel its pay run first; the settlement then returns to draft.");
            case PAID -> throw new SettlementConflictException("A paid settlement cannot be cancelled");
            case CANCELLED -> throw new SettlementConflictException("This settlement is already cancelled");
            case DRAFT -> {
                // falls through to the cancel below
            }
        }
        String reason = request == null ? null : clean(request.reason());
        if (reason == null) {
            throw new SettlementValidationException(
                    "Invalid cancel request", Map.of("reason", "give the reason for cancelling"));
        }
        if (reason.length() > MAX_REASON_LENGTH) {
            throw new SettlementValidationException(
                    "Invalid cancel request", Map.of("reason", "must be at most " + MAX_REASON_LENGTH + " characters"));
        }
        String actor = SettlementActor.current();
        settlement.setStatus(SettlementStatus.CANCELLED);
        settlement.setCancelledBy(actor);
        settlement.setCancelledAt(Instant.now());
        settlement.setCancelReason(reason);
        settlement.setUpdatedBy(actor);
        if (settlement.isSalaryHeld() && settlement.getLastWorkingDay() != null) {
            // The held salary goes back to a monthly run that is still a draft. A run already locked
            // without the employee pays nobody for that month: the settlement says so, on every screen.
            YearMonth month = YearMonth.from(settlement.getLastWorkingDay());
            if (payRunService.releaseSalaryHold(settlement.getEmployeeId(), month) == SalaryHoldRelease.LEFT_OUT) {
                settlement.setUnpaidSalaryMonth(month.toString());
            }
        }
        settlement = settlements.saveAndFlush(settlement);
        log.info(
                "Settlement cancelled: tenant {}, employee {}, settlement {}, unpaid salary month {}, actor {}",
                settlement.getTenantId(),
                settlement.getEmployeeId(),
                settlement.getId(),
                settlement.getUnpaidSalaryMonth(),
                actor);
        return toResponse(settlement, employeeOf(settlement), linesOf(settlement), false);
    }

    /**
     * Not {@code @Transactional}: the tax is worked out again first, with no transaction open, and a
     * changed figure is saved in a transaction of its own - so it stays saved although the request is
     * refused. Only then does the approval run, as one transaction.
     */
    @Override
    public SettlementResponse approve(UUID id) {
        refreshLeaveBeforeApproval(id);
        refreshTaxBeforeApproval(id);
        return inWrite(() -> approveInTransaction(id));
    }

    /**
     * The leave that is paid must still be there (W-90 section 3): leave taken, or a balance corrected,
     * since the settlement was last worked out would otherwise be paid and not come off the balance.
     * Read as the drafter reads it. When any leave type now holds fewer days than the line was drafted
     * with, the lines are drafted again and saved - HR's own choices stay, as in "Recalculate" - and the
     * approval is refused, the same way as for a changed tax figure.
     */
    private void refreshLeaveBeforeApproval(UUID id) {
        FnfSettlement settlement = requireDraftForApproval(id);
        List<FnfSettlementLine> lines = linesOf(settlement);
        FnfSettlementLine leave = lines.stream()
                .filter(line -> line.getCode() == SettlementLineCode.LEAVE_ENCASHMENT)
                .findFirst()
                .orElse(null);
        if (leave == null || !leave.isIncluded() || leave.getAmount().signum() <= 0) {
            return;
        }
        Map<UUID, BigDecimal> drafted = draftedLeaveDays(leave.getWorkings());
        if (drafted.isEmpty()) {
            return;
        }
        EmployeeResponse employee;
        SettlementDrafter.Draft fresh;
        try {
            employee = employeeService.get(settlement.getEmployeeId());
            fresh = draft(settlement, employee);
        } catch (SettlementValidationException | EmployeeService.NotFoundException e) {
            // Not a reason of its own to refuse: the approval says what is missing when it needs it.
            log.warn(
                    "Leave balance not checked before approval of settlement {}: {}",
                    settlement.getId(),
                    e.getMessage());
            return;
        }
        if (fresh == null) {
            return;
        }
        Map<UUID, BigDecimal> now = fresh.lines().stream()
                .filter(line -> line.code() == SettlementLineCode.LEAVE_ENCASHMENT)
                .findFirst()
                .map(line -> draftedLeaveDays(line.workings()))
                .orElse(Map.of());
        boolean lower = drafted.entrySet().stream()
                .anyMatch(
                        type -> now.getOrDefault(type.getKey(), BigDecimal.ZERO).compareTo(type.getValue()) < 0);
        if (!lower) {
            return;
        }
        String actor = SettlementActor.current();
        List<FnfSettlementLine> removed = new ArrayList<>();
        applyDraft(settlement, lines, removed, fresh, actor);
        applyTaxAndTotals(settlement, lines, removed, actor);
        save(settlement, lines, removed, actor);
        log.info(
                "Settlement not approved, leave balance fell from {} to {}: tenant {}, employee {}, settlement {},"
                        + " actor {}",
                drafted,
                now,
                settlement.getTenantId(),
                settlement.getEmployeeId(),
                settlement.getId(),
                actor);
        throw new SettlementConflictException(LEAVE_CHANGED);
    }

    /** The days a leave encashment line was drafted with, per leave type id; a row with no id or days is left out. */
    static Map<UUID, BigDecimal> draftedLeaveDays(String workings) {
        Map<UUID, BigDecimal> days = new LinkedHashMap<>();
        Object types = SettlementJson.readMap(workings).get(SettlementDrafter.WORKINGS_LEAVE_TYPES);
        if (!(types instanceof List<?> rows)) {
            return days;
        }
        for (Object row : rows) {
            if (!(row instanceof Map<?, ?> type)) {
                continue;
            }
            Object id = type.get(SettlementDrafter.WORKINGS_LEAVE_TYPE_ID);
            Object typeDays = type.get(SettlementDrafter.WORKINGS_DAYS);
            if (id == null || !(typeDays instanceof Number number)) {
                continue;
            }
            try {
                days.merge(UUID.fromString(id.toString()), new BigDecimal(number.toString()), BigDecimal::add);
            } catch (IllegalArgumentException e) {
                // An id that is not a UUID: nothing to compare.
            }
        }
        return days;
    }

    /**
     * The final tax on today's data (W-90 §6): a pay run paid, a declaration verified or a salary
     * changed since the settlement was last worked out moves it. When the drafted tax amount or the tax
     * note is no longer what is saved, the fresh figures are saved - an amount HR set stays, as in
     * "Recalculate" - and the approval is refused, so nobody approves a figure they have not seen.
     */
    private void refreshTaxBeforeApproval(UUID id) {
        FnfSettlement settlement = requireDraftForApproval(id);
        List<FnfSettlementLine> lines = linesOf(settlement);
        BigDecimal draftedBefore = draftedTaxOf(lines);
        String noteBefore = settlement.getTaxNote();
        String actor = SettlementActor.current();

        List<FnfSettlementLine> removed = new ArrayList<>();
        applyTaxAndTotals(settlement, lines, removed, actor);
        BigDecimal draftedNow = draftedTaxOf(lines);
        boolean amountMoved = (draftedBefore == null) != (draftedNow == null)
                || (draftedBefore != null && draftedBefore.compareTo(draftedNow) != 0);
        if (!amountMoved && Objects.equals(noteBefore, settlement.getTaxNote())) {
            return;
        }
        save(settlement, lines, removed, actor);
        log.info(
                "Settlement not approved, final tax moved from {} to {}: tenant {}, employee {}, settlement {}, actor"
                        + " {}",
                draftedBefore,
                draftedNow,
                settlement.getTenantId(),
                settlement.getEmployeeId(),
                settlement.getId(),
                actor);
        throw new SettlementConflictException(TAX_CHANGED);
    }

    /** The drafted amount of the tax line; null when the settlement has none. */
    private static BigDecimal draftedTaxOf(List<FnfSettlementLine> lines) {
        return lines.stream()
                .filter(line -> line.getCode() == SettlementLineCode.FINAL_TDS)
                .map(FnfSettlementLine::getDraftedAmount)
                .findFirst()
                .orElse(null);
    }

    private FnfSettlement requireDraftForApproval(UUID id) {
        FnfSettlement settlement = require(id);
        if (settlement.getStatus() != SettlementStatus.DRAFT) {
            throw new SettlementConflictException("Only a draft settlement can be approved; this one is "
                    + settlement.getStatus().name().toLowerCase(Locale.ROOT));
        }
        return settlement;
    }

    private SettlementResponse approveInTransaction(UUID id) {
        FnfSettlement settlement = requireDraftForApproval(id);
        List<FnfSettlementLine> lines = linesOf(settlement);
        List<FnfSettlementLine> payable = lines.stream()
                .filter(line -> line.isIncluded() && line.getAmount().signum() > 0)
                .toList();
        if (payable.isEmpty() && !settlement.isSalaryHeld()) {
            throw new SettlementConflictException(
                    "Nothing to pay or recover: every line is switched off or zero, and the last salary is not held");
        }
        Map<UUID, EmployeeResponse> found =
                employeeService.findByIdInIncludingDeleted(List.of(settlement.getEmployeeId()));
        SettlementResponse.Employee employee =
                employeeSummary(settlement.getEmployeeId(), found.get(settlement.getEmployeeId()));
        String actor = SettlementActor.current();

        // (a) the gratuity record, when gratuity is paid
        boolean paysGratuity = payable.stream().anyMatch(line -> line.getCode() == SettlementLineCode.GRATUITY);
        if (paysGratuity) {
            linkGratuityRecord(settlement);
        }

        // (b) the pay run that pays the settlement
        PayRunResponse run = createPayRun(settlement, employee);

        // (c) every included line, in full, on the run
        List<PayRunSettlementInput> inputs = inputsOf(run.id(), payable);
        if (!inputs.isEmpty()) {
            try {
                payRunService.addSettlementInputs(run.id(), inputs);
            } catch (IllegalStateException | IllegalArgumentException e) {
                throw new SettlementConflictException(
                        "The settlement lines could not be put on the pay run: " + e.getMessage());
            }
        }

        settlement.setStatus(SettlementStatus.APPROVED);
        settlement.setApprovedBy(actor);
        settlement.setApprovedAt(Instant.now());
        // The final tax was worked out net of the TDS the monthly run of the exit month had deducted by
        // now. That run keeps this amount when it is computed again, and spreads nothing more.
        settlement.setExitMonthRunTds(scale(payRunService.regularRunTds(
                settlement.getEmployeeId(), YearMonth.from(settlement.getLastWorkingDay()))));
        settlement.setPayrunId(run.id());
        settlement.setUpdatedBy(actor);
        settlement = settlements.saveAndFlush(settlement);
        log.info(
                "Settlement approved: tenant {}, employee {}, settlement {}, pay run {}, {} inputs, actor {}",
                settlement.getTenantId(),
                settlement.getEmployeeId(),
                settlement.getId(),
                run.id(),
                inputs.size(),
                actor);
        return toResponse(settlement, employeeOf(settlement), lines, false);
    }

    @Override
    @Transactional
    public void payRunStatusChanged(PayRunStatusChangedEvent event) {
        Objects.requireNonNull(event, "event must not be null");
        if (event.type() != PayRunType.FINAL_SETTLEMENT) {
            return;
        }
        FnfSettlement settlement = settlements
                .findFirstByTenantIdAndPayrunId(event.tenantId(), event.payRunId())
                .orElse(null);
        if (settlement == null || settlement.getStatus() != SettlementStatus.APPROVED) {
            return;
        }
        String actor = SettlementActor.current();
        if (event.to() == PayRunStatus.PAID) {
            settlement.setStatus(SettlementStatus.PAID);
            settlement.setPaidAt(Instant.now());
            if (settlement.getGratuitySettlementId() != null) {
                GratuitySettlementStatus gratuity = gratuityService
                        .getSettlement(settlement.getGratuitySettlementId())
                        .status();
                // Checked first: a throw here would fail the payment of the run.
                if (gratuity == GratuitySettlementStatus.DRAFT || gratuity == GratuitySettlementStatus.APPROVED) {
                    // The amount of the gratuity line as HR left it, not the calculated one.
                    gratuityService.markPaid(settlement.getGratuitySettlementId(), gratuityPaid(settlement));
                } else if (gratuity != GratuitySettlementStatus.PAID) {
                    log.warn(
                            "Settlement {} is paid but its gratuity record {} is {}; left as it is",
                            settlement.getId(),
                            settlement.getGratuitySettlementId(),
                            gratuity);
                }
            }
            reduceLeaveBalance(settlement);
        } else if (event.to() == PayRunStatus.CANCELLED) {
            settlement.setStatus(SettlementStatus.DRAFT);
            settlement.setPayrunId(null);
            settlement.setApprovedBy(null);
            settlement.setApprovedAt(null);
            settlement.setExitMonthRunTds(null);
            if (settlement.getGratuitySettlementId() != null) {
                if (settlement.isGratuityRecordCreated()) {
                    GratuitySettlementStatus gratuity = gratuityService
                            .getSettlement(settlement.getGratuitySettlementId())
                            .status();
                    if (gratuity == GratuitySettlementStatus.DRAFT || gratuity == GratuitySettlementStatus.APPROVED) {
                        gratuityService.cancelForSettlement(settlement.getGratuitySettlementId());
                    }
                }
                settlement.setGratuitySettlementId(null);
                settlement.setGratuityRecordCreated(false);
            }
        } else {
            return;
        }
        settlement.setUpdatedBy(actor);
        settlements.saveAndFlush(settlement);
        log.info(
                "Settlement {} is {} after its pay run {} became {}: tenant {}",
                settlement.getId(),
                settlement.getStatus(),
                event.payRunId(),
                event.to(),
                event.tenantId());
    }

    /** The gratuity this settlement pays: its gratuity line when switched on, else null. */
    private BigDecimal gratuityPaid(FnfSettlement settlement) {
        return lineRepository
                .findByTenantIdAndSettlementIdOrderBySortOrderAscCreatedAtAscIdAsc(
                        settlement.getTenantId(), settlement.getId())
                .stream()
                .filter(line -> line.getCode() == SettlementLineCode.GRATUITY && line.isIncluded())
                .map(FnfSettlementLine::getAmount)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    }

    // ── payment: the encashed leave comes off the balance

    static final String ENCASHMENT_REF_PREFIX = "fnf:";

    /**
     * The days paid for each encashed leave type, off its balance (W-90 §3), under the reference
     * {@code fnf:<settlement id>}: a repeat writes nothing. The line off, or at zero, takes nothing. An
     * amount HR lowered takes the same share of the days, rounded down to two decimals; the drafted
     * amount or more takes the drafted days. Core caps the days at the balance. Nothing here throws for a
     * line it cannot read: a throw would fail the payment of the run.
     */
    private void reduceLeaveBalance(FnfSettlement settlement) {
        if (leaveConsumptionService == null || settlement.getLastWorkingDay() == null) {
            return;
        }
        FnfSettlementLine line = lineRepository
                .findByTenantIdAndSettlementIdOrderBySortOrderAscCreatedAtAscIdAsc(
                        settlement.getTenantId(), settlement.getId())
                .stream()
                .filter(candidate -> candidate.getCode() == SettlementLineCode.LEAVE_ENCASHMENT)
                .findFirst()
                .orElse(null);
        if (line == null) {
            return;
        }
        String sourceRef = ENCASHMENT_REF_PREFIX + settlement.getId();
        for (Map.Entry<UUID, BigDecimal> type : encashedDays(line).entrySet()) {
            if (type.getValue().signum() <= 0) {
                continue;
            }
            LeaveEncashmentResult result = leaveConsumptionService.recordEncashment(
                    settlement.getTenantId(),
                    settlement.getEmployeeId(),
                    type.getKey(),
                    type.getValue(),
                    settlement.getLastWorkingDay(),
                    sourceRef);
            log.info(
                    "Settlement {} paid: {} of {} encashed days taken off leave type {} of employee {}",
                    settlement.getId(),
                    result == null ? null : result.consumedDays(),
                    type.getValue(),
                    type.getKey(),
                    settlement.getEmployeeId());
        }
    }

    /**
     * The days paid per leave type id, from the workings of the leave encashment line. Empty when the
     * line is off or at zero. A type whose workings carry no id (a settlement drafted before the id was
     * stored) is skipped with a log line.
     */
    static Map<UUID, BigDecimal> encashedDays(FnfSettlementLine line) {
        Map<UUID, BigDecimal> days = new LinkedHashMap<>();
        if (!line.isIncluded() || line.getAmount() == null || line.getAmount().signum() <= 0) {
            return days;
        }
        BigDecimal drafted = line.getDraftedAmount();
        boolean lowered =
                drafted != null && drafted.signum() > 0 && line.getAmount().compareTo(drafted) < 0;
        Object types = SettlementJson.readMap(line.getWorkings()).get(SettlementDrafter.WORKINGS_LEAVE_TYPES);
        if (!(types instanceof List<?> rows)) {
            return days;
        }
        for (Object row : rows) {
            if (!(row instanceof Map<?, ?> type)) {
                continue;
            }
            Object id = type.get(SettlementDrafter.WORKINGS_LEAVE_TYPE_ID);
            Object drafteDays = type.get(SettlementDrafter.WORKINGS_DAYS);
            UUID leaveTypeId;
            BigDecimal typeDays;
            try {
                leaveTypeId = id == null ? null : UUID.fromString(id.toString());
                typeDays = drafteDays instanceof Number number ? new BigDecimal(number.toString()) : null;
            } catch (IllegalArgumentException e) {
                leaveTypeId = null;
                typeDays = null;
            }
            if (leaveTypeId == null || typeDays == null) {
                log.warn(
                        "Settlement {}: a leave type of the encashment line has no id or days in its workings;"
                                + " its balance is not reduced",
                        line.getSettlementId());
                continue;
            }
            BigDecimal paid = lowered
                    ? typeDays.multiply(line.getAmount()).divide(drafted, 2, RoundingMode.DOWN)
                    : typeDays.setScale(2, RoundingMode.DOWN);
            days.merge(leaveTypeId, paid, BigDecimal::add);
        }
        return days;
    }

    // ── approval, in parts

    private void linkGratuityRecord(FnfSettlement settlement) {
        GratuitySettlementResponse live = gratuityService.listForEmployee(settlement.getEmployeeId()).stream()
                .filter(record -> record.status() != GratuitySettlementStatus.CANCELLED)
                .findFirst()
                .orElse(null);
        if (live != null) {
            settlement.setGratuitySettlementId(live.id());
            settlement.setGratuityRecordCreated(false);
            return;
        }
        try {
            GratuitySettlementResponse created = gratuityService.createSettlement(new GratuitySettlementCreateRequest(
                    settlement.getEmployeeId(),
                    settlement.getLastWorkingDay(),
                    settlement.getReason().toGratuityReason()));
            settlement.setGratuitySettlementId(created.id());
            settlement.setGratuityRecordCreated(true);
        } catch (GratuityValidationException | GratuityConflictException e) {
            throw new SettlementConflictException("The gratuity record could not be made: " + e.getMessage()
                    + ". Recalculate the settlement, or switch the gratuity line off.");
        }
    }

    private PayRunResponse createPayRun(FnfSettlement settlement, SettlementResponse.Employee employee) {
        String month = YearMonth.from(settlement.getLastWorkingDay()).format(MONTH_NAME);
        if (settlement.isSalaryHeld()) {
            refuseHoldWhenMonthIsPaid(settlement.getEmployeeId(), settlement.getLastWorkingDay());
        }
        String notes = Stream.of("Full and final settlement:", employee.number(), employee.name())
                .filter(part -> part != null && !part.isBlank())
                .collect(Collectors.joining(" "));
        PayRunResponse run;
        try {
            run = payRunService.createFinalSettlement(
                    settlement.getEmployeeId(),
                    settlement.getLastWorkingDay(),
                    settlement.isSalaryHeld(),
                    null,
                    notes.length() <= 500 ? notes : notes.substring(0, 500));
        } catch (EmployeeNotInRunException e) {
            throw new SettlementConflictException(
                    "The pay run could not be created: the employee record is deleted, or the last working day is"
                            + " before the joining date");
        } catch (NoPayScheduleException e) {
            throw new SettlementConflictException(
                    "The company has no pay schedule. Set it up before approving a settlement.");
        } catch (IllegalStateException e) {
            throw new SettlementConflictException("Another final settlement pay run for " + month
                    + " already carries the salary of this employee. Cancel that pay run first.");
        } catch (IllegalArgumentException e) {
            throw new SettlementConflictException("The pay run could not be created: " + e.getMessage());
        }
        if (run.includedCount() == 0) {
            SkipReason skipped =
                    payRunService
                            .employees(run.id(), InclusionStatus.SKIPPED, PageRequest.of(0, 1))
                            .getContent()
                            .stream()
                            .map(EmployeePayRunResponse::skipReason)
                            .filter(Objects::nonNull)
                            .findFirst()
                            .orElse(null);
            String why = skipped == SkipReason.NO_BANK_DETAILS
                    ? "the employee has no bank or payment details. Add them first."
                    : skipped == SkipReason.NO_SALARY
                            ? "the employee has no salary in force on the last working day, so the last salary cannot"
                                    + " be paid."
                            : "the employee cannot be included in a pay run"
                                    + (skipped == null ? "." : " (" + skipped + ").");
            // Thrown so the pay run made above rolls back with everything else.
            throw new SettlementConflictException("The settlement cannot be paid: " + why);
        }
        return run;
    }

    /**
     * Every included line above zero, in full. The tax-free part of leave encashment and gratuity goes
     * as an exempt payout and the rest as a taxable one. The reference names the run, so a settlement
     * approved again after its run was cancelled never meets its old references.
     */
    private static List<PayRunSettlementInput> inputsOf(UUID runId, List<FnfSettlementLine> payable) {
        String prefix = "fnf:" + runId + ":";
        List<PayRunSettlementInput> inputs = new ArrayList<>();
        Map<SettlementLineCode, Integer> seen = new EnumMap<>(SettlementLineCode.class);
        for (FnfSettlementLine line : payable.stream().sorted(STATEMENT_ORDER).toList()) {
            int index = seen.merge(line.getCode(), 1, Integer::sum);
            String code = line.getCode().shortCode();
            BigDecimal amount = line.getAmount();
            switch (line.getCode()) {
                case LEAVE_ENCASHMENT, GRATUITY -> {
                    BigDecimal exempt = line.getTaxExemptAmount().min(amount).max(BigDecimal.ZERO);
                    BigDecimal rest = amount.subtract(exempt);
                    if (exempt.signum() > 0) {
                        inputs.add(new PayRunSettlementInput(
                                PayInputKind.EXEMPT_PAYOUT,
                                exempt,
                                prefix + code + "-X",
                                line.getLabel() + TAX_FREE_SUFFIX));
                    }
                    if (rest.signum() > 0) {
                        inputs.add(new PayRunSettlementInput(
                                PayInputKind.ONE_TIME_PAYOUT, rest, prefix + code + "-T", line.getLabel()));
                    }
                }
                case NOTICE_PAY ->
                    inputs.add(new PayRunSettlementInput(
                            PayInputKind.ONE_TIME_PAYOUT, amount, prefix + code, line.getLabel()));
                case OTHER_EARNING ->
                    inputs.add(new PayRunSettlementInput(
                            line.isTaxable() ? PayInputKind.ONE_TIME_PAYOUT : PayInputKind.EXEMPT_PAYOUT,
                            amount,
                            prefix + code + "-" + index,
                            line.getLabel()));
                case NOTICE_RECOVERY ->
                    inputs.add(new PayRunSettlementInput(
                            PayInputKind.AD_HOC_DEDUCTION, amount, prefix + code, line.getLabel()));
                case DEDUCTION_RECOVERY ->
                    inputs.add(new PayRunSettlementInput(
                            PayInputKind.AD_HOC_DEDUCTION, amount, prefix + code + "-" + index, line.getLabel()));
                case FINAL_TDS ->
                    inputs.add(new PayRunSettlementInput(
                            PayInputKind.TAX_DEDUCTION, amount, prefix + code, line.getLabel()));
            }
        }
        return inputs;
    }

    // ── drafting, tax and totals

    private SettlementDrafter.Draft draft(FnfSettlement settlement, EmployeeResponse employee) {
        return drafter.draft(new SettlementDrafter.Request(
                settlement.getTenantId(),
                employee,
                settlement.getLastWorkingDay(),
                settlement.getNoticeGivenOn(),
                settlement.getReason(),
                settlement.getRequiredNoticeDays()));
    }

    private void redraft(
            FnfSettlement settlement,
            EmployeeResponse employee,
            List<FnfSettlementLine> lines,
            List<FnfSettlementLine> removed,
            String actor) {
        applyDraft(settlement, lines, removed, draft(settlement, employee), actor);
        applyTaxAndTotals(settlement, lines, removed, actor);
    }

    /**
     * Puts a fresh draft onto the lines. A system line that was there before keeps its switch; when HR
     * changed its amount it keeps the amount and the reason too. Lines added by hand are not touched.
     */
    private void applyDraft(
            FnfSettlement settlement,
            List<FnfSettlementLine> lines,
            List<FnfSettlementLine> removed,
            SettlementDrafter.Draft draft,
            String actor) {
        Map<SettlementLineCode, SettlementDrafter.DraftLine> drafted = new EnumMap<>(SettlementLineCode.class);
        for (SettlementDrafter.DraftLine line : draft.lines()) {
            drafted.put(line.code(), line);
        }
        for (Iterator<FnfSettlementLine> it = lines.iterator(); it.hasNext(); ) {
            FnfSettlementLine line = it.next();
            if (line.getOrigin() != SettlementLineOrigin.SYSTEM || line.getCode() == SettlementLineCode.FINAL_TDS) {
                continue;
            }
            SettlementDrafter.DraftLine fresh = drafted.remove(line.getCode());
            if (fresh == null) {
                it.remove();
                removed.add(line);
                continue;
            }
            line.setLabel(fresh.label());
            line.setDraftedAmount(fresh.amount());
            line.setTaxable(fresh.taxable());
            line.setWorkings(fresh.workings());
            if (line.isAmountChanged()) {
                line.setTaxExemptAmount(fresh.taxExemptAmount().min(line.getAmount()));
            } else {
                line.setAmount(fresh.amount());
                line.setTaxExemptAmount(fresh.taxExemptAmount());
            }
            line.setUpdatedBy(actor);
        }
        for (SettlementDrafter.DraftLine fresh : drafted.values()) {
            FnfSettlementLine line = new FnfSettlementLine(
                    settlement.getTenantId(),
                    settlement.getId(),
                    fresh.code(),
                    fresh.kind(),
                    SettlementLineOrigin.SYSTEM,
                    actor);
            line.setLabel(fresh.label());
            line.setDraftedAmount(fresh.amount());
            line.setAmount(fresh.amount());
            line.setTaxExemptAmount(fresh.taxExemptAmount());
            line.setTaxable(fresh.taxable());
            line.setWorkings(fresh.workings());
            lines.add(line);
        }
        settlement.setDraftNotes(draft.notes().isEmpty() ? null : SettlementJson.write(draft.notes()));
    }

    /**
     * The final tax line, then the totals. The tax is worked out again from the included earnings; an
     * amount HR set, or a line HR switched off, stays as HR left it and only the drafted amount moves.
     */
    private void applyTaxAndTotals(
            FnfSettlement settlement, List<FnfSettlementLine> lines, List<FnfSettlementLine> removed, String actor) {
        BigDecimal taxableEarnings = lines.stream()
                .filter(line -> line.getCode() != SettlementLineCode.FINAL_TDS)
                .map(FnfSettlementLine::taxablePart)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        SettlementTaxCalculator.Result tax = taxCalculator.compute(
                settlement.getTenantId(), settlement.getEmployeeId(), settlement.getLastWorkingDay(), taxableEarnings);
        FnfSettlementLine tds = lines.stream()
                .filter(line -> line.getCode() == SettlementLineCode.FINAL_TDS)
                .findFirst()
                .orElse(null);
        settlement.setTaxNote(tax.note());
        if (!tax.applies()) {
            if (tds != null) {
                lines.remove(tds);
                removed.add(tds);
            }
        } else {
            if (tds == null) {
                // Always there when TDS applies, at zero when nothing is due, so HR can enter an amount.
                tds = new FnfSettlementLine(
                        settlement.getTenantId(),
                        settlement.getId(),
                        SettlementLineCode.FINAL_TDS,
                        SettlementLineKind.DEDUCTION,
                        SettlementLineOrigin.SYSTEM,
                        actor);
                tds.setLabel(SettlementDrafter.LABEL_TDS);
                tds.setTaxable(false);
                lines.add(tds);
            }
            tds.setDraftedAmount(scale(tax.amount()));
            tds.setWorkings(tax.workings().isEmpty() ? null : SettlementJson.write(tax.workings()));
            if (!tds.isAmountChanged()) {
                tds.setAmount(scale(tax.amount()));
            }
            tds.setUpdatedBy(actor);
        }

        BigDecimal earnings = zero();
        BigDecimal deductions = zero();
        for (FnfSettlementLine line : lines) {
            if (!line.isIncluded()) {
                continue;
            }
            if (line.getKind() == SettlementLineKind.EARNING) {
                earnings = earnings.add(line.getAmount());
            } else {
                deductions = deductions.add(line.getAmount());
            }
        }
        settlement.setTotalEarnings(earnings);
        settlement.setTotalDeductions(deductions);
        settlement.setNetPayable(earnings.subtract(deductions).max(zero()));
        settlement.setRecoverableFromEmployee(deductions.subtract(earnings).max(zero()));
    }

    /** The tax-free part that goes with an amount: for leave encashment and gratuity, the drafted part capped at the amount. */
    private static BigDecimal exemptFor(FnfSettlementLine line, BigDecimal amount) {
        if (line.getCode() != SettlementLineCode.LEAVE_ENCASHMENT && line.getCode() != SettlementLineCode.GRATUITY) {
            return zero();
        }
        Object drafted = SettlementJson.readMap(line.getWorkings()).get(SettlementDrafter.WORKINGS_TAX_EXEMPT);
        BigDecimal draftedExempt = drafted instanceof Number number ? new BigDecimal(number.toString()) : zero();
        return scale(draftedExempt.min(amount).max(BigDecimal.ZERO));
    }

    /**
     * One short transaction: the settlement first (a new one gets its id here), then its lines. The
     * settlement is always written, so its version moves and a stale copy is refused.
     */
    private FnfSettlement save(
            FnfSettlement settlement, List<FnfSettlementLine> lines, List<FnfSettlementLine> removed, String actor) {
        FnfSettlement result = inWrite(() -> {
            settlement.touch(actor);
            FnfSettlement saved = settlements.saveAndFlush(settlement);
            List<UUID> stored = removed.stream()
                    .map(FnfSettlementLine::getId)
                    .filter(Objects::nonNull)
                    .toList();
            if (!stored.isEmpty()) {
                lineRepository.deleteAllById(stored);
            }
            for (FnfSettlementLine line : lines) {
                if (line.getId() == null) {
                    line.attachTo(saved.getId());
                }
            }
            List<FnfSettlementLine> savedLines = lineRepository.saveAllAndFlush(lines);
            lines.clear();
            lines.addAll(savedLines);
            return saved;
        });
        lines.sort(STATEMENT_ORDER);
        return result;
    }

    private <T> T inRead(Supplier<T> work) {
        return readTransaction == null ? work.get() : readTransaction.execute(status -> work.get());
    }

    private <T> T inWrite(Supplier<T> work) {
        return writeTransaction == null ? work.get() : writeTransaction.execute(status -> work.get());
    }

    // ── validation

    /**
     * Checks the header of a settlement and returns the employee it is for.
     *
     * @throws SettlementValidationException for a missing or impossible field
     * @throws EmployeeService.NotFoundException when the employee is not in this tenant
     */
    private EmployeeResponse validate(SettlementRequest request, UUID employeeId) {
        if (request == null) {
            throw new SettlementValidationException("Request body must not be null", Map.of("request", "required"));
        }
        Map<String, String> errors = new LinkedHashMap<>();
        if (employeeId == null) {
            errors.put("employeeId", "must not be null");
        }
        if (request.lastWorkingDay() == null) {
            errors.put("lastWorkingDay", "must not be null");
        }
        if (request.reason() == null) {
            errors.put("reason", "must be RESIGNATION, RETIREMENT, TERMINATION, DEATH or DISABLEMENT");
        }
        if (request.requiredNoticeDays() != null
                && (request.requiredNoticeDays() < 0 || request.requiredNoticeDays() > MAX_NOTICE_DAYS)) {
            errors.put("requiredNoticeDays", "must be between 0 and " + MAX_NOTICE_DAYS);
        }
        if (!errors.isEmpty()) {
            throw new SettlementValidationException("Invalid settlement request", errors);
        }

        EmployeeResponse employee = employeeService.get(employeeId);
        LocalDate joined = employee.dateOfJoining();
        if (joined == null) {
            throw new SettlementValidationException(
                    "The employee has no joining date",
                    Map.of("employeeId", "set the date of joining of the employee before starting a settlement"));
        }
        if (request.lastWorkingDay().isBefore(joined)) {
            errors.put("lastWorkingDay", "must be on or after the joining date (" + joined + ")");
        }
        if (request.noticeGivenOn() != null) {
            if (request.noticeGivenOn().isAfter(request.lastWorkingDay())) {
                errors.put("noticeGivenOn", "must not be after the last working day");
            } else if (request.noticeGivenOn().isBefore(joined)) {
                errors.put("noticeGivenOn", "must be on or after the joining date (" + joined + ")");
            }
        }
        if (!errors.isEmpty()) {
            throw new SettlementValidationException("Invalid settlement request", errors);
        }
        return employee;
    }

    private static void applyHeader(FnfSettlement settlement, SettlementRequest request, boolean salaryHeld) {
        settlement.setLastWorkingDay(request.lastWorkingDay());
        settlement.setNoticeGivenOn(request.noticeGivenOn());
        settlement.setReason(request.reason());
        settlement.setRequiredNoticeDays(request.requiredNoticeDays());
        settlement.setSalaryHeld(salaryHeld);
    }

    private void refuseHoldWhenMonthIsPaid(UUID employeeId, LocalDate lastWorkingDay) {
        YearMonth month = YearMonth.from(lastWorkingDay);
        if (payRunService.regularRunCoversEmployee(employeeId, month)) {
            throw new SettlementConflictException("The monthly run for " + month.format(MONTH_NAME)
                    + " has already included this employee, so the last salary cannot be held.");
        }
    }

    private static String amountError(BigDecimal amount, boolean aboveZero) {
        if (amount.signum() < 0 || (aboveZero && amount.signum() == 0)) {
            return aboveZero ? "must be above zero" : "must not be negative";
        }
        if (amount.stripTrailingZeros().scale() > 2) {
            return "must have at most 2 decimal places";
        }
        if (amount.compareTo(MAX_AMOUNT) > 0) {
            return "is too large";
        }
        return null;
    }

    private static SettlementConflictException alreadyExists() {
        return new SettlementConflictException(
                "A settlement already exists for this employee. Cancel it before starting a new one.");
    }

    // ── lookups and the response

    private FnfSettlement require(UUID id) {
        UUID tenantId = TenantContext.require();
        return inRead(() -> settlements.findByIdAndTenantId(id, tenantId))
                .orElseThrow(() -> new SettlementNotFoundException("Settlement not found: " + id));
    }

    private FnfSettlement requireDraft(UUID id) {
        FnfSettlement settlement = require(id);
        if (settlement.getStatus() != SettlementStatus.DRAFT) {
            throw new SettlementConflictException("Only a draft settlement can be changed; this one is "
                    + settlement.getStatus().name().toLowerCase(Locale.ROOT));
        }
        return settlement;
    }

    private List<FnfSettlementLine> linesOf(FnfSettlement settlement) {
        return inRead(
                () -> new ArrayList<>(lineRepository.findByTenantIdAndSettlementIdOrderBySortOrderAscCreatedAtAscIdAsc(
                        settlement.getTenantId(), settlement.getId())));
    }

    private EmployeeResponse employeeOf(FnfSettlement settlement) {
        return employeeService
                .findByIdInIncludingDeleted(List.of(settlement.getEmployeeId()))
                .get(settlement.getEmployeeId());
    }

    private static SettlementResponse.Employee employeeSummary(UUID employeeId, EmployeeResponse employee) {
        if (employee == null) {
            return new SettlementResponse.Employee(employeeId, null, null, null);
        }
        String name = Stream.of(employee.firstName(), employee.lastName())
                .filter(part -> part != null && !part.isBlank())
                .collect(Collectors.joining(" "));
        return new SettlementResponse.Employee(
                employee.id(),
                employee.employeeNumber(),
                name.isBlank() ? employee.employeeNumber() : name,
                employee.dateOfJoining());
    }

    private static SettlementResponse.Totals totalsOf(FnfSettlement settlement) {
        return new SettlementResponse.Totals(
                settlement.getTotalEarnings(),
                settlement.getTotalDeductions(),
                settlement.getNetPayable(),
                settlement.getRecoverableFromEmployee());
    }

    /**
     * @param own the statement of the leaver: no internal user names, and the pay run only once it is paid
     */
    private SettlementResponse toResponse(
            FnfSettlement settlement, EmployeeResponse employee, List<FnfSettlementLine> lines, boolean own) {
        Map<String, String> names = own ? Map.of() : actorNames(settlement, lines);
        List<SettlementResponse.Line> lineResponses = lines.stream()
                .sorted(STATEMENT_ORDER)
                .map(line -> new SettlementResponse.Line(
                        line.getId(),
                        line.getCode(),
                        line.getKind(),
                        line.getOrigin(),
                        line.getLabel(),
                        line.getDeductionType(),
                        line.getDraftedAmount(),
                        line.getAmount(),
                        line.getTaxExemptAmount(),
                        line.isTaxable(),
                        line.isIncluded(),
                        line.isAmountChanged(),
                        line.getChangeReason(),
                        own ? null : line.getChangedBy(),
                        line.getChangedAt(),
                        SettlementJson.read(line.getWorkings()),
                        nameOf(names, line.getChangedBy())))
                .toList();
        boolean showPayRun = !own || settlement.getStatus() == SettlementStatus.PAID;
        return new SettlementResponse(
                settlement.getId(),
                employeeSummary(settlement.getEmployeeId(), employee),
                settlement.getLastWorkingDay(),
                settlement.getNoticeGivenOn(),
                settlement.getReason(),
                settlement.getRequiredNoticeDays(),
                settlement.isSalaryHeld(),
                settlement.getStatus(),
                lineResponses,
                totalsOf(settlement),
                settlement.getTaxNote(),
                SettlementJson.readNotes(settlement.getDraftNotes()),
                showPayRun ? settlement.getPayrunId() : null,
                settlement.getGratuitySettlementId(),
                own ? null : settlement.getApprovedBy(),
                settlement.getApprovedAt(),
                settlement.getPaidAt(),
                own ? null : settlement.getCancelledBy(),
                settlement.getCancelledAt(),
                settlement.getCancelReason(),
                settlement.getCreatedAt(),
                own ? null : settlement.getCreatedBy(),
                exitMonthSalaryOf(settlement, own),
                companyReader == null ? null : companyReader.company(settlement.getTenantId()),
                nameOf(names, settlement.getApprovedBy()),
                nameOf(names, settlement.getCancelledBy()),
                nameOf(names, settlement.getCreatedBy()),
                // HR's to act on; the leaver's own statement is never a cancelled settlement.
                own ? null : settlement.getUnpaidSalaryMonth());
    }

    /** Everyone the settlement and its lines name, in one {@code core.user_account} read (D-79). */
    private Map<String, String> actorNames(FnfSettlement settlement, List<FnfSettlementLine> lines) {
        if (actorNameService == null) {
            return Map.of();
        }
        Set<String> actors = new LinkedHashSet<>();
        Stream.concat(
                        Stream.of(settlement.getApprovedBy(), settlement.getCancelledBy(), settlement.getCreatedBy()),
                        lines.stream().map(FnfSettlementLine::getChangedBy))
                .filter(Objects::nonNull)
                .forEach(actors::add);
        Map<String, String> names = actors.isEmpty() ? Map.of() : actorNameService.displayNames(actors);
        return names != null ? names : Map.of();
    }

    private static String nameOf(Map<String, String> names, String actor) {
        return actor == null ? null : names.get(actor);
    }

    /**
     * The monthly run that pays the exit month, when the last salary is not held (W-90 §3): shown beside
     * the settlement, never part of it. The leaver sees it only once that run is paid, as they see their
     * payslip. Read in the bound tenant by the pay run service.
     */
    private SettlementResponse.ExitMonthSalary exitMonthSalaryOf(FnfSettlement settlement, boolean own) {
        if (settlement.isSalaryHeld() || settlement.getLastWorkingDay() == null) {
            return null;
        }
        return payRunService
                .regularRunPay(settlement.getEmployeeId(), YearMonth.from(settlement.getLastWorkingDay()))
                .filter(run -> !own || run.status() == PayRunStatus.PAID)
                .map(run -> new SettlementResponse.ExitMonthSalary(
                        run.period(), run.payRunId(), run.status(), run.netPay()))
                .orElse(null);
    }

    private static String clean(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static BigDecimal scale(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal zero() {
        return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    }
}
