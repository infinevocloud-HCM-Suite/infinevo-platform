package com.infinevo.payroll.settlement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.infinevo.core.employee.detail.EmployeeIdentificationResponse;
import com.infinevo.core.employee.detail.EmployeeIdentificationService;
import com.infinevo.payroll.salary.EmployeeStatutoryProfileService;
import com.infinevo.payroll.statutory.settings.SettingSource;
import com.infinevo.payroll.statutory.settings.StatutorySettingsService;
import com.infinevo.payroll.statutory.settings.TdsSettingResponse;
import com.infinevo.payroll.taxcalc.AgeCategory;
import com.infinevo.payroll.taxcalc.RegimeCalculator;
import com.infinevo.payroll.taxcalc.RegimeCalculators;
import com.infinevo.payroll.taxcalc.TaxInputAssembler;
import com.infinevo.payroll.taxcalc.TaxRegime;
import com.infinevo.payroll.taxcalc.engine.HraExemption;
import com.infinevo.payroll.taxcalc.engine.HraExemption.HraMonthSalary;
import com.infinevo.payroll.taxcalc.model.MonthProjection;
import com.infinevo.payroll.taxcalc.model.MonthSource;
import com.infinevo.payroll.taxcalc.model.SalaryProjectionResult;
import com.infinevo.payroll.taxcalc.model.TaxComputation;
import com.infinevo.payroll.taxcalc.model.TaxInput;
import com.infinevo.payroll.taxcalc.reader.model.HraRule;
import com.infinevo.payroll.taxdeclaration.EmployeeInvestmentDeclaration;
import com.infinevo.payroll.taxdeclaration.FinancialYear;
import com.infinevo.payroll.taxdeclaration.TaxDeclarationService;
import com.infinevo.payroll.taxdeclaration.deductions.PrevEmploymentKind;
import com.infinevo.payroll.taxdeclaration.housing.EmployeeInvHouseRent;
import com.infinevo.payroll.tds.EmployeeTds;
import com.infinevo.payroll.tds.EmployeeTdsService;
import com.infinevo.shared.money.Money;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * The arithmetic of the final tax line (W-90.3 §6), with every collaborator mocked: twelve projected
 * months of 1,00,000, last working day 15 August 2025, 50,000 of taxable settlement earnings.
 */
class SettlementTaxCalculatorTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID EMPLOYEE = UUID.randomUUID();
    private static final LocalDate LAST_DAY = LocalDate.of(2025, 8, 15);
    private static final FinancialYear FY = FinancialYear.of(2025, 2026);

    private StatutorySettingsService settings;
    private EmployeeStatutoryProfileService profiles;
    private TaxInputAssembler assembler;
    private RegimeCalculator newRegime;
    private RegimeCalculator oldRegime;
    private EmployeeTdsService tdsService;
    private TaxDeclarationService declarations;
    private EmployeeIdentificationService identification;
    private SettlementTaxCalculator calculator;

    @BeforeEach
    void setUp() {
        settings = mock(StatutorySettingsService.class);
        profiles = mock(EmployeeStatutoryProfileService.class);
        assembler = mock(TaxInputAssembler.class);
        newRegime = mock(RegimeCalculator.class);
        oldRegime = mock(RegimeCalculator.class);
        tdsService = mock(EmployeeTdsService.class);
        declarations = mock(TaxDeclarationService.class);
        identification = mock(EmployeeIdentificationService.class);
        pan("ABCDE1234F");
        when(newRegime.regime()).thenReturn(TaxRegime.NEW);
        when(oldRegime.regime()).thenReturn(TaxRegime.OLD);
        when(settings.tds(TENANT)).thenReturn(tds(true));
        when(profiles.isTdsApplicable(EMPLOYEE)).thenReturn(true);
        when(assembler.assemble(TENANT, EMPLOYEE, FY)).thenReturn(input(Map.of()));
        when(tdsService.active(EMPLOYEE, FY.label())).thenReturn(Optional.empty());
        when(declarations.find(EMPLOYEE, FY.label())).thenReturn(Optional.empty());
        when(tdsService.yearToDate(EMPLOYEE, FY.label())).thenReturn(new BigDecimal("12000.40"));
        when(newRegime.compute(any(), eq(FY))).thenReturn(computation(TaxRegime.NEW, 30000));
        when(oldRegime.compute(any(), eq(FY))).thenReturn(computation(TaxRegime.OLD, 45000));
        calculator = new SettlementTaxCalculator(
                settings,
                profiles,
                assembler,
                new RegimeCalculators(List.of(newRegime, oldRegime)),
                tdsService,
                declarations,
                IsolatedRead.direct(),
                identification);
    }

    @Test
    @DisplayName("Balance above zero: income is the months before the exit month, the exit month to the last day"
            + " and the taxable settlement earnings; the line is the balance in whole rupees")
    void balanceAboveZero() {
        SettlementTaxCalculator.Result result =
                calculator.compute(TENANT, EMPLOYEE, LAST_DAY, new BigDecimal("50000.00"));

        ArgumentCaptor<TaxInput> captured = ArgumentCaptor.forClass(TaxInput.class);
        verify(newRegime).compute(captured.capture(), eq(FY));
        SalaryProjectionResult salary = captured.getValue().salary();
        // April to July 4,00,000 + August 1,00,000 x 15 / 31 = 48,387.10 + 50,000.
        assertThat(salary.annualTaxableSalary().toAmount()).isEqualByComparingTo("498387.10");
        assertThat(salary.months()).hasSize(5);
        assertThat(salary.months().get(4).month()).isEqualTo(YearMonth.of(2025, 8));
        assertThat(salary.months().get(4).taxableSalary().toAmount()).isEqualByComparingTo("48387.10");
        assertThat(salary.assumptions()).anyMatch(text -> text.startsWith("Full and final settlement"));

        assertThat(result.applies()).isTrue();
        // 30,000 less 12,000.40 already deducted = 17,999.60, rounded to the rupee.
        assertThat(result.amount()).isEqualByComparingTo("18000.00");
        assertThat(result.note()).isNull();
        assertThat(result.workings())
                .containsEntry("regime", "NEW")
                .containsEntry("financialYear", FY.label())
                .containsEntry("settlementTaxableEarnings", new BigDecimal("50000.00"))
                .containsEntry("incomeForYear", new BigDecimal("498387.10"))
                .containsEntry("taxForYear", new BigDecimal("30000.00"))
                .containsEntry("noPanFloor", false)
                .containsEntry("deductedSoFar", new BigDecimal("12000.40"))
                .containsEntry("balance", new BigDecimal("17999.60"))
                .doesNotContainKey("taxOnIncome");
    }

    @Test
    @DisplayName("W-128: exit month already run: the 50,000 it paid counts as it is; a projected 1,00,000 is cut to"
            + " 50,000; basic and HRA, always the full month of the salary version, are cut either way")
    void paidExitMonthIsNotCutTwice() {
        assertExitMonthCounts50000("50000", MonthSource.PAID);
        assertExitMonthCounts50000("100000", MonthSource.PROJECTED);
    }

    private void assertExitMonthCounts50000(String exitMonthAmount, MonthSource source) {
        LocalDate lastDay = LocalDate.of(2025, 9, 15);
        YearMonth exitMonth = YearMonth.from(lastDay);
        List<MonthProjection> months = new ArrayList<>();
        List<HraMonthSalary> hra = new ArrayList<>();
        for (YearMonth month : FY.months()) {
            boolean exit = month.equals(exitMonth);
            months.add(new MonthProjection(
                    month,
                    Money.of(exit ? exitMonthAmount : "100000"),
                    null,
                    null,
                    null,
                    exit ? source : MonthSource.PROJECTED));
            hra.add(new HraMonthSalary(month, Money.of("50000"), Money.of("20000")));
        }
        when(assembler.assemble(TENANT, EMPLOYEE, FY))
                .thenReturn(new TaxInput(
                        EMPLOYEE,
                        null,
                        new SalaryProjectionResult(Money.of("1200000"), months, List.of()),
                        Map.of(),
                        AgeCategory.GENERAL,
                        false,
                        false,
                        false,
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        Map.of(),
                        List.of(),
                        Optional.empty(),
                        Optional.empty(),
                        hra));
        org.mockito.Mockito.clearInvocations(newRegime);

        SettlementTaxCalculator.Result result = calculator.compute(TENANT, EMPLOYEE, lastDay, BigDecimal.ZERO);

        // April to August 5,00,000 + September 50,000.
        assertThat(result.workings())
                .containsEntry("exitMonthSalaryToLastDay", new BigDecimal("50000.00"))
                .containsEntry("incomeForYear", new BigDecimal("550000.00"));
        ArgumentCaptor<TaxInput> captured = ArgumentCaptor.forClass(TaxInput.class);
        verify(newRegime).compute(captured.capture(), eq(FY));
        HraMonthSalary september = captured.getValue().hraSalaries().get(5);
        assertThat(september.basic().toAmount()).isEqualByComparingTo("25000.00");
        assertThat(september.hra().toAmount()).isEqualByComparingTo("10000.00");
    }

    @Test
    @DisplayName("W-125.4: leaver with no valid PAN - the balance is against 20% of taxable income, 84,678, not the"
            + " 30,000 tax on it; the workings say so")
    void noPanFloorsTheTaxForYear() {
        pan(null);

        SettlementTaxCalculator.Result result =
                calculator.compute(TENANT, EMPLOYEE, LAST_DAY, new BigDecimal("50000.00"));

        // 20% of the taxable 4,23,390 = 84,678.00, less 12,000.40 already deducted = 72,677.60.
        assertThat(result.applies()).isTrue();
        assertThat(result.amount()).isEqualByComparingTo("72678.00");
        assertThat(result.workings())
                .containsEntry("taxableIncome", new BigDecimal("423390.00"))
                .containsEntry("taxOnIncome", new BigDecimal("30000.00"))
                .containsEntry("noPanFloor", true)
                .containsEntry("taxForYear", new BigDecimal("84678.00"))
                .containsEntry("balance", new BigDecimal("72677.60"));
    }

    @Test
    @DisplayName("W-125.4: a malformed PAN counts as none; no PAN with a TDS switch off still has no tax line")
    void malformedPanAndSwitchesStillWin() {
        pan("ABCDE1234");
        assertThat(calculator
                        .compute(TENANT, EMPLOYEE, LAST_DAY, BigDecimal.ZERO)
                        .workings())
                .containsEntry("noPanFloor", true);

        identification = mock(EmployeeIdentificationService.class);
        calculator = new SettlementTaxCalculator(
                settings,
                profiles,
                assembler,
                new RegimeCalculators(List.of(newRegime, oldRegime)),
                tdsService,
                declarations,
                IsolatedRead.direct(),
                identification);
        when(settings.tds(TENANT)).thenReturn(tds(false));
        assertThat(calculator
                        .compute(TENANT, EMPLOYEE, LAST_DAY, BigDecimal.TEN)
                        .applies())
                .isFalse();
        when(settings.tds(TENANT)).thenReturn(tds(true));
        when(profiles.isTdsApplicable(EMPLOYEE)).thenReturn(false);
        assertThat(calculator
                        .compute(TENANT, EMPLOYEE, LAST_DAY, BigDecimal.TEN)
                        .applies())
                .isFalse();
        verifyNoInteractions(identification);
    }

    private void pan(String panNumber) {
        when(identification.find(EMPLOYEE))
                .thenReturn(Optional.of(new EmployeeIdentificationResponse(
                        UUID.randomUUID(),
                        TENANT,
                        EMPLOYEE,
                        null,
                        null,
                        panNumber,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        Instant.now(),
                        Instant.now())));
    }

    @Test
    @DisplayName("Balance below zero: no amount, and the note says how much more was deducted and that it is not"
            + " paid back")
    void balanceBelowZero() {
        when(tdsService.yearToDate(EMPLOYEE, FY.label())).thenReturn(new BigDecimal("40000.50"));

        SettlementTaxCalculator.Result result = calculator.compute(TENANT, EMPLOYEE, LAST_DAY, BigDecimal.ZERO);

        assertThat(result.applies()).isTrue();
        assertThat(result.amount()).isEqualByComparingTo("0");
        assertThat(result.note())
                .isEqualTo("Tax already deducted this year is ₹10000.50 more than the tax due. It is not paid"
                        + " back here; the employee claims it in their own tax return.");
        assertThat(result.workings()).containsEntry("balance", new BigDecimal("-10000.50"));
    }

    @Test
    @DisplayName("Old regime with HRA: basic, HRA, the structure's PF and professional tax stop at the last working"
            + " day, so the house rent exemption is that of the months worked and not of twelve")
    void everythingBuiltFromSalaryIsCutAtTheExitMonth() {
        List<HraMonthSalary> twelve = new ArrayList<>();
        for (YearMonth month : FY.months()) {
            twelve.add(new HraMonthSalary(month, Money.of("50000"), Money.of("20000")));
        }
        TaxInput base = input(Map.of());
        EmployeeInvHouseRent rent = mock(EmployeeInvHouseRent.class);
        when(rent.getFromMonth()).thenReturn(FY.start());
        when(rent.getToMonth()).thenReturn(FY.end());
        when(rent.getAmountPerMonth()).thenReturn(new BigDecimal("25000"));
        when(rent.isMetro()).thenReturn(true);
        TaxInput uncut = new TaxInput(
                EMPLOYEE,
                null,
                base.salary(),
                Map.of(),
                AgeCategory.GENERAL,
                true,
                false,
                false,
                List.of(rent),
                List.of(),
                List.of(),
                List.of(),
                Map.of(),
                List.of(),
                Optional.of(Money.of("21600")),
                Optional.of(Money.of("2400")),
                twelve);
        when(assembler.assemble(TENANT, EMPLOYEE, FY)).thenReturn(uncut);
        EmployeeInvestmentDeclaration declaration = mock(EmployeeInvestmentDeclaration.class);
        when(declaration.getTaxRegime()).thenReturn("old");
        when(declarations.find(EMPLOYEE, FY.label())).thenReturn(Optional.of(declaration));

        SettlementTaxCalculator.Result result = calculator.compute(TENANT, EMPLOYEE, LAST_DAY, BigDecimal.ZERO);

        ArgumentCaptor<TaxInput> captured = ArgumentCaptor.forClass(TaxInput.class);
        verify(oldRegime).compute(captured.capture(), eq(FY));
        TaxInput cut = captured.getValue();

        // April to July whole, August as 15 of 31 days, nothing after.
        assertThat(cut.hraSalaries()).hasSize(5);
        HraMonthSalary august = cut.hraSalaries().get(4);
        assertThat(august.month()).isEqualTo(YearMonth.of(2025, 8));
        assertThat(august.basic().toAmount()).isEqualByComparingTo("24193.55");
        assertThat(august.hra().toAmount()).isEqualByComparingTo("9677.42");
        // 4 + 15/31 of twelve months: 21,600 x 4.4838709677 / 12 and 2,400 likewise.
        assertThat(cut.epfFromCtc().orElseThrow().toAmount()).isEqualByComparingTo("8070.97");
        assertThat(cut.professionalTaxFromService().orElseThrow().toAmount()).isEqualByComparingTo("896.77");
        // The rent declaration is untouched: the HRA rule reads it only for the months it is given.
        assertThat(cut.houseRent()).hasSize(1);

        // The exemption the old-regime calculator works out from each input: rent 25,000, basic 50,000, metro.
        HraRule rule = new HraRule(FY.label(), new BigDecimal("10"), new BigDecimal("50"), new BigDecimal("40"));
        Money exemptionUncut = HraExemption.calculate(
                        true, rule, uncut.hraSalaries(), List.of(HraExemption.RentPeriod.from(rent)))
                .totalExemption();
        Money exemptionCut = HraExemption.calculate(
                        true, rule, cut.hraSalaries(), List.of(HraExemption.RentPeriod.from(rent)))
                .totalExemption();
        // Twelve months at min(20,000; 25,000 - 5,000; 25,000) = 2,40,000 uncut.
        assertThat(exemptionUncut.toAmount()).isEqualByComparingTo("240000.00");
        // Four months at 20,000 and August at its HRA to the 15th, 9,677.42.
        assertThat(exemptionCut.toAmount()).isEqualByComparingTo("89677.42");

        assertThat(result.workings())
                .containsEntry(
                        "cutAtLastWorkingDay",
                        List.of(
                                "salary",
                                "basic and HRA for the house rent exemption",
                                "employee PF from the salary structure",
                                "professional tax"))
                .containsEntry("monthsCounted", new BigDecimal("4.48"))
                .containsEntry("employeePfCounted", new BigDecimal("8070.97"))
                .containsEntry("professionalTaxCounted", new BigDecimal("896.77"));
    }

    @Test
    @DisplayName("No PF or professional tax in the structure: they stay absent, so the declared figures still apply")
    void absentStructureFiguresStayAbsent() {
        calculator.compute(TENANT, EMPLOYEE, LAST_DAY, BigDecimal.ZERO);

        ArgumentCaptor<TaxInput> captured = ArgumentCaptor.forClass(TaxInput.class);
        verify(newRegime).compute(captured.capture(), eq(FY));
        assertThat(captured.getValue().epfFromCtc()).isEmpty();
        assertThat(captured.getValue().professionalTaxFromService()).isEmpty();
        assertThat(captured.getValue().hraSalaries()).isEmpty();
    }

    @Test
    @DisplayName("Company switch off, or the employee not TDS-applicable: no tax line, a note, and nothing computed")
    void switchesOff() {
        when(settings.tds(TENANT)).thenReturn(tds(false));
        SettlementTaxCalculator.Result company = calculator.compute(TENANT, EMPLOYEE, LAST_DAY, BigDecimal.TEN);
        assertThat(company.applies()).isFalse();
        assertThat(company.note()).isEqualTo("TDS is switched off for this company");

        when(settings.tds(TENANT)).thenReturn(tds(true));
        when(profiles.isTdsApplicable(EMPLOYEE)).thenReturn(false);
        SettlementTaxCalculator.Result employee = calculator.compute(TENANT, EMPLOYEE, LAST_DAY, BigDecimal.TEN);
        assertThat(employee.applies()).isFalse();
        assertThat(employee.note()).isEqualTo("TDS does not apply to this employee");

        verify(assembler, never()).assemble(any(), any(), any());
    }

    @Test
    @DisplayName("The computation throws: the settlement is not failed - TDS still applies, the amount is zero and"
            + " the note says why")
    void computationThrows() {
        when(assembler.assemble(TENANT, EMPLOYEE, FY))
                .thenThrow(new IllegalStateException("No tax rules for 2025-2026."));

        SettlementTaxCalculator.Result result = calculator.compute(TENANT, EMPLOYEE, LAST_DAY, BigDecimal.TEN);

        assertThat(result.applies()).isTrue();
        assertThat(result.amount()).isEqualByComparingTo("0");
        assertThat(result.note())
                .isEqualTo(
                        "Final tax could not be worked out: No tax rules for 2025-2026. Enter it by hand if needed.");
    }

    @Test
    @DisplayName("Regime: the active TDS record first, then the declaration, then NEW")
    void regime() {
        EmployeeInvestmentDeclaration declaration = mock(EmployeeInvestmentDeclaration.class);
        when(declaration.getTaxRegime()).thenReturn("old");
        when(declarations.find(EMPLOYEE, FY.label())).thenReturn(Optional.of(declaration));
        SettlementTaxCalculator.Result declared = calculator.compute(TENANT, EMPLOYEE, LAST_DAY, BigDecimal.ZERO);
        assertThat(declared.workings()).containsEntry("regime", "OLD");
        // 45,000 under the old regime less 12,000.40.
        assertThat(declared.amount()).isEqualByComparingTo("33000.00");

        EmployeeTds record = mock(EmployeeTds.class);
        when(record.getRegime()).thenReturn(TaxRegime.NEW);
        when(tdsService.active(EMPLOYEE, FY.label())).thenReturn(Optional.of(record));
        SettlementTaxCalculator.Result recorded = calculator.compute(TENANT, EMPLOYEE, LAST_DAY, BigDecimal.ZERO);
        assertThat(recorded.workings()).containsEntry("regime", "NEW");
    }

    @Test
    @DisplayName("Leave encashment exempted by an earlier employer: the declared figure, else zero, and zero when"
            + " it cannot be read")
    void leaveEncashmentExemptedEarlier() {
        assertThat(calculator.leaveEncashmentExemptedEarlier(TENANT, EMPLOYEE, LAST_DAY))
                .isEqualByComparingTo("0");

        when(assembler.assemble(TENANT, EMPLOYEE, FY))
                .thenReturn(input(Map.of(PrevEmploymentKind.LEAVE_ENCASHMENT, Money.of("300000"))));
        assertThat(calculator.leaveEncashmentExemptedEarlier(TENANT, EMPLOYEE, LAST_DAY))
                .isEqualByComparingTo("300000.00");

        when(assembler.assemble(TENANT, EMPLOYEE, FY)).thenThrow(new IllegalStateException("boom"));
        assertThat(calculator.leaveEncashmentExemptedEarlier(TENANT, EMPLOYEE, LAST_DAY))
                .isEqualByComparingTo("0");
    }

    private static TdsSettingResponse tds(boolean enabled) {
        return new TdsSettingResponse(null, TENANT, enabled, null, null, SettingSource.DEFAULT);
    }

    private static TaxInput input(Map<PrevEmploymentKind, Money> prevEmployment) {
        List<MonthProjection> months = new ArrayList<>();
        for (YearMonth month : FY.months()) {
            months.add(new MonthProjection(month, Money.of("100000"), null, null));
        }
        return new TaxInput(
                EMPLOYEE,
                null,
                new SalaryProjectionResult(Money.of("1200000"), months, List.of("projected")),
                prevEmployment,
                AgeCategory.GENERAL);
    }

    private static TaxComputation computation(TaxRegime regime, long annualTax) {
        return new TaxComputation(
                regime,
                FY.label(),
                Money.of(498387),
                Money.ZERO,
                Money.of(75000),
                Money.of(498387),
                Money.of(423390),
                Money.of(annualTax),
                Money.ZERO,
                Money.ZERO,
                Money.ZERO,
                Money.ZERO,
                Money.ZERO,
                Money.of(annualTax),
                List.of(),
                List.of());
    }
}
