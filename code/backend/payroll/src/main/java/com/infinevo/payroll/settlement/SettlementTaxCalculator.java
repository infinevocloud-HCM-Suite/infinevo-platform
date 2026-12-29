package com.infinevo.payroll.settlement;

import com.infinevo.core.employee.detail.EmployeeIdentificationResponse;
import com.infinevo.core.employee.detail.EmployeeIdentificationService;
import com.infinevo.payroll.salary.EmployeeStatutoryProfileService;
import com.infinevo.payroll.statutory.settings.StatutorySettingsService;
import com.infinevo.payroll.taxcalc.RegimeCalculators;
import com.infinevo.payroll.taxcalc.TaxInputAssembler;
import com.infinevo.payroll.taxcalc.TaxRegime;
import com.infinevo.payroll.taxcalc.engine.HraExemption.HraMonthSalary;
import com.infinevo.payroll.taxcalc.model.MonthProjection;
import com.infinevo.payroll.taxcalc.model.MonthSource;
import com.infinevo.payroll.taxcalc.model.SalaryProjectionResult;
import com.infinevo.payroll.taxcalc.model.TaxComputation;
import com.infinevo.payroll.taxcalc.model.TaxInput;
import com.infinevo.payroll.taxdeclaration.EmployeeInvestmentDeclaration;
import com.infinevo.payroll.taxdeclaration.FinancialYear;
import com.infinevo.payroll.taxdeclaration.TaxDeclarationService;
import com.infinevo.payroll.taxdeclaration.deductions.PrevEmploymentKind;
import com.infinevo.payroll.tds.EmployeeTds;
import com.infinevo.payroll.tds.EmployeeTdsService;
import com.infinevo.payroll.tds.NoPanFloor;
import com.infinevo.payroll.tds.PanCheck;
import com.infinevo.shared.money.Money;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * The tax balance of a leaver's year (W-90.3 §6): tax on the income up to the last working day plus the
 * taxable settlement earnings, less the tax already deducted this year.
 *
 * <p>Everything in the tax input that is built month by month from the salary - the salary itself, the
 * basic and HRA behind the house rent exemption, the structure's employee PF and the professional tax -
 * is cut at the last working day, the exit month by calendar days. The workings name what was cut.
 *
 * <p>W-125.4: with no valid PAN on the employee record the tax for the year is at least 20% of the taxable
 * income ({@link NoPanFloor}), as in the monthly TDS line; the workings say so ({@code noPanFloor}).
 *
 * <p>It never changes a TDS switch, and it never fails a settlement: when the tax cannot be worked out
 * the result says why and HR enters the amount by hand.
 */
@Component
public class SettlementTaxCalculator {

    static final String NOTE_COMPANY_OFF = "TDS is switched off for this company";
    static final String NOTE_EMPLOYEE_OFF = "TDS does not apply to this employee";
    private static final int MAX_REASON_LENGTH = 300;
    private static final String RUPEE = "₹";

    private static final Logger log = LoggerFactory.getLogger(SettlementTaxCalculator.class);

    /**
     * @param applies false when a TDS switch is off: the settlement has no tax line at all
     * @param amount the tax to deduct in the settlement, in whole rupees; zero when none is due or it
     *     could not be worked out
     * @param note what the statement says about tax; null when a balance is simply deducted
     * @param workings the figures behind the amount
     */
    public record Result(boolean applies, BigDecimal amount, String note, Map<String, Object> workings) {}

    private final StatutorySettingsService statutorySettingsService;
    private final EmployeeStatutoryProfileService statutoryProfileService;
    private final TaxInputAssembler taxInputAssembler;
    private final RegimeCalculators regimeCalculators;
    private final EmployeeTdsService tdsService;
    private final TaxDeclarationService taxDeclarationService;
    private final IsolatedRead isolatedRead;
    private final EmployeeIdentificationService identificationService;

    public SettlementTaxCalculator(
            StatutorySettingsService statutorySettingsService,
            EmployeeStatutoryProfileService statutoryProfileService,
            TaxInputAssembler taxInputAssembler,
            RegimeCalculators regimeCalculators,
            EmployeeTdsService tdsService,
            TaxDeclarationService taxDeclarationService,
            IsolatedRead isolatedRead,
            EmployeeIdentificationService identificationService) {
        this.statutorySettingsService =
                Objects.requireNonNull(statutorySettingsService, "statutorySettingsService must not be null");
        this.statutoryProfileService =
                Objects.requireNonNull(statutoryProfileService, "statutoryProfileService must not be null");
        this.taxInputAssembler = Objects.requireNonNull(taxInputAssembler, "taxInputAssembler must not be null");
        this.regimeCalculators = Objects.requireNonNull(regimeCalculators, "regimeCalculators must not be null");
        this.tdsService = Objects.requireNonNull(tdsService, "tdsService must not be null");
        this.taxDeclarationService =
                Objects.requireNonNull(taxDeclarationService, "taxDeclarationService must not be null");
        this.isolatedRead = Objects.requireNonNull(isolatedRead, "isolatedRead must not be null");
        this.identificationService =
                Objects.requireNonNull(identificationService, "identificationService must not be null");
    }

    /**
     * @param taxableSettlementEarnings the taxable part of the included settlement earnings
     */
    public Result compute(
            UUID tenantId, UUID employeeId, LocalDate lastWorkingDay, BigDecimal taxableSettlementEarnings) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(employeeId, "employeeId must not be null");
        Objects.requireNonNull(lastWorkingDay, "lastWorkingDay must not be null");
        BigDecimal settlementEarnings = money(taxableSettlementEarnings);

        // The same two switches, in the same order, as the monthly TDS line (TaxLineContributor.deductsTds).
        if (!statutorySettingsService.tds(tenantId).enabled()) {
            return new Result(false, zero(), NOTE_COMPANY_OFF, Map.of());
        }
        if (!statutoryProfileService.isTdsApplicable(employeeId)) {
            return new Result(false, zero(), NOTE_EMPLOYEE_OFF, Map.of());
        }
        try {
            return isolatedRead.run(() -> balance(tenantId, employeeId, lastWorkingDay, settlementEarnings));
        } catch (RuntimeException e) {
            log.warn(
                    "Final tax not worked out: tenant {}, employee {}, last working day {}",
                    tenantId,
                    employeeId,
                    lastWorkingDay,
                    e);
            Map<String, Object> workings = new LinkedHashMap<>();
            workings.put("error", reasonOf(e));
            return new Result(
                    true,
                    zero(),
                    "Final tax could not be worked out: " + reasonOf(e) + ". Enter it by hand if needed.",
                    workings);
        }
    }

    /**
     * Leave encashment a previous employer already paid tax-free this financial year, as the employee
     * declared it; zero when nothing is declared or it cannot be read.
     */
    public BigDecimal leaveEncashmentExemptedEarlier(UUID tenantId, UUID employeeId, LocalDate lastWorkingDay) {
        try {
            return isolatedRead.run(() -> {
                TaxInput input = taxInputAssembler.assemble(tenantId, employeeId, FinancialYear.of(lastWorkingDay));
                Money declared = input.prevEmployment().get(PrevEmploymentKind.LEAVE_ENCASHMENT);
                return declared == null ? zero() : money(declared.toAmount());
            });
        } catch (RuntimeException e) {
            log.warn(
                    "Previous-employer leave encashment not read: tenant {}, employee {}; taken as zero",
                    tenantId,
                    employeeId,
                    e);
            return zero();
        }
    }

    private Result balance(UUID tenantId, UUID employeeId, LocalDate lastWorkingDay, BigDecimal settlementEarnings) {
        FinancialYear fy = FinancialYear.of(lastWorkingDay);
        TaxInput input = taxInputAssembler.assemble(tenantId, employeeId, fy);

        YearMonth exitMonth = YearMonth.from(lastWorkingDay);
        BigDecimal dayOfExit = BigDecimal.valueOf(lastWorkingDay.getDayOfMonth());
        BigDecimal daysInExitMonth = BigDecimal.valueOf(exitMonth.lengthOfMonth());
        BigDecimal beforeExitMonth = BigDecimal.ZERO;
        BigDecimal exitMonthSalary = BigDecimal.ZERO;
        // Months that carry a salary: all the projected ones, and those to the last working day (the
        // exit month as the part of it worked). The year's PF and professional tax are cut by this share.
        int salariedMonths = 0;
        BigDecimal employedMonths = BigDecimal.ZERO;
        List<MonthProjection> months = new ArrayList<>();
        for (MonthProjection month : input.salary().months()) {
            boolean salaried = month.taxableSalary().raw().signum() > 0;
            if (salaried) {
                salariedMonths++;
            }
            if (month.month().isBefore(exitMonth)) {
                beforeExitMonth = beforeExitMonth.add(month.taxableSalary().raw());
                months.add(month);
                if (salaried) {
                    employedMonths = employedMonths.add(BigDecimal.ONE);
                }
            } else if (month.month().equals(exitMonth)) {
                // The exit month to the last working day: days from the 1st, over the days in the month.
                // W-128.1: a month already run carries what it paid, which the run cut to the last day itself.
                exitMonthSalary = month.source() == MonthSource.PAID
                        ? money(month.taxableSalary().raw())
                        : toLastDay(month.taxableSalary().raw(), dayOfExit, daysInExitMonth);
                months.add(new MonthProjection(
                        month.month(),
                        Money.of(exitMonthSalary),
                        month.salaryVersionId(),
                        month.notes(),
                        month.version(),
                        month.source()));
                if (salaried) {
                    employedMonths = employedMonths.add(dayOfExit.divide(daysInExitMonth, 10, RoundingMode.HALF_UP));
                }
            }
        }
        beforeExitMonth = beforeExitMonth.setScale(2, RoundingMode.HALF_UP);
        BigDecimal incomeForYear = beforeExitMonth.add(exitMonthSalary).add(settlementEarnings);

        // Everything else built month by month from the salary stops at the last working day too. The
        // rent paid is matched to these months by the HRA rule, so it needs no cut of its own.
        List<HraMonthSalary> hraSalaries = new ArrayList<>();
        for (HraMonthSalary month : input.hraSalaries()) {
            if (month.month().isBefore(exitMonth)) {
                hraSalaries.add(month);
            } else if (month.month().equals(exitMonth)) {
                // Cut even when the month is already run: basic and HRA are the salary version's full month
                // (TaxInputAssembler), never the paid lines.
                hraSalaries.add(new HraMonthSalary(
                        month.month(),
                        Money.of(toLastDay(month.basic().raw(), dayOfExit, daysInExitMonth)),
                        Money.of(toLastDay(month.hra().raw(), dayOfExit, daysInExitMonth))));
            }
        }
        Optional<Money> employeePf = cutToEmployedMonths(input.epfFromCtc(), employedMonths, salariedMonths);
        Optional<Money> professionalTax =
                cutToEmployedMonths(input.professionalTaxFromService(), employedMonths, salariedMonths);
        List<String> cut = new ArrayList<>();
        cut.add("salary");
        if (!input.hraSalaries().isEmpty()) {
            cut.add("basic and HRA for the house rent exemption");
        }
        if (employeePf.isPresent()) {
            cut.add("employee PF from the salary structure");
        }
        if (professionalTax.isPresent()) {
            cut.add("professional tax");
        }

        List<String> assumptions = new ArrayList<>(input.salary().assumptions());
        assumptions.add("Full and final settlement: salary counted to the last working day " + lastWorkingDay
                + ", plus taxable settlement earnings of " + settlementEarnings);
        TaxInput leaverInput = new TaxInput(
                input.employeeId(),
                input.declarationId(),
                new SalaryProjectionResult(Money.of(incomeForYear), months, assumptions),
                input.prevEmployment(),
                input.ageCategory(),
                input.isStayingInRentedHouse(),
                input.isRepayingSelfOccupiedLoan(),
                input.hasLetOutProperty(),
                input.houseRent(),
                input.homeLoans(),
                input.letOutProperties(),
                input.section6A(),
                input.preTaxDeductions(),
                input.otherIncome(),
                employeePf,
                professionalTax,
                hraSalaries);

        TaxRegime regime = regimeOf(employeeId, fy);
        TaxComputation computation = regimeCalculators.forRegime(regime).compute(leaverInput, fy);
        BigDecimal taxOnIncome = computation.annualTax().toAmount();
        BigDecimal taxableIncome = computation.taxableIncome().toAmount();
        // W-125.4: with no valid PAN, at least 20% of taxable income - the monthly TDS line's rule.
        boolean panValid = taxOnIncome.signum() <= 0 || panValid(employeeId);
        boolean noPanFloor = NoPanFloor.raises(taxOnIncome, taxableIncome, panValid);
        BigDecimal taxForYear =
                NoPanFloor.target(taxOnIncome, taxableIncome, panValid).setScale(2, RoundingMode.HALF_UP);
        // Tax in this year's computed, approved and paid runs, plus tax in months imported from before.
        BigDecimal deductedSoFar = money(tdsService.yearToDate(employeeId, fy.label()));
        BigDecimal balance = taxForYear.subtract(deductedSoFar);

        Map<String, Object> workings = new LinkedHashMap<>();
        workings.put("financialYear", fy.label());
        workings.put("regime", regime.name());
        workings.put("salaryBeforeExitMonth", beforeExitMonth);
        workings.put("exitMonthSalaryToLastDay", exitMonthSalary);
        workings.put("settlementTaxableEarnings", settlementEarnings);
        workings.put("incomeForYear", incomeForYear);
        workings.put("cutAtLastWorkingDay", cut);
        workings.put("monthsCounted", employedMonths.setScale(2, RoundingMode.HALF_UP));
        employeePf.ifPresent(value -> workings.put("employeePfCounted", value.toAmount()));
        professionalTax.ifPresent(value -> workings.put("professionalTaxCounted", value.toAmount()));
        workings.put("taxableIncome", taxableIncome);
        if (noPanFloor) {
            workings.put("taxOnIncome", taxOnIncome);
        }
        workings.put("noPanFloor", noPanFloor);
        workings.put("taxForYear", taxForYear);
        workings.put("deductedSoFar", deductedSoFar);
        workings.put("balance", balance);

        if (balance.signum() > 0) {
            BigDecimal amount = balance.setScale(0, RoundingMode.HALF_UP).setScale(2, RoundingMode.HALF_UP);
            return new Result(true, amount, null, workings);
        }
        if (balance.signum() == 0) {
            return new Result(true, zero(), "No more tax is due for this year.", workings);
        }
        String excess = balance.negate().setScale(2, RoundingMode.HALF_UP).toPlainString();
        return new Result(
                true,
                zero(),
                "Tax already deducted this year is " + RUPEE + excess + " more than the tax due. It is not paid back"
                        + " here; the employee claims it in their own tax return.",
                workings);
    }

    /** W-125.4: the PAN on the employee's identification section, checked as the Form 138 file checks it. */
    private boolean panValid(UUID employeeId) {
        return PanCheck.valid(identificationService
                .find(employeeId)
                .map(EmployeeIdentificationResponse::panNumber)
                .orElse(null));
    }

    /** The regime of the active TDS record; with no record, as {@code TaxCalculationServiceImpl.compute} chooses. */
    private TaxRegime regimeOf(UUID employeeId, FinancialYear fy) {
        return tdsService
                .active(employeeId, fy.label())
                .map(EmployeeTds::getRegime)
                .orElseGet(() -> taxDeclarationService
                        .find(employeeId, fy.label())
                        .map(EmployeeInvestmentDeclaration::getTaxRegime)
                        .filter(value -> value != null && !value.isBlank())
                        .map(TaxRegime::from)
                        .orElse(TaxRegime.NEW));
    }

    /** A month's figure for the days from the 1st to the last working day. */
    private static BigDecimal toLastDay(BigDecimal monthly, BigDecimal dayOfExit, BigDecimal daysInExitMonth) {
        return monthly.multiply(dayOfExit).divide(daysInExitMonth, 2, RoundingMode.HALF_UP);
    }

    /**
     * A figure the assembler added up over every salaried month of the year, cut to the months to the
     * last working day in the same share.
     */
    private static Optional<Money> cutToEmployedMonths(
            Optional<Money> yearly, BigDecimal employedMonths, int salariedMonths) {
        if (yearly.isEmpty() || salariedMonths == 0) {
            return yearly;
        }
        return Optional.of(Money.of(yearly.get()
                .raw()
                .multiply(employedMonths)
                .divide(BigDecimal.valueOf(salariedMonths), 2, RoundingMode.HALF_UP)));
    }

    private static String reasonOf(RuntimeException e) {
        String message = e.getMessage();
        if (message == null || message.isBlank()) {
            message = e.getClass().getSimpleName();
        }
        message = message.strip();
        if (message.endsWith(".")) {
            message = message.substring(0, message.length() - 1);
        }
        return message.length() <= MAX_REASON_LENGTH ? message : message.substring(0, MAX_REASON_LENGTH);
    }

    private static BigDecimal money(BigDecimal value) {
        return value == null ? zero() : value.setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal zero() {
        return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    }
}
