package com.infinevo.payroll.taxcalc;

import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.core.employee.detail.EmployeePersonalService;
import com.infinevo.core.org.WorkLocationResponse;
import com.infinevo.core.org.WorkLocationService;
import com.infinevo.payroll.component.Earning;
import com.infinevo.payroll.component.EarningRepository;
import com.infinevo.payroll.payrun.EmployeePayRunLineRepository;
import com.infinevo.payroll.payrun.PayRunType;
import com.infinevo.payroll.payrun.TaxableEarningsRow;
import com.infinevo.payroll.proof.ProofSourceKind;
import com.infinevo.payroll.salary.EmployeeSalaryService;
import com.infinevo.payroll.salary.SalaryNotFoundException;
import com.infinevo.payroll.salary.SalaryVersionResponse;
import com.infinevo.payroll.scheduled.ScheduledEarning;
import com.infinevo.payroll.scheduled.ScheduledEarningInstalments;
import com.infinevo.payroll.scheduled.ScheduledEarningRepository;
import com.infinevo.payroll.scheduled.ScheduledEarningStatus;
import com.infinevo.payroll.statutory.lines.CtcEpfComponent;
import com.infinevo.payroll.statutory.lines.CtcEpfComponentRepository;
import com.infinevo.payroll.statutory.lines.SalaryStatutoryItemResponse;
import com.infinevo.payroll.statutory.lines.StatutoryComponentCode;
import com.infinevo.payroll.statutory.pt.ProfessionalTaxService;
import com.infinevo.payroll.taxcalc.engine.ChapterViaDeductions.DeclaredItem;
import com.infinevo.payroll.taxcalc.engine.HraExemption.HraMonthSalary;
import com.infinevo.payroll.taxcalc.engine.SalaryProjection;
import com.infinevo.payroll.taxcalc.model.MonthProjection;
import com.infinevo.payroll.taxcalc.model.SalaryProjectionResult;
import com.infinevo.payroll.taxcalc.model.TaxInput;
import com.infinevo.payroll.taxdeclaration.EmployeeInvestmentDeclaration;
import com.infinevo.payroll.taxdeclaration.FinancialYear;
import com.infinevo.payroll.taxdeclaration.TaxDeclarationService;
import com.infinevo.payroll.taxdeclaration.deductions.EmployeeInvPreTaxDeduction;
import com.infinevo.payroll.taxdeclaration.deductions.EmployeeInvPreTaxDeductionRepository;
import com.infinevo.payroll.taxdeclaration.deductions.EmployeeInvPrevEmployment;
import com.infinevo.payroll.taxdeclaration.deductions.EmployeeInvPrevEmploymentRepository;
import com.infinevo.payroll.taxdeclaration.deductions.EmployeeInvSection6A;
import com.infinevo.payroll.taxdeclaration.deductions.EmployeeInvSection6ARepository;
import com.infinevo.payroll.taxdeclaration.deductions.PreTaxDeductionKind;
import com.infinevo.payroll.taxdeclaration.deductions.PrevEmploymentKind;
import com.infinevo.payroll.taxdeclaration.deductions.Section6AItemReader;
import com.infinevo.payroll.taxdeclaration.housing.EmployeeInvHomeLoan;
import com.infinevo.payroll.taxdeclaration.housing.EmployeeInvHomeLoanRepository;
import com.infinevo.payroll.taxdeclaration.housing.EmployeeInvHouseRent;
import com.infinevo.payroll.taxdeclaration.housing.EmployeeInvHouseRentRepository;
import com.infinevo.payroll.taxdeclaration.housing.EmployeeInvLetOutProperty;
import com.infinevo.payroll.taxdeclaration.housing.EmployeeInvLetOutPropertyRepository;
import com.infinevo.payroll.taxdeclaration.summary.EmployeeInvOtherIncome;
import com.infinevo.payroll.taxdeclaration.summary.EmployeeInvOtherIncomeRepository;
import com.infinevo.shared.money.Money;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Gathers and aggregates all input needed for tax calculation across employee, salary, and
 * declaration tables (W-33.1 spec § 3, § 4, W-33.2 spec § 3).
 */
@Component
public class TaxInputAssembler {

    private final TaxDeclarationService declarationService;
    private final EmployeeService employeeService;
    private final EmployeePersonalService employeePersonalService;
    private final EmployeeSalaryService employeeSalaryService;
    private final EarningRepository earningRepository;
    private final EmployeeInvPrevEmploymentRepository prevEmploymentRepository;
    private final EmployeeInvHouseRentRepository houseRentRepository;
    private final EmployeeInvHomeLoanRepository homeLoanRepository;
    private final EmployeeInvLetOutPropertyRepository letOutPropertyRepository;
    private final EmployeeInvSection6ARepository section6ARepository;
    private final EmployeeInvPreTaxDeductionRepository preTaxDeductionRepository;
    private final EmployeeInvOtherIncomeRepository otherIncomeRepository;
    private final Section6AItemReader section6AItemReader;
    private final ProfessionalTaxService professionalTaxService;
    private final WorkLocationService workLocationService;
    private final CtcEpfComponentRepository ctcEpfComponentRepository;
    /** Verified proof figures in place of declared ones (W-34.2); {@code null} where no proof feature is wired. */
    private final ProofAdjustment proofAdjustment;
    /** What pay runs paid (W-128.1); {@code null} where not wired, and then every month is projected. */
    private final EmployeePayRunLineRepository payRunLineRepository;
    /** One-time pay planned for later months (W-128.1); {@code null} where not wired. */
    private final ScheduledEarningRepository scheduledEarningRepository;
    /** The pay run's PF test (W-78.1); {@code null} where it is not wired, and then PF counts as before. */
    private PfApplicability pfApplicability;

    @Autowired(required = false)
    void setPfApplicability(PfApplicability pfApplicability) {
        this.pfApplicability = pfApplicability;
    }

    @Autowired
    public TaxInputAssembler(
            TaxDeclarationService declarationService,
            EmployeeService employeeService,
            EmployeePersonalService employeePersonalService,
            EmployeeSalaryService employeeSalaryService,
            EarningRepository earningRepository,
            EmployeeInvPrevEmploymentRepository prevEmploymentRepository,
            EmployeeInvHouseRentRepository houseRentRepository,
            EmployeeInvHomeLoanRepository homeLoanRepository,
            EmployeeInvLetOutPropertyRepository letOutPropertyRepository,
            EmployeeInvSection6ARepository section6ARepository,
            EmployeeInvPreTaxDeductionRepository preTaxDeductionRepository,
            EmployeeInvOtherIncomeRepository otherIncomeRepository,
            Section6AItemReader section6AItemReader,
            ObjectProvider<ProfessionalTaxService> professionalTaxServiceProvider,
            ObjectProvider<WorkLocationService> workLocationServiceProvider,
            ObjectProvider<CtcEpfComponentRepository> ctcEpfComponentRepositoryProvider,
            ObjectProvider<ProofAdjustment> proofAdjustmentProvider,
            EmployeePayRunLineRepository payRunLineRepository,
            ScheduledEarningRepository scheduledEarningRepository) {
        this(
                declarationService,
                employeeService,
                employeePersonalService,
                employeeSalaryService,
                earningRepository,
                prevEmploymentRepository,
                houseRentRepository,
                homeLoanRepository,
                letOutPropertyRepository,
                section6ARepository,
                preTaxDeductionRepository,
                otherIncomeRepository,
                section6AItemReader,
                professionalTaxServiceProvider != null ? professionalTaxServiceProvider.getIfAvailable() : null,
                workLocationServiceProvider != null ? workLocationServiceProvider.getIfAvailable() : null,
                ctcEpfComponentRepositoryProvider != null ? ctcEpfComponentRepositoryProvider.getIfAvailable() : null,
                proofAdjustmentProvider != null ? proofAdjustmentProvider.getIfAvailable() : null,
                payRunLineRepository,
                scheduledEarningRepository);
    }

    public TaxInputAssembler(
            TaxDeclarationService declarationService,
            EmployeeService employeeService,
            EmployeePersonalService employeePersonalService,
            EmployeeSalaryService employeeSalaryService,
            EarningRepository earningRepository,
            EmployeeInvPrevEmploymentRepository prevEmploymentRepository,
            EmployeeInvHouseRentRepository houseRentRepository,
            EmployeeInvHomeLoanRepository homeLoanRepository,
            EmployeeInvLetOutPropertyRepository letOutPropertyRepository,
            EmployeeInvSection6ARepository section6ARepository,
            EmployeeInvPreTaxDeductionRepository preTaxDeductionRepository,
            EmployeeInvOtherIncomeRepository otherIncomeRepository,
            Section6AItemReader section6AItemReader,
            ProfessionalTaxService professionalTaxService,
            WorkLocationService workLocationService,
            CtcEpfComponentRepository ctcEpfComponentRepository) {
        this(
                declarationService,
                employeeService,
                employeePersonalService,
                employeeSalaryService,
                earningRepository,
                prevEmploymentRepository,
                houseRentRepository,
                homeLoanRepository,
                letOutPropertyRepository,
                section6ARepository,
                preTaxDeductionRepository,
                otherIncomeRepository,
                section6AItemReader,
                professionalTaxService,
                workLocationService,
                ctcEpfComponentRepository,
                null);
    }

    public TaxInputAssembler(
            TaxDeclarationService declarationService,
            EmployeeService employeeService,
            EmployeePersonalService employeePersonalService,
            EmployeeSalaryService employeeSalaryService,
            EarningRepository earningRepository,
            EmployeeInvPrevEmploymentRepository prevEmploymentRepository,
            EmployeeInvHouseRentRepository houseRentRepository,
            EmployeeInvHomeLoanRepository homeLoanRepository,
            EmployeeInvLetOutPropertyRepository letOutPropertyRepository,
            EmployeeInvSection6ARepository section6ARepository,
            EmployeeInvPreTaxDeductionRepository preTaxDeductionRepository,
            EmployeeInvOtherIncomeRepository otherIncomeRepository,
            Section6AItemReader section6AItemReader,
            ProfessionalTaxService professionalTaxService,
            WorkLocationService workLocationService,
            CtcEpfComponentRepository ctcEpfComponentRepository,
            ProofAdjustment proofAdjustment) {
        this(
                declarationService,
                employeeService,
                employeePersonalService,
                employeeSalaryService,
                earningRepository,
                prevEmploymentRepository,
                houseRentRepository,
                homeLoanRepository,
                letOutPropertyRepository,
                section6ARepository,
                preTaxDeductionRepository,
                otherIncomeRepository,
                section6AItemReader,
                professionalTaxService,
                workLocationService,
                ctcEpfComponentRepository,
                proofAdjustment,
                null,
                null);
    }

    public TaxInputAssembler(
            TaxDeclarationService declarationService,
            EmployeeService employeeService,
            EmployeePersonalService employeePersonalService,
            EmployeeSalaryService employeeSalaryService,
            EarningRepository earningRepository,
            EmployeeInvPrevEmploymentRepository prevEmploymentRepository,
            EmployeeInvHouseRentRepository houseRentRepository,
            EmployeeInvHomeLoanRepository homeLoanRepository,
            EmployeeInvLetOutPropertyRepository letOutPropertyRepository,
            EmployeeInvSection6ARepository section6ARepository,
            EmployeeInvPreTaxDeductionRepository preTaxDeductionRepository,
            EmployeeInvOtherIncomeRepository otherIncomeRepository,
            Section6AItemReader section6AItemReader,
            ProfessionalTaxService professionalTaxService,
            WorkLocationService workLocationService,
            CtcEpfComponentRepository ctcEpfComponentRepository,
            ProofAdjustment proofAdjustment,
            EmployeePayRunLineRepository payRunLineRepository,
            ScheduledEarningRepository scheduledEarningRepository) {
        this.declarationService = Objects.requireNonNull(declarationService, "declarationService must not be null");
        this.employeeService = Objects.requireNonNull(employeeService, "employeeService must not be null");
        this.employeePersonalService =
                Objects.requireNonNull(employeePersonalService, "employeePersonalService must not be null");
        this.employeeSalaryService =
                Objects.requireNonNull(employeeSalaryService, "employeeSalaryService must not be null");
        this.earningRepository = Objects.requireNonNull(earningRepository, "earningRepository must not be null");
        this.prevEmploymentRepository =
                Objects.requireNonNull(prevEmploymentRepository, "prevEmploymentRepository must not be null");
        this.houseRentRepository = Objects.requireNonNull(houseRentRepository, "houseRentRepository must not be null");
        this.homeLoanRepository = Objects.requireNonNull(homeLoanRepository, "homeLoanRepository must not be null");
        this.letOutPropertyRepository =
                Objects.requireNonNull(letOutPropertyRepository, "letOutPropertyRepository must not be null");
        this.section6ARepository = Objects.requireNonNull(section6ARepository, "section6ARepository must not be null");
        this.preTaxDeductionRepository =
                Objects.requireNonNull(preTaxDeductionRepository, "preTaxDeductionRepository must not be null");
        this.otherIncomeRepository =
                Objects.requireNonNull(otherIncomeRepository, "otherIncomeRepository must not be null");
        this.section6AItemReader = Objects.requireNonNull(section6AItemReader, "section6AItemReader must not be null");
        this.professionalTaxService = professionalTaxService;
        this.workLocationService = workLocationService;
        this.ctcEpfComponentRepository = ctcEpfComponentRepository;
        this.proofAdjustment = proofAdjustment;
        this.payRunLineRepository = payRunLineRepository;
        this.scheduledEarningRepository = scheduledEarningRepository;
    }

    public TaxInputAssembler(
            TaxDeclarationService declarationService,
            EmployeeService employeeService,
            EmployeePersonalService employeePersonalService,
            EmployeeSalaryService employeeSalaryService,
            EarningRepository earningRepository,
            EmployeeInvPrevEmploymentRepository prevEmploymentRepository,
            EmployeeInvHouseRentRepository houseRentRepository,
            EmployeeInvHomeLoanRepository homeLoanRepository,
            EmployeeInvLetOutPropertyRepository letOutPropertyRepository,
            EmployeeInvSection6ARepository section6ARepository,
            EmployeeInvPreTaxDeductionRepository preTaxDeductionRepository,
            EmployeeInvOtherIncomeRepository otherIncomeRepository,
            Section6AItemReader section6AItemReader) {
        this(
                declarationService,
                employeeService,
                employeePersonalService,
                employeeSalaryService,
                earningRepository,
                prevEmploymentRepository,
                houseRentRepository,
                homeLoanRepository,
                letOutPropertyRepository,
                section6ARepository,
                preTaxDeductionRepository,
                otherIncomeRepository,
                section6AItemReader,
                (ProfessionalTaxService) null,
                null,
                (CtcEpfComponentRepository) null);
    }

    /**
     * Gathers inputs for the given employee and financial year in the given tenant.
     *
     * @param tenantId tenant identifier
     * @param employeeId employee identifier
     * @param fy the financial year
     * @return assembled {@link TaxInput}
     */
    public TaxInput assemble(UUID tenantId, UUID employeeId, FinancialYear fy) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(employeeId, "employeeId must not be null");
        Objects.requireNonNull(fy, "fy must not be null");

        Optional<EmployeeInvestmentDeclaration> declOpt = declarationService.find(employeeId, fy.label());
        UUID declarationId = declOpt.map(EmployeeInvestmentDeclaration::getId).orElse(null);
        EmployeeResponse employee = employeeService.get(employeeId);
        // W-34.2: an APPROVED proof's verified figures replace the declared ones line by line; otherwise none.
        ProofAdjustment.Approved approved = proofAdjustment != null && declOpt.isPresent()
                ? proofAdjustment.approved(tenantId, declOpt.get())
                : null;

        LocalDate dateOfJoining = employee.dateOfJoining();
        // D-154: the system read, not get(): get() checks the caller's core.employee.read, and the automatic
        // recalculation runs on the taxRecalc pool with no user. No personal section or no date: general category.
        LocalDate dateOfBirth = employeePersonalService.dateOfBirth(employeeId).orElse(null);

        AgeCategory ageCategory = AgeCategory.at(dateOfBirth, fy.end());

        // Preload tenant earnings once to avoid N+1 queries across months and components
        Map<UUID, Earning> earningsById = new HashMap<>();
        List<Earning> tenantEarnings = earningRepository.findAllByTenantIdAndDeletedFalse(tenantId);
        if (tenantEarnings != null) {
            for (Earning earning : tenantEarnings) {
                if (earning != null && earning.getId() != null) {
                    earningsById.put(earning.getId(), earning);
                }
            }
        }

        // Cache salary versions by lookup date so versionInForce is not called twice for the same date. The
        // version each month actually used is carried on its MonthProjection; nothing reads this cache by key.
        // B-1 fix: SalaryNotFoundException (no version on the 1st of a month — e.g. mid-month joiner whose
        // effectiveFrom is after the 1st) is caught here and mapped to null. SalaryProjection.annual() already
        // handles null/cancelled versions as zero-salary months, producing a 200 instead of a 500.
        Map<LocalDate, SalaryVersionResponse> versionCache = new HashMap<>();

        // W-128.1: months already run count what they paid; later months add the one-time pay planned for them.
        PaidMonths paid = paidMonths(tenantId, employeeId, fy);
        Map<YearMonth, List<SalaryProjection.Extra>> extras =
                scheduledExtras(tenantId, employeeId, fy, paid.bySalaryRun(), earningsById);
        paid.offCycleOnly().forEach((month, amount) -> extras.computeIfAbsent(month, m -> new ArrayList<>())
                .add(new SalaryProjection.Extra(
                        "Off-cycle run " + amount.toAmount().toPlainString(), amount)));

        SalaryProjectionResult salaryResult = SalaryProjection.annual(
                fy,
                dateOfJoining,
                date -> versionCache.computeIfAbsent(date, d -> {
                    try {
                        return employeeSalaryService.versionInForce(tenantId, employeeId, d);
                    } catch (SalaryNotFoundException e) {
                        try {
                            LocalDate endOfMonth = YearMonth.from(d).atEndOfMonth();
                            if (!endOfMonth.equals(d)) {
                                return employeeSalaryService.versionInForce(tenantId, employeeId, endOfMonth);
                            }
                        } catch (SalaryNotFoundException ignored) {
                        }
                        return null;
                    }
                }),
                componentId -> resolveEarning(tenantId, componentId, earningsById)
                        .map(Earning::isTaxable)
                        .orElse(false),
                month -> Optional.ofNullable(paid.bySalaryRun().get(month)),
                month -> extras.getOrDefault(month, List.of()));

        List<EmployeeInvPrevEmployment> prevEmploymentRows = declarationId != null
                ? prevEmploymentRepository.findByTenantIdAndDeclarationId(tenantId, declarationId)
                : List.of();

        Map<PrevEmploymentKind, Money> prevEmploymentMap = new EnumMap<>(PrevEmploymentKind.class);
        for (EmployeeInvPrevEmployment row : prevEmploymentRows) {
            Money current = prevEmploymentMap.getOrDefault(row.getKind(), Money.ZERO);
            BigDecimal amount = approved != null
                    ? approved.amount(ProofSourceKind.PREV_EMPLOYMENT, row.getId(), row.getAmount())
                    : row.getAmount();
            prevEmploymentMap.put(row.getKind(), current.add(Money.of(amount)));
        }

        // Housing records
        List<EmployeeInvHouseRent> houseRentRows = declarationId != null
                ? houseRentRepository.findByTenantIdAndDeclarationIdOrderByFromMonthAsc(tenantId, declarationId)
                : List.of();
        List<EmployeeInvHomeLoan> homeLoanRows = declarationId != null
                ? homeLoanRepository.findByTenantIdAndDeclarationId(tenantId, declarationId)
                : List.of();
        List<EmployeeInvLetOutProperty> letOutRows = declarationId != null
                ? letOutPropertyRepository.findByTenantIdAndDeclarationId(tenantId, declarationId)
                : List.of();
        if (approved != null) {
            houseRentRows = approved.houseRent(houseRentRows);
            homeLoanRows = approved.homeLoans(homeLoanRows);
            letOutRows = approved.letOutProperties(letOutRows);
        }

        // Section 6A items
        List<EmployeeInvSection6A> sec6aRows = declarationId != null
                ? section6ARepository.findByTenantIdAndDeclarationId(tenantId, declarationId)
                : List.of();
        List<DeclaredItem> declaredItems = new ArrayList<>();
        for (EmployeeInvSection6A row : sec6aRows) {
            var item = section6AItemReader.require(row.getSection6aItemId());
            Money maxLimit = item.maxLimit() != null ? Money.of(item.maxLimit()) : null;
            BigDecimal amount = approved != null
                    ? approved.amount(ProofSourceKind.SECTION_6A, row.getId(), row.getAmount())
                    : row.getAmount();
            declaredItems.add(new DeclaredItem(
                    item.sectionCode(), item.name(), item.categoryGroupCode(), Money.of(amount), maxLimit));
        }

        // Pre-tax deductions
        List<EmployeeInvPreTaxDeduction> preTaxRows = declarationId != null
                ? preTaxDeductionRepository.findByTenantIdAndDeclarationId(tenantId, declarationId)
                : List.of();
        Map<PreTaxDeductionKind, Money> preTaxMap = new EnumMap<>(PreTaxDeductionKind.class);
        for (EmployeeInvPreTaxDeduction row : preTaxRows) {
            Money current = preTaxMap.getOrDefault(row.getKind(), Money.ZERO);
            preTaxMap.put(row.getKind(), current.add(Money.of(row.getAmount())));
        }

        // Other income
        List<EmployeeInvOtherIncome> otherIncomeRows = declarationId != null
                ? otherIncomeRepository.findByTenantIdAndDeclarationId(tenantId, declarationId)
                : List.of();

        // Resolve employee work location stateCode once for Professional Tax resolution
        String stateCode = resolveEmployeeStateCode(employee);

        // Reuse projected months to derive HRA monthly Basic/HRA, structure EPF, and structure PT
        List<HraMonthSalary> hraSalaries = new ArrayList<>();
        boolean hasStructureEpf = false;
        Money epfTotal = Money.ZERO;
        boolean hasStructurePt = false;
        Money ptTotal = Money.ZERO;
        Map<UUID, Optional<Money>> epfMonthlyByVersionId = new HashMap<>();
        // W-78.1: from this month on, the salary's employee PF counts only while the pay run would
        // deduct it (company EPF on, employee ticked). Months already past keep the salary's PF.
        boolean pfDeductedNow = pfApplicability == null || pfApplicability.applies(tenantId, employeeId);
        YearMonth thisMonth = YearMonth.now(ZoneOffset.UTC);

        for (MonthProjection mp : salaryResult.months()) {
            YearMonth currentYm = mp.month();
            // Use exactly the version the projection used for this month. Re-deriving a lookup key here
            // (e.g. the 1st of the month) misses a mid-month joiner's version, resolved as of dateOfJoining,
            // and silently drops that month's Basic/HRA, EPF and PT while its salary is still counted.
            SalaryVersionResponse version = mp.version();
            Money basic = Money.ZERO;
            Money hra = Money.ZERO;

            if (version != null && !version.cancelled()) {
                if (version.earnings() != null) {
                    for (var item : version.earnings()) {
                        if (item.enabled()) {
                            // B-2 fix: resolve the Earning to check isTaxable before accumulating Basic or HRA.
                            // SalaryProjection.annual() only sums taxable earnings into the salary projection;
                            // the HRA exemption must be computed on the same taxable Basic/HRA slice, otherwise
                            // a non-taxable HRA is deducted from a salary figure that never included it.
                            Optional<Earning> earning = resolveEarning(tenantId, item.componentId(), earningsById);
                            boolean taxable = earning.map(Earning::isTaxable).orElse(false);
                            String code = item.componentCode();
                            String earningType =
                                    earning.map(Earning::getEarningType).orElse("");
                            BigDecimal amt = item.monthlyAmount();
                            if (amt != null && taxable) {
                                if (EarningKinds.isBasic(code, earningType)) {
                                    basic = basic.add(Money.of(amt));
                                }
                                if (EarningKinds.isHra(code, earningType)) {
                                    hra = hra.add(Money.of(amt));
                                }
                            }
                        }
                    }
                }

                Optional<Money> monthlyEpf = pfDeductedNow || currentYm.isBefore(thisMonth)
                        ? resolveMonthlyEpf(tenantId, version, epfMonthlyByVersionId)
                        : Optional.empty();
                if (monthlyEpf.isPresent()) {
                    hasStructureEpf = true;
                    epfTotal = epfTotal.add(monthlyEpf.get());
                }

                if (professionalTaxService != null && stateCode != null && !stateCode.isBlank()) {
                    Money monthlyPt = professionalTaxService.resolve(
                            tenantId, stateCode, mp.taxableSalary(), employee.gender(), currentYm.atEndOfMonth());
                    if (monthlyPt != null) {
                        hasStructurePt = true;
                        ptTotal = ptTotal.add(monthlyPt);
                    }
                }
            }

            hraSalaries.add(new HraMonthSalary(currentYm, basic, hra));
        }

        Optional<Money> structureEpf = hasStructureEpf ? Optional.of(epfTotal) : Optional.empty();
        Optional<Money> structurePt = hasStructurePt ? Optional.of(ptTotal) : Optional.empty();

        return new TaxInput(
                employeeId,
                declarationId,
                salaryResult,
                prevEmploymentMap,
                ageCategory,
                declOpt.map(EmployeeInvestmentDeclaration::isStayingInRentedHouse)
                        .orElse(false),
                declOpt.map(EmployeeInvestmentDeclaration::isRepayingSelfOccupiedLoan)
                        .orElse(false),
                declOpt.map(EmployeeInvestmentDeclaration::hasLetOutProperty).orElse(false),
                houseRentRows,
                homeLoanRows,
                letOutRows,
                declaredItems,
                preTaxMap,
                otherIncomeRows,
                structureEpf,
                structurePt,
                hraSalaries);
    }

    /**
     * What the year's runs paid (W-128.1).
     *
     * @param bySalaryRun months with a regular run: its taxable earnings plus those of the month's
     *     off-cycle runs, which is the month's whole figure
     * @param offCycleOnly months with an off-cycle run but no regular run yet: that pay comes on top of the
     *     salary still to be paid, and must not stand in for it
     */
    private record PaidMonths(Map<YearMonth, Money> bySalaryRun, Map<YearMonth, Money> offCycleOnly) {}

    private PaidMonths paidMonths(UUID tenantId, UUID employeeId, FinancialYear fy) {
        Map<YearMonth, Money> regular = new TreeMap<>();
        Map<YearMonth, Money> offCycle = new TreeMap<>();
        if (payRunLineRepository != null) {
            List<TaxableEarningsRow> rows = payRunLineRepository.taxableEarningsByPeriod(
                    tenantId,
                    employeeId,
                    YearMonth.from(fy.start()).toString(),
                    YearMonth.from(fy.end()).toString());
            for (TaxableEarningsRow row : rows) {
                // A final settlement's pay is left out: SettlementTaxCalculator adds it to this projection itself.
                if (row.runType() == PayRunType.REGULAR) {
                    regular.merge(YearMonth.parse(row.period()), Money.of(row.amount()), Money::add);
                } else if (row.runType() == PayRunType.OFF_CYCLE) {
                    offCycle.merge(YearMonth.parse(row.period()), Money.of(row.amount()), Money::add);
                }
            }
        }
        regular.replaceAll((month, amount) -> amount.add(offCycle.getOrDefault(month, Money.ZERO)));
        offCycle.keySet().removeAll(regular.keySet());
        return new PaidMonths(regular, offCycle);
    }

    /** The taxable scheduled earning instalments due in the year's months that have no regular run yet. */
    private Map<YearMonth, List<SalaryProjection.Extra>> scheduledExtras(
            UUID tenantId,
            UUID employeeId,
            FinancialYear fy,
            Map<YearMonth, Money> bySalaryRun,
            Map<UUID, Earning> earningsById) {
        Map<YearMonth, List<SalaryProjection.Extra>> extras = new TreeMap<>();
        if (scheduledEarningRepository == null) {
            return extras;
        }
        Optional<YearMonth> lastRun = bySalaryRun.keySet().stream().max(YearMonth::compareTo);
        for (ScheduledEarning row :
                scheduledEarningRepository.findByTenantIdAndEmployeeIdOrderByFirstPeriodDescCreatedAtDesc(
                        tenantId, employeeId)) {
            Optional<Earning> earning =
                    resolveEarning(tenantId, row.getEarningId(), earningsById).filter(Earning::isTaxable);
            if (earning.isEmpty()) {
                continue;
            }
            // Creating a run turns the month's instalment into a pay input and counts it paid, before the run is
            // computed. Until the run's own figure takes over, that instalment is still added here.
            YearMonth last = row.getLastPaidPeriod();
            if (last != null && row.getPaidInstalments() > 0 && !bySalaryRun.containsKey(last)) {
                addInstalment(extras, fy, last, row, row.getPaidInstalments() - 1, earning.get());
            }
            if (row.getStatus() != ScheduledEarningStatus.SCHEDULED) {
                continue;
            }
            // nextPeriod() is firstPeriod + paid instalments unless a pause moved the rest later; an overdue
            // instalment is paid by the next run, never by a month already run.
            YearMonth month = row.nextPeriod();
            if (lastRun.isPresent() && !month.isAfter(lastRun.get())) {
                month = lastRun.get().plusMonths(1);
            }
            for (int index = row.getPaidInstalments(); index < row.getInstalments(); index++) {
                addInstalment(extras, fy, month, row, index, earning.get());
                month = month.plusMonths(1);
            }
        }
        return extras;
    }

    private static void addInstalment(
            Map<YearMonth, List<SalaryProjection.Extra>> extras,
            FinancialYear fy,
            YearMonth month,
            ScheduledEarning row,
            int index,
            Earning earning) {
        if (!fy.contains(month.atDay(1))) {
            return;
        }
        Money amount = Money.of(ScheduledEarningInstalments.amountOf(row.getAmount(), row.getInstalments(), index));
        String label = "Scheduled earning " + earning.getName() + " " + (index + 1) + " of " + row.getInstalments();
        extras.computeIfAbsent(month, m -> new ArrayList<>()).add(new SalaryProjection.Extra(label, amount));
    }

    private Optional<Earning> resolveEarning(UUID tenantId, UUID componentId, Map<UUID, Earning> earningsById) {
        if (componentId == null) {
            return Optional.empty();
        }
        Earning cached = earningsById.get(componentId);
        if (cached != null) {
            return Optional.of(cached);
        }
        Optional<Earning> found = earningRepository.findByIdAndTenantIdAndDeletedFalse(componentId, tenantId);
        found.ifPresent(e -> earningsById.put(componentId, e));
        return found;
    }

    private String resolveEmployeeStateCode(EmployeeResponse employee) {
        if (workLocationService == null || employee == null || employee.workLocationId() == null) {
            return null;
        }
        List<WorkLocationResponse> locations = workLocationService.list(false);
        if (locations == null) {
            return null;
        }
        for (WorkLocationResponse loc : locations) {
            if (loc != null && employee.workLocationId().equals(loc.id())) {
                return loc.stateCode();
            }
        }
        return null;
    }

    private Optional<Money> resolveMonthlyEpf(
            UUID tenantId, SalaryVersionResponse version, Map<UUID, Optional<Money>> cache) {
        if (version.id() != null && cache.containsKey(version.id())) {
            return cache.get(version.id());
        }

        Optional<Money> result = Optional.empty();
        if (version.statutory() != null && !version.statutory().isEmpty()) {
            Money sum = Money.ZERO;
            boolean found = false;
            for (SalaryStatutoryItemResponse item : version.statutory()) {
                if (item != null
                        && StatutoryComponentCode.EPF_EMPLOYEE.name().equalsIgnoreCase(item.componentCode())
                        && item.monthlyAmount() != null) {
                    sum = sum.add(Money.of(item.monthlyAmount()));
                    found = true;
                }
            }
            if (found) {
                result = Optional.of(sum);
            }
        } else if (ctcEpfComponentRepository != null && version.id() != null) {
            List<CtcEpfComponent> epfComponents =
                    ctcEpfComponentRepository.findByTenantIdAndCtcStructureId(tenantId, version.id());
            if (epfComponents != null) {
                Money sum = Money.ZERO;
                boolean found = false;
                for (CtcEpfComponent epf : epfComponents) {
                    if (epf != null
                            && epf.getComponentCode() == StatutoryComponentCode.EPF_EMPLOYEE
                            && epf.getMonthlyAmount() != null) {
                        sum = sum.add(Money.of(epf.getMonthlyAmount()));
                        found = true;
                    }
                }
                if (found) {
                    result = Optional.of(sum);
                }
            }
        }

        if (version.id() != null) {
            cache.put(version.id(), result);
        }
        return result;
    }
}
