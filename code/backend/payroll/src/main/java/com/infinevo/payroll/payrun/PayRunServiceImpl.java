package com.infinevo.payroll.payrun;

import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.core.job.JobState;
import com.infinevo.core.job.dto.JobStatusResponseDTO;
import com.infinevo.core.job.service.JobService;
import com.infinevo.core.notification.NotificationEvent;
import com.infinevo.core.notification.NotificationService;
import com.infinevo.core.payinput.PayInputCommand;
import com.infinevo.core.payinput.PayInputKind;
import com.infinevo.core.payinput.PayInputLockStage;
import com.infinevo.core.payinput.PayInputResponse;
import com.infinevo.core.payinput.PayInputService;
import com.infinevo.payroll.payslip.PayslipLinkService;
import com.infinevo.payroll.priorpayroll.PriorPayrollExistsException;
import com.infinevo.payroll.priorpayroll.PriorPayrollService;
import com.infinevo.payroll.schedule.PayPeriodResponse;
import com.infinevo.payroll.schedule.PayPeriodService;
import com.infinevo.payroll.scheduled.ScheduledEarningService;
import com.infinevo.shared.money.Money;
import com.infinevo.shared.queue.QueueMessage;
import com.infinevo.shared.queue.QueueProducer;
import com.infinevo.shared.tenant.TenantContext;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.hibernate.exception.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * W-29.1. {@link #create} is not {@code @Transactional}: it gathers the period, the employees and the
 * inclusion decisions through their own services — each in its own transaction, so a "no salary"
 * throw from {@code versionInForce} cannot mark this one rollback-only — and then writes the run and
 * its rows in one transaction of its own. The unique index {@code uk_payrun_tenant_period} decides a
 * race between two creates; the {@code exists} read before it only saves the work of a certain loser.
 *
 * <p>{@link #compute} does not compute (W-29.4 §3): it starts an attempt under the run's row lock — the
 * guard against two officers pressing compute at once — creates the job, and sends the message to the
 * {@code payrun} queue after the transaction commits, so the worker never reads a run still
 * {@code LOCKED}. The worker's {@code PayrunQueueListener} runs {@link PayRunComputationService}.
 */
@Service
public class PayRunServiceImpl implements PayRunService {

    private static final Logger log = LoggerFactory.getLogger(PayRunServiceImpl.class);

    static final String ACTOR_SYSTEM = "system";

    /** The queue W-52 created for pay runs; the worker's {@code PayrunQueueListener} reads it. */
    public static final String QUEUE_NAME = "payrun";

    /** A {@code COMPUTING} run whose job has not moved for this long may be computed again (§3). */
    static final Duration STALE_AFTER = Duration.ofMinutes(15);

    private static final int ACTOR_MAX_LENGTH = 100;
    private static final String UNIQUE_PERIOD_INDEX = "uk_payrun_tenant_period";

    /** A tenant's zone when its row names none it can use: {@code core.tenant.timezone}'s default (V033). */
    static final ZoneId DEFAULT_TENANT_ZONE = ZoneId.of("Asia/Kolkata");

    /** How this module names itself on the pay input ledger, as W-35.1's claims do. */
    static final String SOURCE_MODULE = "payroll";

    private final PayRunRepository payRuns;
    private final EmployeePayRunRepository employeePayRuns;
    private final PayPeriodService payPeriodService;
    private final EmployeeService employeeService;
    private final PayRunInclusionService inclusionService;
    private final PayInputService payInputService;
    private final EmployeePayRunLineRepository lines;
    private final JobService jobService;
    private final ObjectProvider<QueueProducer> queueProducers;
    private final PayslipLinkService payslipLinkService;
    private final ObjectProvider<com.infinevo.core.notification.NotificationService> notificationServices;
    private final PriorPayrollService priorPayrollService;
    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;
    private final TransactionTemplate writeTransaction;
    private final TransactionTemplate readTransaction;

    /**
     * W-90.3: suspends the caller's transaction, if there is one. The inclusion rule signals "no
     * salary" by throwing through a transactional seam; inside a caller's transaction that throw
     * would mark it rollback-only even though it is caught here.
     */
    private final TransactionTemplate outsideTransaction;

    /** W-90.3: the kinds a settlement line may be recorded as. */
    private static final Set<PayInputKind> SETTLEMENT_KINDS = EnumSet.of(
            PayInputKind.ONE_TIME_PAYOUT,
            PayInputKind.EXEMPT_PAYOUT,
            PayInputKind.REIMBURSEMENT,
            PayInputKind.AD_HOC_DEDUCTION,
            PayInputKind.TAX_DEDUCTION);

    /**
     * W-73.6: the scheduled earnings due in the period become pay inputs when the regular run is
     * created, before its first compute. Setter-injected and optional so the hand-built unit tests
     * and the four constructors above it stay as they are; {@code null} means "no schedules".
     */
    private ScheduledEarningService scheduledEarningService;

    public PayRunServiceImpl(
            PayRunRepository payRuns,
            EmployeePayRunRepository employeePayRuns,
            PayPeriodService payPeriodService,
            EmployeeService employeeService,
            PayRunInclusionService inclusionService,
            PayInputService payInputService,
            EmployeePayRunLineRepository lines,
            JobService jobService,
            ObjectProvider<QueueProducer> queueProducers,
            PlatformTransactionManager transactionManager) {
        this(
                payRuns,
                employeePayRuns,
                payPeriodService,
                employeeService,
                inclusionService,
                payInputService,
                lines,
                jobService,
                queueProducers,
                null,
                null,
                null,
                null,
                Clock.systemUTC(),
                transactionManager);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public PayRunServiceImpl(
            PayRunRepository payRuns,
            EmployeePayRunRepository employeePayRuns,
            PayPeriodService payPeriodService,
            EmployeeService employeeService,
            PayRunInclusionService inclusionService,
            PayInputService payInputService,
            EmployeePayRunLineRepository lines,
            JobService jobService,
            ObjectProvider<QueueProducer> queueProducers,
            PayslipLinkService payslipLinkService,
            ObjectProvider<com.infinevo.core.notification.NotificationService> notificationServices,
            @org.springframework.beans.factory.annotation.Autowired(required = false)
                    PriorPayrollService priorPayrollService,
            JdbcTemplate jdbcTemplate,
            PlatformTransactionManager transactionManager) {
        this(
                payRuns,
                employeePayRuns,
                payPeriodService,
                employeeService,
                inclusionService,
                payInputService,
                lines,
                jobService,
                queueProducers,
                payslipLinkService,
                notificationServices,
                priorPayrollService,
                jdbcTemplate,
                Clock.systemUTC(),
                transactionManager);
    }

    /**
     * Every collaborator, the clock included. {@code jdbcTemplate} may be {@code null} in a unit test,
     * which then pays against {@link #DEFAULT_TENANT_ZONE}.
     */
    PayRunServiceImpl(
            PayRunRepository payRuns,
            EmployeePayRunRepository employeePayRuns,
            PayPeriodService payPeriodService,
            EmployeeService employeeService,
            PayRunInclusionService inclusionService,
            PayInputService payInputService,
            EmployeePayRunLineRepository lines,
            JobService jobService,
            ObjectProvider<QueueProducer> queueProducers,
            PayslipLinkService payslipLinkService,
            ObjectProvider<com.infinevo.core.notification.NotificationService> notificationServices,
            JdbcTemplate jdbcTemplate,
            Clock clock,
            PlatformTransactionManager transactionManager) {
        this(
                payRuns,
                employeePayRuns,
                payPeriodService,
                employeeService,
                inclusionService,
                payInputService,
                lines,
                jobService,
                queueProducers,
                payslipLinkService,
                notificationServices,
                null,
                jdbcTemplate,
                clock,
                transactionManager);
    }

    PayRunServiceImpl(
            PayRunRepository payRuns,
            EmployeePayRunRepository employeePayRuns,
            PayPeriodService payPeriodService,
            EmployeeService employeeService,
            PayRunInclusionService inclusionService,
            PayInputService payInputService,
            EmployeePayRunLineRepository lines,
            JobService jobService,
            ObjectProvider<QueueProducer> queueProducers,
            PayslipLinkService payslipLinkService,
            ObjectProvider<com.infinevo.core.notification.NotificationService> notificationServices,
            PriorPayrollService priorPayrollService,
            JdbcTemplate jdbcTemplate,
            Clock clock,
            PlatformTransactionManager transactionManager) {
        this.payRuns = Objects.requireNonNull(payRuns, "payRuns must not be null");
        this.employeePayRuns = Objects.requireNonNull(employeePayRuns, "employeePayRuns must not be null");
        this.payPeriodService = Objects.requireNonNull(payPeriodService, "payPeriodService must not be null");
        this.employeeService = Objects.requireNonNull(employeeService, "employeeService must not be null");
        this.inclusionService = Objects.requireNonNull(inclusionService, "inclusionService must not be null");
        this.payInputService = Objects.requireNonNull(payInputService, "payInputService must not be null");
        this.lines = Objects.requireNonNull(lines, "lines must not be null");
        this.jobService = Objects.requireNonNull(jobService, "jobService must not be null");
        this.queueProducers = Objects.requireNonNull(queueProducers, "queueProducers must not be null");
        this.payslipLinkService = payslipLinkService;
        this.notificationServices = notificationServices;
        this.priorPayrollService = priorPayrollService;
        this.jdbcTemplate = jdbcTemplate;
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        Objects.requireNonNull(transactionManager, "transactionManager must not be null");
        this.writeTransaction = new TransactionTemplate(transactionManager);
        this.readTransaction = new TransactionTemplate(transactionManager);
        this.readTransaction.setReadOnly(true);
        this.outsideTransaction = new TransactionTemplate(transactionManager);
        this.outsideTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
    }

    /**
     * W-90.3: where {@link PayRunStatusChangedEvent} goes. Setter-injected and optional, as
     * {@link #setScheduledEarningService}; {@code null} (a hand-built unit test) publishes nothing.
     */
    private ApplicationEventPublisher eventPublisher;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setEventPublisher(ApplicationEventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
    }

    /** Called inside the transaction that changed the status, so a listener's writes commit or roll back with it. */
    private void publishStatusChange(PayRun run, PayRunStatus from) {
        if (eventPublisher != null) {
            eventPublisher.publishEvent(new PayRunStatusChangedEvent(
                    run.getTenantId(), run.getId(), run.getRunType(), from, run.getStatus()));
        }
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setScheduledEarningService(ScheduledEarningService scheduledEarningService) {
        this.scheduledEarningService = scheduledEarningService;
    }

    /**
     * D-79: names the people who locked, cancelled, approved and paid a run in its reply. Setter-injected
     * and optional, as {@link #setScheduledEarningService}; {@code null} sends the names as null.
     */
    private com.infinevo.core.user.ActorNameService actorNameService;

    /** W-114.36: refresh keeps the lines it removes, so "What changed?" lists who dropped out. */
    private PayRunLineSnapshotRepository snapshots;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSnapshots(PayRunLineSnapshotRepository snapshots) {
        this.snapshots = snapshots;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setActorNameService(com.infinevo.core.user.ActorNameService actorNameService) {
        this.actorNameService = actorNameService;
    }

    @Override
    public PayRunResponse create(YearMonth period) {
        Objects.requireNonNull(period, "period must not be null");
        UUID tenantId = TenantContext.require();

        // W-30.2: only a regular run blocks the month; off-cycle runs for it do not.
        if (Boolean.TRUE.equals(
                readTransaction.execute(status -> payRuns.existsByTenantIdAndPeriodAndRunTypeAndStatusNot(
                        tenantId, period.toString(), PayRunType.REGULAR, PayRunStatus.CANCELLED)))) {
            throw new DuplicatePayRunException(period);
        }

        // W-38.1: imported rows exist for period -> throw PriorPayrollExistsException
        if (priorPayrollService != null && priorPayrollService.hasImportedRows(period.toString())) {
            throw new PriorPayrollExistsException(period);
        }

        PayPeriodResponse dates = payPeriodService.periodFor(period);

        // W-73.6: the month's scheduled instalments land on the ledger before the run exists, in
        // their own transaction, so the first compute reads them like any other pay input.
        if (scheduledEarningService != null) {
            try {
                scheduledEarningService.materialise(period);
            } catch (RuntimeException e) {
                // W-73.6 F-3: a schedule problem must not stop the month's run; the nightly job retries.
                log.error(
                        "Scheduled earnings for {} in tenant {} not materialised; creating the run anyway",
                        period,
                        tenantId,
                        e);
            }
        }

        List<EmployeeResponse> employees = employeeService.listEmployedBetween(dates.start(), dates.end());
        // W-90.3: an employee whose salary is held for a final settlement is skipped, with the reason.
        List<InclusionDecision> decisions =
                inclusionService.decide(tenantId, period, employees, dates.start(), dates.end());
        int included = (int) decisions.stream()
                .filter(d -> d.inclusionStatus() == InclusionStatus.INCLUDED)
                .count();
        int skipped = decisions.size() - included;
        String actor = currentActor();

        try {
            PayRun saved = writeTransaction.execute(status -> {
                PayRun run = payRuns.saveAndFlush(new PayRun(
                        tenantId,
                        period,
                        dates.start(),
                        dates.end(),
                        dates.cutoffDate(),
                        dates.payDate(),
                        included,
                        skipped,
                        actor));
                employeePayRuns.saveAll(decisions.stream()
                        .map(d -> new EmployeePayRun(tenantId, run.getId(), d, actor))
                        .toList());
                employeePayRuns.flush();
                return run;
            });
            log.info(
                    "Created pay run {} for {} in tenant {}: {} included, {} skipped",
                    saved.getId(),
                    period,
                    tenantId,
                    included,
                    skipped);
            return PayRunResponse.from(saved);
        } catch (DataIntegrityViolationException e) {
            if (violates(e, UNIQUE_PERIOD_INDEX)) {
                throw new DuplicatePayRunException(period);
            }
            throw e;
        }
    }

    /**
     * W-30.2 §3. Not {@code @Transactional}, as {@link #create}: the seams run in their own
     * transactions, so a "no salary" throw cannot mark this one rollback-only. No uniqueness check —
     * a second off-cycle run for the month is fine.
     */
    @Override
    public PayRunResponse createOffCycle(LocalDate payDate, List<UUID> employeeIds, String notes) {
        if (payDate == null) {
            throw new IllegalArgumentException("pay_date is required, as YYYY-MM-DD");
        }
        if (employeeIds == null || employeeIds.isEmpty()) {
            throw new IllegalArgumentException("employee_ids must name at least one employee");
        }
        if (employeeIds.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("employee_ids must not contain null");
        }
        if (notes != null && notes.strip().length() > 500) {
            throw new IllegalArgumentException("notes must be at most 500 characters");
        }
        UUID tenantId = TenantContext.require();
        YearMonth period = YearMonth.from(payDate);
        PayPeriodResponse dates = payPeriodService.periodFor(period);

        // Named twice is paid once: one row per employee, in the order first named.
        Set<UUID> named = new LinkedHashSet<>(employeeIds);
        List<EmployeeResponse> employees = new ArrayList<>(named.size());
        List<UUID> unknown = new ArrayList<>();
        for (UUID employeeId : named) {
            try {
                employees.add(employeeService.get(employeeId));
            } catch (EmployeeService.NotFoundException e) {
                unknown.add(employeeId);
            }
        }
        if (!unknown.isEmpty()) {
            throw new EmployeeNotInRunException("No such employee in this tenant", unknown);
        }
        List<OffCycleInclusion> inclusions = inclusionService.forNamed(tenantId, employees, dates.start(), dates.end());
        int included = (int) inclusions.stream()
                .filter(i -> i.inclusionStatus() == InclusionStatus.INCLUDED)
                .count();
        int skipped = inclusions.size() - included;
        String actor = currentActor();

        PayRun saved = Objects.requireNonNull(writeTransaction.execute(status -> {
            PayRun run = payRuns.saveAndFlush(PayRun.ofType(
                    PayRunType.OFF_CYCLE,
                    tenantId,
                    period,
                    dates.start(),
                    dates.end(),
                    dates.cutoffDate(),
                    payDate,
                    notes,
                    included,
                    skipped,
                    actor));
            employeePayRuns.saveAll(inclusions.stream()
                    .map(i -> new EmployeePayRun(tenantId, run.getId(), i, actor))
                    .toList());
            employeePayRuns.flush();
            return run;
        }));
        log.info(
                "Created off-cycle pay run {} for {} in tenant {}, paid {}: {} included, {} skipped",
                saved.getId(),
                period,
                tenantId,
                payDate,
                included,
                skipped);
        return PayRunResponse.from(saved);
    }

    /**
     * W-90.3. Not {@code @Transactional}, as {@link #createOffCycle}; the inclusion rule runs outside
     * any caller's transaction for the same reason, and the run and its row are then written in one
     * transaction - the caller's, when there is one.
     */
    @Override
    public PayRunResponse createFinalSettlement(
            UUID employeeId, LocalDate lastWorkingDay, boolean includesSalary, LocalDate payDate, String notes) {
        if (employeeId == null) {
            throw new IllegalArgumentException("employee_id is required");
        }
        if (lastWorkingDay == null) {
            throw new IllegalArgumentException("last_working_day is required, as YYYY-MM-DD");
        }
        if (notes != null && notes.strip().length() > 500) {
            throw new IllegalArgumentException("notes must be at most 500 characters");
        }
        UUID tenantId = TenantContext.require();
        YearMonth period = YearMonth.from(lastWorkingDay);
        PayPeriodResponse dates = payPeriodService.periodFor(period);

        EmployeeResponse employee;
        try {
            employee = employeeService.get(employeeId);
        } catch (EmployeeService.NotFoundException e) {
            throw new EmployeeNotInRunException("No such employee in this tenant", List.of(employeeId));
        }
        if (includesSalary) {
            // The exit month must not be paid twice: not by a regular run and here, nor by two settlement runs.
            if (regularRunCovers(tenantId, employeeId, period)) {
                throw new IllegalStateException("The regular pay run for " + period + " already includes employee "
                        + employeeId + "; the salary cannot be paid again in a settlement run");
            }
            if (Boolean.TRUE.equals(readTransaction.execute(
                    status -> payRuns.existsSalarySettlementRun(tenantId, period.toString(), employeeId)))) {
                throw new IllegalStateException("A final settlement run for " + period
                        + " already carries the salary of employee " + employeeId);
            }
        }
        OffCycleInclusion inclusion = Objects.requireNonNull(outsideTransaction.execute(
                status -> inclusionService.forSettlement(tenantId, employee, lastWorkingDay, includesSalary)));
        boolean included = inclusion.inclusionStatus() == InclusionStatus.INCLUDED;
        // No pay date given: today in the tenant's timezone, or the last working day when that is later.
        LocalDate plannedPayDate = payDate;
        if (plannedPayDate == null) {
            // Read in a transaction: the tenant binding is transaction-local.
            LocalDate today = Objects.requireNonNull(readTransaction.execute(status -> tenantToday(tenantId)));
            plannedPayDate = today.isBefore(lastWorkingDay) ? lastWorkingDay : today;
        }
        LocalDate runPayDate = plannedPayDate;
        String actor = currentActor();

        PayRun saved = Objects.requireNonNull(writeTransaction.execute(status -> {
            PayRun run = payRuns.saveAndFlush(PayRun.ofFinalSettlement(
                    tenantId,
                    period,
                    dates.start(),
                    dates.end(),
                    dates.cutoffDate(),
                    runPayDate,
                    lastWorkingDay,
                    includesSalary,
                    notes,
                    included ? 1 : 0,
                    included ? 0 : 1,
                    actor));
            employeePayRuns.saveAndFlush(new EmployeePayRun(tenantId, run.getId(), inclusion, actor));
            return run;
        }));
        log.info(
                "Created final settlement pay run {} for employee {} in tenant {}: period {}, last day {}, salary"
                        + " {}, {}",
                saved.getId(),
                employeeId,
                tenantId,
                period,
                lastWorkingDay,
                includesSalary ? "included" : "not included",
                included ? "included" : "skipped " + inclusion.skipReason());
        return PayRunResponse.from(saved);
    }

    /**
     * W-90.3. Every item is checked first, and so is every reference the run already holds, so a retry
     * writes nothing and never reaches the ledger's unique index - a violation there would abort a
     * caller's transaction. A reference that still collides is one used elsewhere in the tenant: that
     * is refused loudly, never reported as a duplicate, or the line would silently go unpaid.
     */
    @Override
    public List<PayRunInputResponse> addSettlementInputs(UUID runId, List<PayRunSettlementInput> inputs) {
        Objects.requireNonNull(runId, "runId must not be null");
        UUID tenantId = TenantContext.require();
        PayRun run = Objects.requireNonNull(readTransaction.execute(status -> require(runId)));
        if (run.getRunType() != PayRunType.FINAL_SETTLEMENT || run.getStatus() != PayRunStatus.DRAFT) {
            throw new IllegalStateException("Pay run " + runId + " is a " + run.getRunType() + " run in "
                    + run.getStatus() + "; settlement inputs go on a FINAL_SETTLEMENT run in DRAFT");
        }
        if (inputs == null || inputs.isEmpty()) {
            throw new IllegalArgumentException("At least one input is required");
        }
        Map<String, Integer> firstUse = new HashMap<>();
        for (int i = 0; i < inputs.size(); i++) {
            validateSettlementInput(i, inputs.get(i));
            Integer first = firstUse.putIfAbsent(inputs.get(i).sourceRef().strip(), i);
            if (first != null) {
                throw new IllegalArgumentException("inputs[" + i + "].source_ref repeats inputs[" + first
                        + "]: every settlement line needs its own reference");
            }
        }
        List<EmployeePayRun> includedRows = Objects.requireNonNull(
                readTransaction.execute(status -> employeePayRuns.findAllByTenantIdAndPayrunIdAndInclusionStatus(
                        tenantId, runId, InclusionStatus.INCLUDED)));
        if (includedRows.size() != 1) {
            throw new IllegalStateException(
                    "Final settlement pay run " + runId + " has no included employee; nothing can be paid on it");
        }
        UUID employeeId = includedRows.get(0).getEmployeeId();

        Map<String, PayInputResponse> held = new HashMap<>();
        for (PayInputResponse row : payInputService.forRun(runId).rows()) {
            // A reversal carries its original's reference; the original is the payment.
            if (row.reversesId() == null && row.sourceRef() != null) {
                held.put(row.sourceRef(), row);
            }
        }
        for (int i = 0; i < inputs.size(); i++) {
            PayRunSettlementInput input = inputs.get(i);
            PayInputResponse prior = held.get(input.sourceRef().strip());
            if (prior != null && !sameSettlementInput(prior, input)) {
                throw new IllegalStateException("inputs[" + i + "].source_ref is already used on this run for a"
                        + " different line: every settlement line needs its own reference");
            }
        }

        List<PayRunInputResponse> results = new ArrayList<>(inputs.size());
        for (PayRunSettlementInput input : inputs) {
            String sourceRef = input.sourceRef().strip();
            if (held.containsKey(sourceRef)) {
                results.add(PayRunInputResponse.duplicate(employeeId, sourceRef));
                continue;
            }
            PayInputCommand command = new PayInputCommand(
                    employeeId,
                    run.getPeriod(),
                    input.kind(),
                    null,
                    Money.of(input.amount()),
                    SOURCE_MODULE,
                    sourceRef,
                    runId,
                    input.label());
            try {
                PayInputResponse recorded = payInputService.record(command);
                results.add(PayRunInputResponse.recorded(employeeId, sourceRef, recorded.id()));
            } catch (PayInputService.DuplicatePayInputException e) {
                throw new IllegalStateException(
                        "Settlement input reference " + sourceRef + " is already used by another pay input in this"
                                + " tenant (a cancelled run's lines keep their references); nothing more was"
                                + " recorded on pay run " + runId,
                        e);
            }
        }
        long recorded = results.stream()
                .filter(r -> r.result() == PayRunInputResponse.Result.RECORDED)
                .count();
        log.info(
                "Final settlement pay run {} in tenant {}: {} inputs recorded, {} already there",
                runId,
                tenantId,
                recorded,
                results.size() - recorded);
        return results;
    }

    private static boolean sameSettlementInput(PayInputResponse prior, PayRunSettlementInput input) {
        return prior.kind() == input.kind()
                && prior.amount() != null
                && prior.amount().compareTo(Money.of(input.amount()).raw()) == 0;
    }

    private static void validateSettlementInput(int index, PayRunSettlementInput input) {
        String at = "inputs[" + index + "]";
        if (input == null) {
            throw new IllegalArgumentException(at + " is null");
        }
        if (input.kind() == null) {
            throw new IllegalArgumentException(at + ".kind is required");
        }
        if (!SETTLEMENT_KINDS.contains(input.kind())) {
            throw new IllegalArgumentException(
                    at + ".kind " + input.kind() + " is not allowed on a final settlement run");
        }
        if (input.amount() == null || input.amount().signum() <= 0) {
            throw new IllegalArgumentException(at + ".amount must be above zero");
        }
        if (input.sourceRef() == null || input.sourceRef().isBlank()) {
            throw new IllegalArgumentException(at + ".source_ref is required");
        }
        if (input.sourceRef().strip().length() > MAX_SETTLEMENT_SOURCE_REF_LENGTH) {
            throw new IllegalArgumentException(
                    at + ".source_ref must be at most " + MAX_SETTLEMENT_SOURCE_REF_LENGTH + " characters");
        }
        if (input.label() != null && input.label().strip().length() > MAX_SETTLEMENT_LABEL_LENGTH) {
            throw new IllegalArgumentException(
                    at + ".label must be at most " + MAX_SETTLEMENT_LABEL_LENGTH + " characters");
        }
    }

    @Override
    @Transactional(readOnly = true)
    public boolean regularRunCoversEmployee(UUID employeeId, YearMonth period) {
        Objects.requireNonNull(employeeId, "employeeId must not be null");
        Objects.requireNonNull(period, "period must not be null");
        return regularRunCovers(TenantContext.require(), employeeId, period);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<EmployeeRegularRunPay> regularRunPay(UUID employeeId, YearMonth period) {
        Objects.requireNonNull(employeeId, "employeeId must not be null");
        Objects.requireNonNull(period, "period must not be null");
        UUID tenantId = TenantContext.require();
        Set<PayRunStatus> live = EnumSet.complementOf(EnumSet.of(PayRunStatus.CANCELLED));
        for (PayRun run : payRuns.findByTenantIdAndPeriodInAndStatusIn(tenantId, List.of(period.toString()), live)) {
            if (run.getRunType() != PayRunType.REGULAR) {
                continue;
            }
            Optional<EmployeePayRun> row = employeePayRuns
                    .findByTenantIdAndPayrunIdAndEmployeeId(tenantId, run.getId(), employeeId)
                    .filter(found -> found.getInclusionStatus() == InclusionStatus.INCLUDED);
            if (row.isPresent()) {
                return Optional.of(new EmployeeRegularRunPay(
                        run.getPeriod().toString(),
                        run.getId(),
                        run.getStatus(),
                        row.get().getNetPay()));
            }
        }
        return Optional.empty();
    }

    @Override
    @Transactional
    public SalaryHoldRelease releaseSalaryHold(UUID employeeId, YearMonth period) {
        Objects.requireNonNull(employeeId, "employeeId must not be null");
        Objects.requireNonNull(period, "period must not be null");
        UUID tenantId = TenantContext.require();
        Set<PayRunStatus> live = EnumSet.complementOf(EnumSet.of(PayRunStatus.CANCELLED));
        for (PayRun found : payRuns.findByTenantIdAndPeriodInAndStatusIn(tenantId, List.of(period.toString()), live)) {
            if (found.getRunType() != PayRunType.REGULAR) {
                continue;
            }
            boolean leftOut = employeePayRuns
                    .findByTenantIdAndPayrunIdAndEmployeeId(tenantId, found.getId(), employeeId)
                    .filter(row -> row.getInclusionStatus() == InclusionStatus.SKIPPED
                            && row.getSkipReason() == SkipReason.HELD_FOR_SETTLEMENT)
                    .isPresent();
            if (!leftOut) {
                continue;
            }
            // Locked for the rest of the transaction, as lock() takes it: the run cannot be locked in between.
            PayRun run = requireForUpdate(found.getId());
            if (run.getStatus() != PayRunStatus.DRAFT) {
                // LOCKED and further: inclusion is fixed (PayRun.moveIncludedToSkipped), and nothing
                // marks a computed run as short of one employee, so the row stays as it is.
                log.info(
                        "Pay run {} for {} is {}: employee {} stays left out although the salary hold was released",
                        run.getId(),
                        period,
                        run.getStatus(),
                        employeeId);
                return SalaryHoldRelease.LEFT_OUT;
            }
            // Outside the transaction, as createFinalSettlement: "no salary" is a throw through a seam.
            LocalDate periodEnd = run.getPeriodEnd();
            InclusionDecision decision = Objects.requireNonNull(outsideTransaction.execute(
                    status -> inclusionService.decideReleased(tenantId, employeeId, periodEnd)));
            String actor = currentActor();
            if (decision.inclusionStatus() == InclusionStatus.INCLUDED) {
                int moved = employeePayRuns.includeHeld(
                        tenantId, run.getId(), employeeId, decision.salaryVersionId(), actor);
                run.moveSkippedToIncluded(moved, actor);
                payRuns.saveAndFlush(run);
            } else {
                employeePayRuns.changeHeldReason(tenantId, run.getId(), employeeId, decision.skipReason(), actor);
            }
            log.info(
                    "Pay run {} for {} in tenant {}: salary hold of employee {} released, row now {}",
                    run.getId(),
                    period,
                    tenantId,
                    employeeId,
                    decision.inclusionStatus() == InclusionStatus.INCLUDED ? "included" : decision.skipReason());
            return SalaryHoldRelease.RESTORED;
        }
        return SalaryHoldRelease.NOT_LEFT_OUT;
    }

    @Override
    @Transactional(readOnly = true)
    public java.math.BigDecimal regularRunTds(UUID employeeId, YearMonth period) {
        Objects.requireNonNull(employeeId, "employeeId must not be null");
        Objects.requireNonNull(period, "period must not be null");
        java.math.BigDecimal sum = lines.sumRegularRunTaxLines(TenantContext.require(), employeeId, period.toString());
        return sum == null ? java.math.BigDecimal.ZERO : sum;
    }

    /** In a transaction of its own when the caller has none: {@link #createFinalSettlement} calls this directly. */
    private boolean regularRunCovers(UUID tenantId, UUID employeeId, YearMonth period) {
        return Boolean.TRUE.equals(readTransaction.execute(
                status -> payRuns.existsRegularRunIncluding(tenantId, period.toString(), employeeId)));
    }

    /**
     * W-30.2 §3. Every item is checked first, so a bad item writes nothing. Then each goes through
     * {@code PayInputService.record} in its own transaction — not one around them all, where the first
     * duplicate would abort the rest — and a duplicate is reported for that item alone. A lock that
     * lands between the check and a write is the ledger's {@code RunLockedException}, a {@code 409}.
     */
    @Override
    public List<PayRunInputResponse> addInputs(UUID id, List<PayRunInputRequest> inputs) {
        Objects.requireNonNull(id, "id must not be null");
        UUID tenantId = TenantContext.require();
        PayRun run = Objects.requireNonNull(readTransaction.execute(status -> require(id)));
        if (run.getRunType() != PayRunType.OFF_CYCLE || run.getStatus() != PayRunStatus.DRAFT) {
            throw new NotAnOffCycleRunException(id, run.getRunType(), run.getStatus());
        }
        if (inputs == null || inputs.isEmpty()) {
            throw new IllegalArgumentException("At least one input is required");
        }
        for (int i = 0; i < inputs.size(); i++) {
            validateInput(i, inputs.get(i));
        }
        Set<UUID> includedIds = Objects.requireNonNull(readTransaction.execute(status ->
                employeePayRuns
                        .findAllByTenantIdAndPayrunIdAndInclusionStatus(tenantId, id, InclusionStatus.INCLUDED)
                        .stream()
                        .map(EmployeePayRun::getEmployeeId)
                        .collect(Collectors.toSet())));
        List<UUID> notIncluded = inputs.stream()
                .map(PayRunInputRequest::employeeId)
                .filter(employeeId -> !includedIds.contains(employeeId))
                .distinct()
                .toList();
        if (!notIncluded.isEmpty()) {
            throw new EmployeeNotInRunException("Not an included employee of pay run " + id, notIncluded);
        }
        refuseReferenceClashes(id, inputs);

        List<PayRunInputResponse> results = new ArrayList<>(inputs.size());
        for (PayRunInputRequest input : inputs) {
            String sourceRef = input.sourceRef().strip();
            PayInputCommand command = new PayInputCommand(
                    input.employeeId(),
                    run.getPeriod(),
                    input.kind(),
                    null,
                    Money.of(input.amount()),
                    SOURCE_MODULE,
                    ledgerRef(id, sourceRef),
                    id);
            try {
                PayInputResponse recorded = payInputService.record(command);
                results.add(PayRunInputResponse.recorded(input.employeeId(), sourceRef, recorded.id()));
            } catch (PayInputService.DuplicatePayInputException e) {
                results.add(PayRunInputResponse.duplicate(input.employeeId(), sourceRef));
            }
        }
        long recorded = results.stream()
                .filter(r -> r.result() == PayRunInputResponse.Result.RECORDED)
                .count();
        log.info(
                "Off-cycle pay run {} in tenant {}: {} inputs recorded, {} duplicates",
                id,
                tenantId,
                recorded,
                results.size() - recorded);
        return results;
    }

    /**
     * The ledger's idempotency key is {@code (tenant, module, reference)} and carries no employee, so a
     * reference used for a different payment would come back {@code DUPLICATE} and that employee would
     * go unpaid without anyone being told. Refused before the first write: a reference repeated inside
     * the request, and one this run already holds for another employee, kind or amount. An identical
     * item is a retry and is still reported {@code DUPLICATE}.
     */
    private void refuseReferenceClashes(UUID id, List<PayRunInputRequest> inputs) {
        Map<String, Integer> firstUse = new HashMap<>();
        for (int i = 0; i < inputs.size(); i++) {
            Integer first = firstUse.putIfAbsent(inputs.get(i).sourceRef().strip(), i);
            if (first != null) {
                throw new IllegalArgumentException("inputs[" + i + "].source_ref repeats inputs[" + first
                        + "]: every payment on a run needs its own reference");
            }
        }
        Map<String, PayInputResponse> recorded = new HashMap<>();
        for (PayInputResponse row : payInputService.forRun(id).rows()) {
            // A reversal carries its original's reference; the original is the payment.
            if (row.reversesId() == null) {
                recorded.put(row.sourceRef(), row);
            }
        }
        for (int i = 0; i < inputs.size(); i++) {
            PayRunInputRequest input = inputs.get(i);
            PayInputResponse prior =
                    recorded.get(ledgerRef(id, input.sourceRef().strip()));
            if (prior != null
                    && !(prior.employeeId().equals(input.employeeId())
                            && prior.kind() == input.kind()
                            && prior.amount() != null
                            && prior.amount().compareTo(Money.of(input.amount()).raw()) == 0)) {
                throw new IllegalArgumentException("inputs[" + i + "].source_ref is already used on this run for"
                        + " a different payment: every payment on a run needs its own reference");
            }
        }
    }

    private static String ledgerRef(UUID runId, String sourceRef) {
        return "payrun:" + runId + ":" + sourceRef;
    }

    private static void validateInput(int index, PayRunInputRequest input) {
        String at = "inputs[" + index + "]";
        if (input == null) {
            throw new IllegalArgumentException(at + " is null");
        }
        if (input.employeeId() == null) {
            throw new IllegalArgumentException(at + ".employee_id is required");
        }
        if (input.kind() == null) {
            throw new IllegalArgumentException(at + ".kind is required");
        }
        if (input.kind() == PayInputKind.LOP_DAYS) {
            throw new IllegalArgumentException(
                    at + ".kind LOP_DAYS is not allowed: an off-cycle run has no loss of pay");
        }
        // W-90.3: EXEMPT_PAYOUT and TAX_DEDUCTION belong to a final settlement run only.
        if (input.kind().settlementOnly()) {
            throw new IllegalArgumentException(
                    at + ".kind " + input.kind() + " is not allowed: only a final settlement run carries it");
        }
        if (input.amount() == null || input.amount().signum() <= 0) {
            throw new IllegalArgumentException(at + ".amount must be above zero");
        }
        if (input.sourceRef() == null || input.sourceRef().isBlank()) {
            throw new IllegalArgumentException(at + ".source_ref is required");
        }
        if (input.sourceRef().strip().length() > MAX_INPUT_SOURCE_REF_LENGTH) {
            throw new IllegalArgumentException(
                    at + ".source_ref must be at most " + MAX_INPUT_SOURCE_REF_LENGTH + " characters");
        }
    }

    @Override
    @Transactional(readOnly = true)
    public PayRunResponse get(UUID id) {
        PayRun run = require(id);
        PayRunResponse response = respond(run, null);
        Long changed = inputsSinceCompute(run);
        return changed == null ? response : response.withInputsSinceCompute(changed);
    }

    /**
     * D-144: untagged entries for a regular run's month written after the run's last computation
     * started - what approval would close the month without paying. Measured from the start of
     * the last attempt, not its end: an entry written while the attempt ran may have been read
     * before or after, and only a recompute settles it. Zero for an off-cycle run (its inputs are
     * tagged and refused once it is locked) and for a run never computed, {@code null} - nothing to
     * say, and the reply stays as it was before D-144.
     */
    private Long inputsSinceCompute(PayRun run) {
        if (!run.paysSalary()) {
            return null;
        }
        Instant since = run.getComputeStartedAt() != null ? run.getComputeStartedAt() : run.getComputedAt();
        if (since == null) {
            return null;
        }
        if (run.getRunType() == PayRunType.REGULAR) {
            return payInputService.countChangesSince(run.getPeriod(), since);
        }
        // W-90.3: a settlement run carrying the held salary read its employee's month-level entries.
        // It does not lock the month - that is the regular run's - so the same question is asked of
        // that one employee's entries: any written since the compute started asks for a recompute.
        long changed = 0;
        for (EmployeePayRun row : employeePayRuns.findAllByTenantIdAndPayrunIdAndInclusionStatus(
                run.getTenantId(), run.getId(), InclusionStatus.INCLUDED)) {
            changed += payInputService.forEmployee(row.getEmployeeId(), run.getPeriod()).rows().stream()
                    .filter(input ->
                            input.createdAt() != null && input.createdAt().isAfter(since))
                    .count();
        }
        return changed;
    }

    /** Overrides the interface default so a call through the proxy is transactional too. */
    @Override
    @Transactional(readOnly = true)
    public Page<PayRunResponse> list(PayRunStatus status, Pageable pageable) {
        return list(status, null, pageable);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<PayRunResponse> list(PayRunStatus status, PayRunType runType, Pageable pageable) {
        UUID tenantId = TenantContext.require();
        Page<PayRun> page;
        if (runType == null) {
            page = status == null
                    ? payRuns.findByTenantId(tenantId, pageable)
                    : payRuns.findByTenantIdAndStatus(tenantId, status, pageable);
        } else {
            page = status == null
                    ? payRuns.findByTenantIdAndRunType(tenantId, runType, pageable)
                    : payRuns.findByTenantIdAndStatusAndRunType(tenantId, status, runType, pageable);
        }
        Map<String, String> names = actorNames(page.getContent());
        return page.map(run -> PayRunResponse.from(run, null, names));
    }

    @Override
    @Transactional(readOnly = true)
    public Page<EmployeePayRunResponse> employees(UUID id, InclusionStatus inclusion, Pageable pageable) {
        PayRun run = require(id);
        Page<EmployeePayRun> rows = inclusion == null
                ? employeePayRuns.findByTenantIdAndPayrunId(run.getTenantId(), run.getId(), pageable)
                : employeePayRuns.findByTenantIdAndPayrunIdAndInclusionStatus(
                        run.getTenantId(), run.getId(), inclusion, pageable);
        // One read for the page's numbers, through the core seam — the rows carry no snapshot.
        Map<UUID, String> numbers = new HashMap<>();
        for (EmployeeResponse employee :
                employeeService.listEmployedBetween(run.getPeriodStart(), run.getPeriodEnd())) {
            numbers.put(employee.id(), employee.employeeNumber());
        }
        // W-90.3: a settlement run's leaver may be outside the "employed between" read (terminated with
        // an earlier date); the run names them, so their number is read directly.
        if (run.getRunType() == PayRunType.FINAL_SETTLEMENT) {
            for (EmployeePayRun row : rows) {
                if (!numbers.containsKey(row.getEmployeeId())) {
                    try {
                        numbers.put(
                                row.getEmployeeId(),
                                employeeService.get(row.getEmployeeId()).employeeNumber());
                    } catch (EmployeeService.NotFoundException e) {
                        // The row stays without a number, as any row whose employee is gone.
                    }
                }
            }
        }
        // Names ride in the reply (D-82): the screen must not need core.employee.read to say who a
        // row is. displayNames reads only the ids this page already carries.
        Set<UUID> ids = rows.stream().map(EmployeePayRun::getEmployeeId).collect(Collectors.toSet());
        Map<UUID, String> read = ids.isEmpty() ? Map.of() : employeeService.displayNames(ids);
        Map<UUID, String> names = read != null ? read : Map.of();
        return rows.map(row ->
                EmployeePayRunResponse.from(row, numbers.get(row.getEmployeeId()), names.get(row.getEmployeeId())));
    }

    @Override
    @Transactional
    public PayRunResponse lock(UUID id) {
        PayRun run = requireForUpdate(id);
        // Refuse before touching the input lock, so a 409 leaves nothing behind.
        run.getStatus().requireTransitionTo(PayRunStatus.LOCKED);
        if (run.getRunType() == PayRunType.REGULAR) {
            // W-90.3: a salary put on hold after this run was created is the settlement's to pay.
            skipHeldEmployees(run);
            payInputService.lock(run.getPeriod());
        } else {
            // W-30.2: the run's own inputs, never the month — the regular run still locks its period.
            // W-90.3: the same for a final settlement run, even one carrying the last salary: the
            // month-level entries it reads stay under the regular run's lock, and approve() refuses
            // while its employee has entries newer than the compute.
            payInputService.lockRun(run.getId(), run.getPeriod());
        }
        run.lock(currentActor(), Instant.now().truncatedTo(ChronoUnit.MICROS));
        PayRun saved = payRuns.saveAndFlush(run);
        log.info("Locked pay run {} for {} in tenant {}", saved.getId(), saved.getPeriod(), saved.getTenantId());
        return respond(saved, null);
    }

    /**
     * W-90.3: the regular run decided who is included when it was created. Anyone included then whose
     * salary a {@link SalaryHold} holds now is moved to {@code SKIPPED} / {@code HELD_FOR_SETTLEMENT}
     * before the run can compute, so the exit month is not paid here and again by the settlement. A
     * {@code DRAFT} row has no figures, so nothing else changes. With no {@code SalaryHold} bean this
     * asks nothing of anyone.
     */
    private void skipHeldEmployees(PayRun run) {
        List<UUID> included = employeePayRuns
                .findAllByTenantIdAndPayrunIdAndInclusionStatus(
                        run.getTenantId(), run.getId(), InclusionStatus.INCLUDED)
                .stream()
                .map(EmployeePayRun::getEmployeeId)
                .toList();
        // W-90: a settlement approved since the run was created, with its last working day before the period.
        Map<UUID, LocalDate> settledBefore = inclusionService.settledBefore(run.getTenantId(), run.getPeriodStart());
        List<UUID> settled = settledBefore == null
                ? List.of()
                : included.stream().filter(settledBefore::containsKey).toList();
        List<UUID> held = included.stream()
                .filter(employeeId -> !settled.contains(employeeId))
                .filter(employeeId -> inclusionService.isHeld(run.getTenantId(), employeeId, run.getPeriod()))
                .toList();
        if (held.isEmpty() && settled.isEmpty()) {
            return;
        }
        String actor = currentActor();
        int moved = 0;
        if (!held.isEmpty()) {
            moved += employeePayRuns.skipIncluded(
                    run.getTenantId(), run.getId(), held, SkipReason.HELD_FOR_SETTLEMENT, actor);
        }
        if (!settled.isEmpty()) {
            moved += employeePayRuns.skipIncluded(run.getTenantId(), run.getId(), settled, SkipReason.SETTLED, actor);
        }
        run.moveIncludedToSkipped(moved, actor);
        log.info(
                "Pay run {} for {} in tenant {}: {} held for final settlement and {} already settled moved to skipped",
                run.getId(),
                run.getPeriod(),
                run.getTenantId(),
                held.size(),
                settled.size());
    }

    @Override
    @Transactional
    public PayRunResponse cancel(UUID id) {
        PayRun run = requireForUpdate(id);
        PayRunStatus before = run.getStatus();
        // A PAID run has no transition to CANCELLED (W-36.2 decision 9): this throws 409 before any lock moves.
        // W-90.3: a final settlement run is also cancelled from COMPUTED and FAILED (PayRun.cancel); it
        // holds no month, so there is no lock to move for it below.
        run.cancel(currentActor(), Instant.now().truncatedTo(ChronoUnit.MICROS));
        if (run.getRunType() == PayRunType.REGULAR) {
            // D-144, D-138: a cancelled run no longer holds its month, so entries for it post there
            // again. An off-cycle run's own lock stays - nothing may be tagged to a cancelled run.
            // D-151 (founder 2026-11-24): an APPROVED run's month is CLOSED; cancelling the run reopens
            // it, so entries post there again and a new regular run can be created. The stage is read
            // first and reopen never throws: an exception out of the transactional call would mark this
            // transaction rollback-only even when caught (UnexpectedRollbackException at commit).
            PayInputLockStage stage =
                    payInputService.periodStage(run.getPeriod()).orElse(null);
            if (stage == PayInputLockStage.LOCKED) {
                payInputService.unlock(run.getPeriod());
            } else if (stage == PayInputLockStage.CLOSED && before == PayRunStatus.APPROVED) {
                payInputService.reopen(run.getPeriod());
                log.info("Pay run {} cancelled after approval; period {} reopened", run.getId(), run.getPeriod());
            } else {
                log.info("Pay run {} cancelled; period {} has no LOCKED lock to remove", run.getId(), run.getPeriod());
            }
        }
        PayRun saved = payRuns.saveAndFlush(run);
        publishStatusChange(saved, before);
        log.info("Cancelled pay run {} for {} in tenant {}", saved.getId(), saved.getPeriod(), saved.getTenantId());
        return respond(saved, null);
    }

    /**
     * Not {@code @Transactional}: the attempt is started and committed in one transaction, and the
     * message sent only after it — a message the worker cannot act on yet is a retry we do not need
     * (W-29.4 §13 decision 5).
     */
    @Override
    public ComputeAcceptedResponse compute(UUID id) {
        Objects.requireNonNull(id, "id must not be null");
        UUID tenantId = TenantContext.require();
        String actor = currentActor();
        QueueProducer producer = queueProducers.getIfAvailable();

        PayRun started = Objects.requireNonNull(writeTransaction.execute(status -> {
            PayRun run = payRuns.findForUpdate(id, tenantId).orElseThrow(() -> new PayRunNotFoundException(id));
            boolean resuming = run.getStatus() == PayRunStatus.COMPUTING;
            if (resuming) {
                if (!isAbandoned(run, tenantId)) {
                    throw new PayRunComputeInProgressException(id, STALE_AFTER.toMinutes());
                }
                run.resumeComputing(actor);
            } else {
                run.startComputing(actor);
            }
            // Checked after the status, so a 404 or a 409 still says what is wrong with the run.
            if (producer == null) {
                throw new PayRunEnqueueException(id, "no queue is configured", null);
            }
            // Only a resumed attempt keeps rows; one from LOCKED, COMPUTED or FAILED recomputes
            // everyone. The carry clears the persistence context, so the run is read again after it.
            int carried = 0;
            if (resuming && run.getComputeAttempt() > 0) {
                int previous = run.getComputeAttempt();
                payRuns.saveAndFlush(run);
                carried = employeePayRuns.carryForward(tenantId, id, previous, previous + 1);
                run = payRuns.findByIdAndTenantId(id, tenantId).orElseThrow(() -> new PayRunNotFoundException(id));
            }
            int attempt = run.beginAttempt(QUEUE_NAME + "-" + id + "-", carried, now());
            PayRun saved = payRuns.saveAndFlush(run);
            jobService.createJob(
                    saved.getJobId(), tenantId, QUEUE_NAME, new PayRunJobPayload(id, attempt, actor).toJson());
            return saved;
        }));

        int attempt = started.getComputeAttempt();
        String jobId = started.getJobId();
        try {
            producer.send(
                    QUEUE_NAME,
                    QueueMessage.of(jobId, tenantId, QUEUE_NAME, new PayRunJobPayload(id, attempt, actor).toJson()));
        } catch (RuntimeException e) {
            log.error("Pay run {} attempt {} could not be queued as job {}", id, attempt, jobId, e);
            String reason = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            PayRunEnqueueException failure = new PayRunEnqueueException(id, reason, e);
            try {
                abandonAttempt(id, tenantId, attempt, jobId, actor, failure.getMessage());
            } catch (RuntimeException secondary) {
                failure.addSuppressed(secondary);
            }
            throw failure;
        }
        log.info(
                "Queued pay run {} for {} in tenant {}: attempt {}, job {}, {} of {} employees carried forward",
                id,
                started.getPeriod(),
                tenantId,
                attempt,
                jobId,
                started.getProgressDone(),
                started.getProgressTotal());
        return new ComputeAcceptedResponse(jobId, PayRunStatus.COMPUTING, attempt);
    }

    @Override
    public ComputeAcceptedResponse refresh(UUID id) {
        Objects.requireNonNull(id, "id must not be null");
        UUID tenantId = TenantContext.require();
        String actor = currentActor();

        writeTransaction.executeWithoutResult(status -> {
            PayRun run = payRuns.findForUpdate(id, tenantId).orElseThrow(() -> new PayRunNotFoundException(id));
            PayRunStatus currentStatus = run.getStatus();
            if (currentStatus != PayRunStatus.DRAFT
                    && currentStatus != PayRunStatus.COMPUTED
                    && currentStatus != PayRunStatus.FAILED) {
                throw new IllegalPayRunTransitionException(currentStatus, PayRunStatus.COMPUTING);
            }

            if (run.getRunType() == PayRunType.REGULAR) {
                List<EmployeeResponse> employees =
                        employeeService.listEmployedBetween(run.getPeriodStart(), run.getPeriodEnd());
                List<InclusionDecision> decisions = inclusionService.decide(
                        tenantId, run.getPeriod(), employees, run.getPeriodStart(), run.getPeriodEnd());

                List<EmployeePayRun> existingRows = employeePayRuns.findByTenantIdAndPayrunId(tenantId, run.getId());
                Map<UUID, EmployeePayRun> byEmployeeId = new HashMap<>();
                for (EmployeePayRun row : existingRows) {
                    byEmployeeId.put(row.getEmployeeId(), row);
                }

                List<EmployeePayRun> toSave = new ArrayList<>(decisions.size());
                int included = 0;
                for (InclusionDecision decision : decisions) {
                    if (decision.inclusionStatus() == InclusionStatus.INCLUDED) {
                        included++;
                    }
                    EmployeePayRun existing = byEmployeeId.remove(decision.employeeId());
                    if (existing != null) {
                        if (decision.inclusionStatus() == InclusionStatus.SKIPPED) {
                            snapshotLines(tenantId, run.getId(), existing);
                            lines.deleteByTenantIdAndEmployeePayrunId(tenantId, existing.getId());
                        }
                        existing.applyInclusion(decision, actor);
                        toSave.add(existing);
                    } else {
                        toSave.add(new EmployeePayRun(tenantId, run.getId(), decision, actor));
                    }
                }
                // Rows left over are people no longer employed in the period (left earlier, or
                // deleted): creation would not have added them, so refresh takes them out.
                for (EmployeePayRun gone : byEmployeeId.values()) {
                    snapshotLines(tenantId, run.getId(), gone);
                    lines.deleteByTenantIdAndEmployeePayrunId(tenantId, gone.getId());
                    employeePayRuns.delete(gone);
                }
                int skipped = decisions.size() - included;
                employeePayRuns.saveAll(toSave);
                employeePayRuns.flush();
                run.updateInclusionCounts(included, skipped, actor);
            }

            if (currentStatus == PayRunStatus.DRAFT) {
                if (run.getRunType() == PayRunType.REGULAR) {
                    payInputService.lock(run.getPeriod());
                } else {
                    payInputService.lockRun(run.getId(), run.getPeriod());
                }
                run.lock(actor, now());
            }
            payRuns.saveAndFlush(run);
        });

        return compute(id);
    }

    /**
     * Keeps a row's computed lines as its snapshot before refresh removes them, labelled with the
     * attempt that computed them, as compute labels the lines it replaces (W-114.36).
     */
    private void snapshotLines(UUID tenantId, UUID payrunId, EmployeePayRun row) {
        if (snapshots == null || row.getComputedAttempt() <= 0) {
            return;
        }
        List<EmployeePayRunLine> existing =
                lines.findByTenantIdAndEmployeePayrunIdOrderBySortOrderAsc(tenantId, row.getId());
        if (existing.isEmpty()) {
            return;
        }
        snapshots.deleteByTenantIdAndPayrunIdAndEmployeeId(tenantId, payrunId, row.getEmployeeId());
        snapshots.saveAll(existing.stream()
                .map(l -> new PayRunLineSnapshot(
                        tenantId,
                        payrunId,
                        row.getEmployeeId(),
                        row.getComputedAttempt(),
                        l.getLineKind(),
                        l.getComponentCode(),
                        l.getComponentName(),
                        l.getAmount()))
                .toList());
    }

    /**
     * The stale rule (W-29.4 §3): the run's job is gone; or finished — {@code FAILED} after its last
     * delivery, so no worker will ever finish the run; or neither the job nor the run has been touched
     * for {@link #STALE_AFTER}. Every progress report writes the run's counter; the job's percentage
     * only moves when it changes, which on a large run is not every report.
     */
    private boolean isAbandoned(PayRun run, UUID tenantId) {
        if (run.getJobId() == null) {
            return true;
        }
        Optional<JobStatusResponseDTO> job = jobService.getJobStatus(run.getJobId(), tenantId);
        if (job.isEmpty() || job.get().updatedAt() == null) {
            return true;
        }
        if (job.get().status() == JobState.COMPLETED || job.get().status() == JobState.FAILED) {
            return true;
        }
        Instant lastTouched = job.get().updatedAt();
        if (run.getUpdatedAt() != null && run.getUpdatedAt().isAfter(lastTouched)) {
            lastTouched = run.getUpdatedAt();
        }
        return lastTouched.isBefore(Instant.now().minus(STALE_AFTER));
    }

    /**
     * The message never left: the run ends {@code FAILED} with the reason and the job {@code FAILED},
     * so the officer can compute again at once instead of waiting out the stale window.
     */
    private void abandonAttempt(UUID id, UUID tenantId, int attempt, String jobId, String actor, String reason) {
        writeTransaction.executeWithoutResult(status -> {
            PayRun run = payRuns.findForUpdate(id, tenantId).orElseThrow(() -> new PayRunNotFoundException(id));
            if (run.getStatus() == PayRunStatus.COMPUTING && run.getComputeAttempt() == attempt) {
                run.failComputation(
                        reason,
                        run.getTotalGross(),
                        run.getTotalDeductions(),
                        run.getTotalNetPay(),
                        run.getNegativeNetCount(),
                        actor,
                        now());
                payRuns.saveAndFlush(run);
            }
            jobService.markFailed(jobId, reason);
        });
    }

    /**
     * Today in the tenant's own timezone (W-47.2 §4). The JVM runs on UTC, whose date is a day behind
     * India's from 00:00 to 05:30 IST, so a check against it refused an officer paying on the day.
     */
    LocalDate tenantToday(UUID tenantId) {
        return LocalDate.now(clock.withZone(tenantZone(tenantId)));
    }

    private ZoneId tenantZone(UUID tenantId) {
        if (jdbcTemplate == null) {
            return DEFAULT_TENANT_ZONE;
        }
        List<String> zones = jdbcTemplate.queryForList(
                "SELECT timezone FROM core.tenant WHERE tenant_id = ?", String.class, tenantId);
        String zone = zones.isEmpty() ? null : zones.get(0);
        if (zone == null || zone.isBlank()) {
            return DEFAULT_TENANT_ZONE;
        }
        try {
            return ZoneId.of(zone.strip());
        } catch (DateTimeException e) {
            log.warn(
                    "Tenant {} has an unreadable timezone '{}'; paying against {}",
                    tenantId,
                    zone,
                    DEFAULT_TENANT_ZONE);
            return DEFAULT_TENANT_ZONE;
        }
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    @Override
    @Transactional(readOnly = true)
    public EmployeePayRunLinesResponse lines(UUID id, UUID employeeId) {
        Objects.requireNonNull(employeeId, "employeeId must not be null");
        PayRun run = require(id);
        EmployeePayRun row = employeePayRuns
                .findByTenantIdAndPayrunIdAndEmployeeId(run.getTenantId(), run.getId(), employeeId)
                .orElseThrow(() -> new PayRunNotFoundException(id));
        List<EmployeePayRunLineResponse> rowLines =
                lines.findByTenantIdAndEmployeePayrunIdOrderBySortOrderAsc(run.getTenantId(), row.getId()).stream()
                        .map(EmployeePayRunLineResponse::from)
                        .toList();
        return new EmployeePayRunLinesResponse(employeeId, row.getComputationError(), rowLines);
    }

    @Override
    @Transactional
    public PayRunResponse approve(UUID id) {
        PayRun run = requireForUpdate(id);
        // D-144: refuse before approving when the month took entries after the compute read them.
        // Checked only once the status allows approval, so a wrong-status call keeps its own 409.
        run.getStatus().requireTransitionTo(PayRunStatus.APPROVED);
        PayRunStatus before = run.getStatus();
        Long changed = inputsSinceCompute(run);
        if (changed != null && changed > 0) {
            throw new PayRunInputsChangedException(changed);
        }
        run.approve(currentActor(), now());
        if (run.getRunType() == PayRunType.REGULAR) {
            // D-144 (founder 2026-11-23): a month is CLOSED once its run is approved - an entry for it
            // is refused from now on, where until now it still posted and asked for a recompute.
            payInputService.lock(run.getPeriod(), PayInputLockStage.CLOSED);
        }
        PayRun saved = payRuns.saveAndFlush(run);
        publishStatusChange(saved, before);
        // W-128.2: the approved month is now actual pay in the tax projection, for everyone the run pays.
        if (eventPublisher != null) {
            PayRunTaxEvents.publish(
                    eventPublisher,
                    saved,
                    employeePayRuns.findAllByTenantIdAndPayrunIdAndInclusionStatus(
                            saved.getTenantId(), saved.getId(), InclusionStatus.INCLUDED),
                    "approved");
        }
        log.info("Approved pay run {} for {} in tenant {}", saved.getId(), saved.getPeriod(), saved.getTenantId());
        return respond(saved, null);
    }

    @Override
    public PayRunResponse pay(UUID id, LocalDate paidOn) {
        Objects.requireNonNull(id, "id must not be null");
        if (paidOn == null) {
            throw new IllegalArgumentException("paid_on is required, as YYYY-MM-DD");
        }
        UUID tenantId = TenantContext.require();
        String actor = currentActor();
        Instant now = now();

        record PayCommitResult(PayRun run, List<EmployeePayRun> included) {}

        PayCommitResult result = Objects.requireNonNull(writeTransaction.execute(status -> {
            PayRun run = requireForUpdate(id);
            PayRunStatus before = run.getStatus();
            run.pay(paidOn, tenantToday(tenantId), actor, now);
            PayRun savedRun = payRuns.saveAndFlush(run);
            publishStatusChange(savedRun, before);
            List<EmployeePayRun> includedRows = employeePayRuns.findAllByTenantIdAndPayrunIdAndInclusionStatus(
                    tenantId, id, InclusionStatus.INCLUDED);
            return new PayCommitResult(savedRun, includedRows);
        }));

        int notifiedCount = sendPayslipNotifications(tenantId, result.run(), result.included());

        log.info(
                "Paid pay run {} for {} in tenant {}: {} notified",
                result.run().getId(),
                result.run().getPeriod(),
                tenantId,
                notifiedCount);
        return respond(result.run(), notifiedCount);
    }

    private int sendPayslipNotifications(UUID tenantId, PayRun run, List<EmployeePayRun> included) {
        if (notificationServices == null || payslipLinkService == null || included.isEmpty()) {
            return 0;
        }
        NotificationService notificationService = notificationServices.getIfAvailable();
        if (notificationService == null) {
            return 0;
        }
        DateTimeFormatter formatter = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);
        String periodStr = run.getPeriod().format(formatter);
        int count = 0;

        for (EmployeePayRun row : included) {
            try {
                Boolean success = writeTransaction.execute(status -> {
                    EmployeeResponse emp = employeeService.get(row.getEmployeeId());
                    String employeeName = formatEmployeeName(emp);
                    PayslipLinkService.SignedLink link = payslipLinkService.signedLink(row.getId(), Duration.ofDays(7));
                    List<UUID> notifIds = notificationService.compose(
                            NotificationEvent.PAYSLIP_READY,
                            row.getEmployeeId(),
                            Map.of(
                                    "employee_name", employeeName,
                                    "period", periodStr,
                                    "link", link.url()));
                    return notifIds != null && !notifIds.isEmpty();
                });
                if (Boolean.TRUE.equals(success)) {
                    count++;
                }
            } catch (Exception e) {
                log.warn(
                        "Failed to compose payslip notification for employee {} in pay run {}",
                        row.getEmployeeId(),
                        run.getId(),
                        e);
            }
        }
        return count;
    }

    private static String formatEmployeeName(EmployeeResponse emp) {
        String name = Stream.of(emp.firstName(), emp.middleName(), emp.lastName())
                .filter(part -> part != null && !part.isBlank())
                .collect(Collectors.joining(" "));
        return name.isBlank() ? emp.employeeNumber() : name;
    }

    /** Not {@code @Transactional}: materialise commits each instalment in its own transaction. */
    @Override
    public ScheduledEarningsRefreshResponse refreshScheduledEarnings(UUID id) {
        PayRun run = readTransaction.execute(status -> require(id));
        // DRAFT only: lock() locks the month's inputs, after which the ledger redirects any new row
        // to the next open month - the instalment would be marked paid here and land elsewhere.
        if (run.getRunType() != PayRunType.REGULAR || run.getStatus() != PayRunStatus.DRAFT) {
            throw new ScheduledEarningsRefreshRefusedException(id, run.getRunType(), run.getStatus());
        }
        int written = scheduledEarningService == null ? 0 : scheduledEarningService.materialise(run.getPeriod());
        log.info(
                "Refreshed scheduled earnings for pay run {} ({}) in tenant {}: {} written",
                run.getId(),
                run.getPeriod(),
                run.getTenantId(),
                written);
        return new ScheduledEarningsRefreshResponse(written);
    }

    private PayRun require(UUID id) {
        Objects.requireNonNull(id, "id must not be null");
        UUID tenantId = TenantContext.require();
        return payRuns.findByIdAndTenantId(id, tenantId).orElseThrow(() -> new PayRunNotFoundException(id));
    }

    /** For a status change: the row is locked, so a compute, a lock and a cancel take turns. */
    private PayRun requireForUpdate(UUID id) {
        Objects.requireNonNull(id, "id must not be null");
        UUID tenantId = TenantContext.require();
        return payRuns.findForUpdate(id, tenantId).orElseThrow(() -> new PayRunNotFoundException(id));
    }

    private static boolean violates(Throwable e, String constraint) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof ConstraintViolationException cve
                    && cve.getConstraintName() != null
                    && cve.getConstraintName().contains(constraint)) {
                return true;
            }
            if (t.getMessage() != null && t.getMessage().contains(constraint)) {
                return true;
            }
        }
        return false;
    }

    /** One run with its actors' names (D-79), read in one statement. */
    private PayRunResponse respond(PayRun run, Integer notified) {
        return PayRunResponse.from(run, notified, actorNames(List.of(run)));
    }

    /**
     * The display names of everyone these runs record as locking, cancelling, approving or paying them,
     * in one {@code core.user_account} read for the whole page (D-79), never one per row.
     */
    private Map<String, String> actorNames(List<PayRun> runs) {
        if (actorNameService == null || runs.isEmpty()) {
            return Map.of();
        }
        Set<String> actors = new LinkedHashSet<>();
        for (PayRun run : runs) {
            Stream.of(run.getLockedBy(), run.getCancelledBy(), run.getApprovedBy(), run.getPaidBy())
                    .filter(Objects::nonNull)
                    .forEach(actors::add);
        }
        Map<String, String> names = actors.isEmpty() ? Map.of() : actorNameService.displayNames(actors);
        return names != null ? names : Map.of();
    }

    private static String currentActor() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null
                || !auth.isAuthenticated()
                || auth.getName() == null
                || auth.getName().isBlank()) {
            return ACTOR_SYSTEM;
        }
        String name = auth.getName();
        return name.length() > ACTOR_MAX_LENGTH ? name.substring(0, ACTOR_MAX_LENGTH) : name;
    }
}
