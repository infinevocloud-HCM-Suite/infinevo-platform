package com.infinevo.payroll.tds;

import com.infinevo.core.employee.EmployeeService;
import com.infinevo.core.employee.detail.EmployeeIdentificationResponse;
import com.infinevo.core.employee.detail.EmployeeIdentificationService;
import com.infinevo.payroll.payrun.EmployeePayRunLineRepository;
import com.infinevo.payroll.payrun.PayRunRepository;
import com.infinevo.payroll.payrun.PayRunStatus;
import com.infinevo.payroll.payrun.PayRunType;
import com.infinevo.payroll.priorpayroll.PriorPayrollTaxQuery;
import com.infinevo.payroll.taxdeclaration.FinancialYear;
import com.infinevo.payroll.taxdeclaration.TaxDeclarationRules;
import com.infinevo.payroll.tds.exception.EmployeeTdsConflictException;
import com.infinevo.payroll.tds.exception.EmployeeTdsNotFoundException;
import com.infinevo.payroll.tds.exception.EmployeeTdsValidationException;
import com.infinevo.shared.tenant.TenantContext;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Implementation of {@link EmployeeTdsService} (W-36.1 §4).
 *
 * <p>Supersedes any existing active record before inserting a new active row. Replaces legacy
 * {@code EmployeePayRunServiceImpl.java:531-640} and {@code DefaultTdsCreationServiceImpl.java:71}.
 */
@Service
public class EmployeeTdsServiceImpl implements EmployeeTdsService {

    private static final Pattern PERIOD_PATTERN = Pattern.compile("^[0-9]{4}-(0[1-9]|1[0-2])$");

    /** A regular run in one of these is closed: it is never computed again, so no TDS line can reach it. */
    static final EnumSet<PayRunStatus> CLOSED_RUN_STATUSES =
            EnumSet.of(PayRunStatus.APPROVED, PayRunStatus.PAID, PayRunStatus.CANCELLED);

    private final EmployeeTdsRepository repository;
    private final EmployeePayRunLineRepository lineRepository;
    private final EmployeeService employeeService;
    private final PriorPayrollTaxQuery priorTax;
    private final PayRunRepository payRunRepository;
    private final EmployeeIdentificationService identificationService;
    private final Clock clock;

    /** The constructor Spring uses: the pay run repository finds the earliest open month (D-147). */
    @Autowired
    public EmployeeTdsServiceImpl(
            EmployeeTdsRepository repository,
            EmployeePayRunLineRepository lineRepository,
            EmployeeService employeeService,
            PriorPayrollTaxQuery priorTax,
            PayRunRepository payRunRepository,
            EmployeeIdentificationService identificationService,
            @Autowired(required = false) Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.lineRepository = Objects.requireNonNull(lineRepository, "lineRepository must not be null");
        this.employeeService = Objects.requireNonNull(employeeService, "employeeService must not be null");
        this.priorTax = Objects.requireNonNull(priorTax, "priorTax must not be null");
        this.payRunRepository = Objects.requireNonNull(payRunRepository, "payRunRepository must not be null");
        this.identificationService =
                Objects.requireNonNull(identificationService, "identificationService must not be null");
        this.clock = clock != null ? clock : TaxDeclarationRules.defaultClock();
    }

    public EmployeeTdsServiceImpl(
            EmployeeTdsRepository repository,
            EmployeePayRunLineRepository lineRepository,
            EmployeeService employeeService,
            PriorPayrollTaxQuery priorTax,
            PayRunRepository payRunRepository,
            EmployeeIdentificationService identificationService) {
        this(
                repository,
                lineRepository,
                employeeService,
                priorTax,
                payRunRepository,
                identificationService,
                TaxDeclarationRules.defaultClock());
    }

    @Override
    @Transactional
    public EmployeeTds record(UUID employeeId, String financialYear, TdsFigures figures) {
        return write(employeeId, financialYear, figures, true);
    }

    @Override
    @Transactional
    public EmployeeTds applySuggestion(UUID employeeId, String financialYear) {
        Objects.requireNonNull(employeeId, "employeeId must not be null");
        UUID tenantId = TenantContext.require();
        employeeService.get(employeeId);
        FinancialYear fy = validateAndParseFinancialYear(financialYear);
        EmployeeTds active = repository
                .findActiveForUpdate(tenantId, employeeId, fy.label())
                .filter(EmployeeTds::hasSuggestion)
                .orElseThrow(() -> new EmployeeTdsNotFoundException(
                        "No suggested TDS figure for employee " + employeeId + " in financial year " + fy.label()));
        // The suggestion becomes the active figure as the calculator would have written it: source
        // DECLARATION, from the current open month. The officer's row is superseded, as by any record.
        // The columns are NUMERIC(19,4); the figures were stored from two-place amounts, so scale 2 is exact.
        TdsFigures figures = new TdsFigures(
                active.getSuggestedRegime(),
                toAmount(active.getSuggestedAnnualGross()),
                toAmount(active.getSuggestedAnnualTaxableIncome()),
                toAmount(active.getSuggestedAnnualTax()),
                null,
                active.getSuggestedDeclarationId(),
                active.getSuggestedNote(),
                TdsSource.DECLARATION);
        return write(employeeId, fy.label(), figures, false);
    }

    @Override
    @Transactional
    public EmployeeTds clearSuggestion(UUID employeeId, String financialYear) {
        Objects.requireNonNull(employeeId, "employeeId must not be null");
        UUID tenantId = TenantContext.require();
        employeeService.get(employeeId);
        FinancialYear fy = validateAndParseFinancialYear(financialYear);
        EmployeeTds active = repository
                .findActiveForUpdate(tenantId, employeeId, fy.label())
                .orElseThrow(() -> new EmployeeTdsNotFoundException(employeeId, fy.label()));
        if (!active.hasSuggestion()) {
            return active;
        }
        active.clearSuggestion(Instant.now(clock).truncatedTo(ChronoUnit.MICROS), currentActor());
        return repository.saveAndFlush(active);
    }

    /**
     * Records the figures. With {@code keepOfficerFigure}, an automatic figure ({@code DECLARATION}) does
     * not replace an active figure an officer set: it is kept on that row as a suggestion (D-151).
     */
    private EmployeeTds write(UUID employeeId, String financialYear, TdsFigures figures, boolean keepOfficerFigure) {
        Objects.requireNonNull(employeeId, "employeeId must not be null");
        Objects.requireNonNull(figures, "figures must not be null");

        UUID tenantId = TenantContext.require();
        // Verifies the employee belongs to the bound tenant (throws EmployeeService.NotFoundException -> 404).
        employeeService.get(employeeId);

        FinancialYear fy = validateAndParseFinancialYear(financialYear);
        validateFigures(figures, fy);

        String effectiveFromPeriod = resolveEffectiveFromPeriod(tenantId, figures.effectiveFromPeriod(), fy);

        // Lock the active row so two concurrent PUTs supersede it one after the other; supersede and
        // flush so the unique partial index is cleared before the insert.
        Optional<EmployeeTds> existingActive = repository.findActiveForUpdate(tenantId, employeeId, fy.label());
        Instant now = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
        String actor = currentActor();

        if (existingActive.isPresent()) {
            EmployeeTds active = existingActive.get();
            if (keepOfficerFigure
                    && active.getSource() == TdsSource.OFFICER
                    && figures.source() == TdsSource.DECLARATION) {
                // D-151: the officer's figure stays and the pay run keeps using it; the officer sees this
                // one as a suggestion and applies or clears it.
                active.suggest(
                        figures.regime(),
                        figures.declarationId(),
                        figures.annualGross(),
                        figures.annualTaxableIncome(),
                        figures.annualTax(),
                        figures.note(),
                        now,
                        actor);
                return repository.saveAndFlush(active);
            }
            active.supersede(now, actor);
            repository.saveAndFlush(active);
        }

        EmployeeTds newRecord = new EmployeeTds(
                tenantId,
                employeeId,
                fy.label(),
                figures.regime(),
                figures.source(),
                figures.declarationId(),
                figures.annualGross(),
                figures.annualTaxableIncome(),
                figures.annualTax(),
                effectiveFromPeriod,
                figures.note(),
                actor,
                now);

        try {
            return repository.saveAndFlush(newRecord);
        } catch (DataIntegrityViolationException e) {
            // Two first records for the same year at once: nothing to lock, so the index decides (409).
            throw new EmployeeTdsConflictException(employeeId, fy.label());
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<EmployeeTds> active(UUID employeeId, String financialYear) {
        Objects.requireNonNull(employeeId, "employeeId must not be null");
        UUID tenantId = TenantContext.require();
        FinancialYear fy = validateAndParseFinancialYear(financialYear);
        return repository.findActive(tenantId, employeeId, fy.label());
    }

    @Override
    @Transactional(readOnly = true)
    public List<EmployeeTds> history(UUID employeeId, String financialYear) {
        Objects.requireNonNull(employeeId, "employeeId must not be null");
        UUID tenantId = TenantContext.require();
        FinancialYear fy = validateAndParseFinancialYear(financialYear);
        employeeService.get(employeeId);
        return repository.findByTenantIdAndEmployeeIdAndFinancialYearOrderByCreatedAtDesc(
                tenantId, employeeId, fy.label());
    }

    @Override
    @Transactional(readOnly = true)
    public BigDecimal yearToDate(UUID employeeId, String financialYear) {
        Objects.requireNonNull(employeeId, "employeeId must not be null");
        UUID tenantId = TenantContext.require();
        FinancialYear fy = validateAndParseFinancialYear(financialYear);
        String periodFrom = String.format("%04d-04", fy.startYear());
        String periodTo = String.format("%04d-03", fy.endYear());
        // W-38.2: the same imported total the tax line counts, so the screen and the line agree.
        return lineRepository
                .sumTaxLines(tenantId, employeeId, periodFrom, periodTo, null)
                .add(priorTax.total(tenantId, employeeId, fy));
    }

    @Override
    @Transactional(readOnly = true)
    public TdsSpread spread(EmployeeTds record, BigDecimal deductedSoFar) {
        Objects.requireNonNull(record, "record must not be null");
        FinancialYear fy = validateAndParseFinancialYear(record.getFinancialYear());
        YearMonth effectiveFrom = YearMonth.parse(record.getEffectiveFromPeriod());
        YearMonth fyStart = YearMonth.of(fy.startYear(), 4);
        YearMonth march = YearMonth.of(fy.endYear(), 3);
        YearMonth from = effectiveFrom.isAfter(fyStart) ? effectiveFrom : fyStart;

        // W-125.4: the tax spread is the pay run's - at least 20% of taxable income with no valid PAN.
        BigDecimal annualTax = record.getAnnualTax();
        boolean panValid = annualTax.signum() <= 0 || panValid(record.getEmployeeId());
        BigDecimal target = NoPanFloor.target(annualTax, record.getAnnualTaxableIncome(), panValid);
        boolean floored = target.compareTo(annualTax) > 0;

        // The next regular run covers the first month whose run has not been computed, approved or paid:
        // a month already computed is in deductedSoFar, so it is not a month left to spread over.
        Set<String> counted = new HashSet<>(
                payRunRepository.findCountedRegularPeriods(TenantContext.require(), from.toString(), march.toString()));
        for (YearMonth month = from; !month.isAfter(march); month = month.plusMonths(1)) {
            if (!counted.contains(month.toString())) {
                return TdsSpread.of(target, floored, deductedSoFar, effectiveFrom, month, fy);
            }
        }
        return TdsSpread.yearDone(target, floored, deductedSoFar);
    }

    /** W-125.4: the PAN on the employee's identification section, checked as the Form 138 file checks it. */
    private boolean panValid(UUID employeeId) {
        return PanCheck.valid(identificationService
                .find(employeeId)
                .map(EmployeeIdentificationResponse::panNumber)
                .orElse(null));
    }

    private FinancialYear validateAndParseFinancialYear(String financialYear) {
        if (financialYear == null || financialYear.isBlank()) {
            throw new EmployeeTdsValidationException("Financial year must not be null or blank");
        }
        try {
            return FinancialYear.parse(financialYear);
        } catch (IllegalArgumentException e) {
            throw new EmployeeTdsValidationException(e.getMessage());
        }
    }

    private void validateFigures(TdsFigures figures, FinancialYear fy) {
        if (figures.regime() == null) {
            throw new EmployeeTdsValidationException("Tax regime must not be null");
        }
        if (figures.annualTax() == null || figures.annualTax().compareTo(BigDecimal.ZERO) < 0) {
            throw new EmployeeTdsValidationException("Annual tax must be non-negative");
        }
        if (figures.annualGross() == null || figures.annualGross().compareTo(BigDecimal.ZERO) < 0) {
            throw new EmployeeTdsValidationException("Annual gross must be non-negative");
        }
        if (figures.annualTaxableIncome() == null
                || figures.annualTaxableIncome().compareTo(BigDecimal.ZERO) < 0) {
            throw new EmployeeTdsValidationException("Annual taxable income must be non-negative");
        }
        if (figures.annualTaxableIncome().compareTo(figures.annualGross()) > 0) {
            throw new EmployeeTdsValidationException("Annual taxable income cannot exceed annual gross: "
                    + figures.annualTaxableIncome() + " > " + figures.annualGross());
        }
        if (figures.annualTax().scale() > 2) {
            throw new EmployeeTdsValidationException("Annual tax scale must be at most 2");
        }
        if (figures.annualGross().scale() > 2) {
            throw new EmployeeTdsValidationException("Annual gross scale must be at most 2");
        }
        if (figures.annualTaxableIncome().scale() > 2) {
            throw new EmployeeTdsValidationException("Annual taxable income scale must be at most 2");
        }

        if (figures.effectiveFromPeriod() != null
                && !figures.effectiveFromPeriod().isBlank()) {
            String eff = figures.effectiveFromPeriod().trim();
            if (!PERIOD_PATTERN.matcher(eff).matches()) {
                throw new EmployeeTdsValidationException("effective_from_period must match YYYY-MM: " + eff);
            }
            YearMonth effMonth;
            try {
                effMonth = YearMonth.parse(eff);
            } catch (DateTimeParseException e) {
                throw new EmployeeTdsValidationException("Invalid effective_from_period: " + eff);
            }
            YearMonth fyStart = YearMonth.of(fy.startYear(), 4);
            YearMonth fyEnd = YearMonth.of(fy.endYear(), 3);
            if (effMonth.isBefore(fyStart) || effMonth.isAfter(fyEnd)) {
                throw new EmployeeTdsValidationException(
                        "effective_from_period " + eff + " is outside financial year " + fy.label());
            }
        }
    }

    /**
     * The month a new record takes effect when none is given (W-36.1 §4, D-147).
     *
     * <p>The current month, clamped to the financial year, unless an earlier month of the year still has a
     * regular run that is open (not approved, paid or cancelled): then that earliest open month, so its run
     * gets a TDS line when it is computed again. Months with no run, and closed runs, are left alone. Starting
     * earlier cannot deduct twice: the tax line spreads the annual tax less every TDS line already written
     * this year ({@code TaxLineContributor}), whichever record wrote it.
     */
    private String resolveEffectiveFromPeriod(UUID tenantId, String givenPeriod, FinancialYear fy) {
        if (givenPeriod != null && !givenPeriod.isBlank()) {
            return givenPeriod.trim();
        }
        // Payroll months are Indian months, whatever zone the injected clock carries (§4).
        YearMonth currentMonth = YearMonth.now(clock.withZone(TaxDeclarationRules.ZONE));
        YearMonth fyStart = YearMonth.of(fy.startYear(), 4);
        YearMonth fyEnd = YearMonth.of(fy.endYear(), 3);
        YearMonth floor;
        if (currentMonth.isBefore(fyStart)) {
            floor = fyStart;
        } else if (currentMonth.isAfter(fyEnd)) {
            floor = fyEnd;
        } else {
            floor = currentMonth;
        }
        if (!floor.isAfter(fyStart)) {
            return floor.toString();
        }
        Optional<String> earliestOpen = payRunRepository.findEarliestOpenPeriod(
                tenantId,
                PayRunType.REGULAR,
                CLOSED_RUN_STATUSES,
                fyStart.toString(),
                floor.minusMonths(1).toString());
        return earliestOpen.filter(p -> PERIOD_PATTERN.matcher(p).matches()).orElse(floor.toString());
    }

    private static BigDecimal toAmount(BigDecimal stored) {
        return stored.setScale(2, RoundingMode.HALF_UP);
    }

    private static String currentActor() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null
                || !auth.isAuthenticated()
                || auth.getName() == null
                || auth.getName().isBlank()) {
            return "system";
        }
        return auth.getName();
    }
}
