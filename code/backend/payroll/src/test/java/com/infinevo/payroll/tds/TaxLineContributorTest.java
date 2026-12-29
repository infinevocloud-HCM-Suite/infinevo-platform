package com.infinevo.payroll.tds;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.detail.EmployeeIdentificationResponse;
import com.infinevo.core.employee.detail.EmployeeIdentificationService;
import com.infinevo.core.lop.LopRounding;
import com.infinevo.core.lop.WorkingDayBasisResponse;
import com.infinevo.payroll.payrun.EmployeePayRunLineRepository;
import com.infinevo.payroll.payrun.LineKind;
import com.infinevo.payroll.payrun.LineSource;
import com.infinevo.payroll.payrun.PayLine;
import com.infinevo.payroll.payrun.PayRunDays;
import com.infinevo.payroll.payrun.PayRunEmployeeContext;
import com.infinevo.payroll.payrun.PayRunType;
import com.infinevo.payroll.priorpayroll.PriorPayrollTaxQuery;
import com.infinevo.payroll.salary.EmployeeStatutoryProfileService;
import com.infinevo.payroll.salary.SalaryVersionResponse;
import com.infinevo.payroll.salary.StatutoryProfileResponse;
import com.infinevo.payroll.statutory.settings.SettingSource;
import com.infinevo.payroll.statutory.settings.StatutorySettingsService;
import com.infinevo.payroll.statutory.settings.TdsSettingResponse;
import com.infinevo.payroll.taxcalc.TaxRegime;
import com.infinevo.payroll.taxdeclaration.FinancialYear;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link TaxLineContributor} (W-36.1 §7).
 *
 * <p>Covers the hand calculations in spec §7:
 * <ul>
 *   <li>Annual tax 120,000, ytd 0, period 2026-04 ⇒ 12 months ⇒ 10,000.0000</li>
 *   <li>Period 2026-10, ytd 60,000 ⇒ 6 months ⇒ 10,000.0000</li>
 *   <li>Ytd 70,000 in 2026-10 ⇒ 8,333.3333</li>
 *   <li>Ytd ≥ annual ⇒ no line</li>
 *   <li>Period before effective_from_period ⇒ no line</li>
 *   <li>No active record ⇒ no line</li>
 *   <li>March with remaining 1,234.5 ⇒ one line of 1,234.5000</li>
 *   <li>W-38.2: imported TDS counts in ytd — 60,000 ⇒ 10,000.0000, 70,000 ⇒ 8,333.3333, ≥ annual ⇒ no line</li>
 *   <li>D-141: company TDS off, or the employee not TDS applicable ⇒ no line and no note</li>
 *   <li>W-125.4: no valid PAN ⇒ the line spreads 20% of taxable income when that is above the annual tax</li>
 * </ul>
 */
class TaxLineContributorTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID PAYRUN_ID = UUID.randomUUID();
    private static final UUID EMPLOYEE_ID = UUID.randomUUID();

    private EmployeeTdsService tdsService;
    private static final FinancialYear FY_2026 = FinancialYear.parse("2026-2027");

    private EmployeePayRunLineRepository lineRepository;
    private PriorPayrollTaxQuery priorTax;
    private StatutorySettingsService statutorySettingsService;
    private EmployeeStatutoryProfileService profileService;
    private EmployeeIdentificationService identificationService;
    private TaxLineContributor contributor;

    @BeforeEach
    void setUp() {
        tdsService = mock(EmployeeTdsService.class);
        lineRepository = mock(EmployeePayRunLineRepository.class);
        priorTax = mock(PriorPayrollTaxQuery.class);
        when(priorTax.total(any(), any(), any())).thenReturn(BigDecimal.ZERO);
        statutorySettingsService = mock(StatutorySettingsService.class);
        profileService = mock(EmployeeStatutoryProfileService.class);
        companyTds(true);
        when(profileService.isTdsApplicable(EMPLOYEE_ID)).thenReturn(true);
        identificationService = mock(EmployeeIdentificationService.class);
        pan("ABCDE1234F");
        contributor = new TaxLineContributor(
                tdsService, lineRepository, priorTax, statutorySettingsService, profileService, identificationService);
    }

    @Test
    @DisplayName("April 2026, annual tax 120,000, ytd 0: 12 months remaining ⇒ 10,000.0000 deduction")
    void aprilFullYearSpread() {
        YearMonth period = YearMonth.of(2026, 4);
        EmployeeTds record = record("2026-2027", new BigDecimal("120000.0000"), "2026-04");
        when(tdsService.active(EMPLOYEE_ID, "2026-2027")).thenReturn(Optional.of(record));
        when(lineRepository.sumTaxLines(TENANT, EMPLOYEE_ID, "2026-04", "2026-04", PAYRUN_ID))
                .thenReturn(BigDecimal.ZERO);

        PayRunEmployeeContext ctx = context(period);
        List<PayLine> lines = contributor.contribute(ctx);

        assertThat(lines).hasSize(1);
        PayLine line = lines.get(0);
        assertThat(line.kind()).isEqualTo(LineKind.DEDUCTION);
        assertThat(line.source()).isEqualTo(LineSource.TAX);
        assertThat(line.componentCode()).isEqualTo("TDS");
        assertThat(line.componentName()).isEqualTo("Tax deducted at source");
        assertThat(line.amount().raw()).isEqualByComparingTo("10000.0000");
        assertThat(line.taxable()).isFalse();
    }

    @Test
    @DisplayName("October 2026, annual tax 120,000, ytd 60,000: 6 months remaining ⇒ 10,000.0000 deduction")
    void octoberRemainingSixMonths() {
        YearMonth period = YearMonth.of(2026, 10);
        EmployeeTds record = record("2026-2027", new BigDecimal("120000.0000"), "2026-04");
        when(tdsService.active(EMPLOYEE_ID, "2026-2027")).thenReturn(Optional.of(record));
        when(lineRepository.sumTaxLines(TENANT, EMPLOYEE_ID, "2026-04", "2026-10", PAYRUN_ID))
                .thenReturn(new BigDecimal("60000.0000"));

        PayRunEmployeeContext ctx = context(period);
        List<PayLine> lines = contributor.contribute(ctx);

        assertThat(lines).hasSize(1);
        assertThat(lines.get(0).amount().raw()).isEqualByComparingTo("10000.0000");
    }

    @Test
    @DisplayName("October 2026, annual tax 120,000, ytd 70,000: 50,000 / 6 ⇒ 8,333.3333 deduction")
    void octoberWithDifferentYtd() {
        YearMonth period = YearMonth.of(2026, 10);
        EmployeeTds record = record("2026-2027", new BigDecimal("120000.0000"), "2026-04");
        when(tdsService.active(EMPLOYEE_ID, "2026-2027")).thenReturn(Optional.of(record));
        when(lineRepository.sumTaxLines(TENANT, EMPLOYEE_ID, "2026-04", "2026-10", PAYRUN_ID))
                .thenReturn(new BigDecimal("70000.0000"));

        PayRunEmployeeContext ctx = context(period);
        List<PayLine> lines = contributor.contribute(ctx);

        assertThat(lines).hasSize(1);
        assertThat(lines.get(0).amount().raw()).isEqualByComparingTo("8333.3333");
    }

    @Test
    @DisplayName("Ytd >= annual tax: remaining <= 0 produces no tax line")
    void ytdMeetsOrExceedsAnnualTaxProducesNoLine() {
        YearMonth period = YearMonth.of(2026, 11);
        EmployeeTds record = record("2026-2027", new BigDecimal("120000.0000"), "2026-04");
        when(tdsService.active(EMPLOYEE_ID, "2026-2027")).thenReturn(Optional.of(record));
        when(lineRepository.sumTaxLines(TENANT, EMPLOYEE_ID, "2026-04", "2026-11", PAYRUN_ID))
                .thenReturn(new BigDecimal("120000.0000"));

        PayRunEmployeeContext ctx = context(period);
        assertThat(contributor.contribute(ctx)).isEmpty();

        // Also when YTD exceeds annual tax
        when(lineRepository.sumTaxLines(TENANT, EMPLOYEE_ID, "2026-04", "2026-11", PAYRUN_ID))
                .thenReturn(new BigDecimal("125000.0000"));
        assertThat(contributor.contribute(ctx)).isEmpty();
    }

    @Test
    @DisplayName("Period before effective_from_period produces no tax line")
    void periodBeforeEffectiveFromPeriodProducesNoLine() {
        YearMonth period = YearMonth.of(2026, 5);
        EmployeeTds record = record("2026-2027", new BigDecimal("120000.0000"), "2026-06");
        when(tdsService.active(EMPLOYEE_ID, "2026-2027")).thenReturn(Optional.of(record));

        PayRunEmployeeContext ctx = context(period);
        assertThat(contributor.contribute(ctx)).isEmpty();
    }

    @Test
    @DisplayName("No active TDS record produces no tax line")
    void noActiveRecordProducesNoLine() {
        YearMonth period = YearMonth.of(2026, 7);
        when(tdsService.active(EMPLOYEE_ID, "2026-2027")).thenReturn(Optional.empty());

        PayRunEmployeeContext ctx = context(period);
        assertThat(contributor.contribute(ctx)).isEmpty();
    }

    @Test
    @DisplayName("Off-cycle run produces no tax line, even with an active record")
    void offCycleRunProducesNoLine() {
        YearMonth period = YearMonth.of(2026, 4);
        EmployeeTds record = record("2026-2027", new BigDecimal("120000.0000"), "2026-04");
        when(tdsService.active(EMPLOYEE_ID, "2026-2027")).thenReturn(Optional.of(record));

        PayRunEmployeeContext ctx = context(period, PayRunType.OFF_CYCLE);
        assertThat(contributor.contribute(ctx)).isEmpty();
        verifyNoInteractions(lineRepository);
    }

    @Test
    @DisplayName("W-90.3: a final settlement run produces no tax line and no note; its TDS arrives as a pay input")
    void finalSettlementRunProducesNoLine() {
        YearMonth period = YearMonth.of(2026, 4);
        EmployeeTds record = record("2026-2027", new BigDecimal("120000.0000"), "2026-04");
        when(tdsService.active(EMPLOYEE_ID, "2026-2027")).thenReturn(Optional.of(record));

        PayRunEmployeeContext ctx = context(period, PayRunType.FINAL_SETTLEMENT);
        assertThat(contributor.contribute(ctx)).isEmpty();
        assertThat(contributor.note(ctx)).isNull();
        verifyNoInteractions(lineRepository, tdsService);
        // The settlement's TAX_DEDUCTION input is written under this contributor's own code and name.
        assertThat(TaxLineContributor.COMPONENT_CODE).isEqualTo("TDS");
        assertThat(TaxLineContributor.COMPONENT_NAME).isEqualTo("Tax deducted at source");
    }

    @Test
    @DisplayName("W-128.3: a pending suggestion is said on the row, unless the W-90 final settlement settled the tax")
    void pendingSuggestionIsNoted() {
        YearMonth period = YearMonth.of(2026, 12);
        EmployeeTds record = record("2026-2027", new BigDecimal("2193600.7500"), "2026-12");
        record.suggest(
                TaxRegime.NEW,
                null,
                new BigDecimal("8887000.0000"),
                new BigDecimal("8812000.0000"),
                new BigDecimal("2224800.0000"),
                "TAXABLE_PAY_CHANGED",
                Instant.parse("2026-12-29T10:00:00Z"),
                "system");
        when(tdsService.active(EMPLOYEE_ID, "2026-2027")).thenReturn(Optional.of(record));

        String note = contributor.note(context(period));
        assertThat(note)
                .isEqualTo("TDS suggestion pending: annual tax 2224800.00 suggested on 2026-12-29;"
                        + " the officer's figure is used until it is applied");
        assertThat(TaxLineContributor.maskSuggestionNote(note)).doesNotContain("2224800");

        // Settled: the officer's figure is not used in this run, so the settled note is the true one.
        contributor.setFinalTaxSettled(List.of((tenant, employee, month) -> Optional.of(new BigDecimal("0.00"))));
        assertThat(contributor.note(context(period)))
                .isEqualTo("Final tax was settled in the full and final settlement");
        assertThat(contributor.contribute(context(period))).isEmpty();
    }

    @Test
    @DisplayName("W-90: final tax settled and nothing deducted before: no TDS line, and the row says why")
    void finalTaxSettledDeductsNothing() {
        YearMonth period = YearMonth.of(2026, 10);
        when(tdsService.active(EMPLOYEE_ID, "2026-2027"))
                .thenReturn(Optional.of(record("2026-2027", new BigDecimal("120000.0000"), "2026-04")));
        contributor.setFinalTaxSettled(List.of((tenant, employee, month) ->
                tenant.equals(TENANT) && employee.equals(EMPLOYEE_ID) && month.equals(period)
                        ? Optional.of(new BigDecimal("0.00"))
                        : Optional.empty()));

        assertThat(contributor.contribute(context(period))).isEmpty();
        assertThat(contributor.note(context(period)))
                .isEqualTo("Final tax was settled in the full and final settlement");
        // The spread is never worked out: nothing is read from the lines.
        verifyNoInteractions(lineRepository);

        // The month before the exit month is not settled: the monthly share as always, and no note.
        YearMonth before = YearMonth.of(2026, 9);
        when(lineRepository.sumTaxLines(TENANT, EMPLOYEE_ID, "2026-04", "2026-09", PAYRUN_ID))
                .thenReturn(new BigDecimal("50000.0000"));
        assertThat(contributor.contribute(context(before))).hasSize(1);
        assertThat(contributor.note(context(before))).isNull();
    }

    @Test
    @DisplayName("W-90: final tax settled net of what this run had deducted: the run keeps that amount, no more")
    void finalTaxSettledKeepsWhatWasDeducted() {
        YearMonth period = YearMonth.of(2026, 10);
        when(tdsService.active(EMPLOYEE_ID, "2026-2027"))
                .thenReturn(Optional.of(record("2026-2027", new BigDecimal("120000.0000"), "2026-04")));
        contributor.setFinalTaxSettled(List.of((tenant, employee, month) -> Optional.of(new BigDecimal("10000.00"))));

        List<PayLine> lines = contributor.contribute(context(period));

        assertThat(lines).hasSize(1);
        assertThat(lines.get(0).source()).isEqualTo(LineSource.TAX);
        assertThat(lines.get(0).componentCode()).isEqualTo("TDS");
        assertThat(lines.get(0).amount().raw()).isEqualByComparingTo("10000.00");
        assertThat(contributor.note(context(period)))
                .isEqualTo("Final tax was settled in the full and final settlement");
        verifyNoInteractions(lineRepository);
        // The settlement run itself is not a regular run and is not asked.
        assertThat(contributor.contribute(context(period, PayRunType.FINAL_SETTLEMENT)))
                .isEmpty();
    }

    @Test
    @DisplayName("No active record: the row is noted; with a record, or off-cycle, it is not")
    void noteSaysWhenThereIsNoRecord() {
        YearMonth period = YearMonth.of(2026, 7);
        when(tdsService.active(EMPLOYEE_ID, "2026-2027")).thenReturn(Optional.empty());
        assertThat(contributor.note(context(period))).isEqualTo("No TDS record for 2026-2027");
        assertThat(contributor.note(context(period, PayRunType.OFF_CYCLE))).isNull();

        when(tdsService.active(EMPLOYEE_ID, "2026-2027"))
                .thenReturn(Optional.of(record("2026-2027", new BigDecimal("120000.0000"), "2026-04")));
        assertThat(contributor.note(context(period))).isNull();
    }

    @Test
    @DisplayName("March 2027 with remaining 1,234.50: 1 month remaining ⇒ 1,234.5000 deduction")
    void marchRemainingSingleMonth() {
        YearMonth period = YearMonth.of(2027, 3);
        EmployeeTds record = record("2026-2027", new BigDecimal("100000.0000"), "2026-04");
        when(tdsService.active(EMPLOYEE_ID, "2026-2027")).thenReturn(Optional.of(record));
        when(lineRepository.sumTaxLines(TENANT, EMPLOYEE_ID, "2026-04", "2027-03", PAYRUN_ID))
                .thenReturn(new BigDecimal("98765.5000")); // 100,000 - 98,765.50 = 1,234.50

        PayRunEmployeeContext ctx = context(period);
        List<PayLine> lines = contributor.contribute(ctx);

        assertThat(lines).hasSize(1);
        assertThat(lines.get(0).amount().raw()).isEqualByComparingTo("1234.5000");
    }

    @Test
    @DisplayName("D-145: remaining 0.0001 over 12 months still writes a line, of 0.0000, as before the shared spread")
    void tinyRemainderStillWritesLine() {
        YearMonth period = YearMonth.of(2026, 4);
        EmployeeTds record = record("2026-2027", new BigDecimal("120000.0000"), "2026-04");
        when(tdsService.active(EMPLOYEE_ID, "2026-2027")).thenReturn(Optional.of(record));
        when(lineRepository.sumTaxLines(TENANT, EMPLOYEE_ID, "2026-04", "2026-04", PAYRUN_ID))
                .thenReturn(new BigDecimal("119999.9999"));

        List<PayLine> lines = contributor.contribute(context(period));

        assertThat(lines).hasSize(1);
        assertThat(lines.get(0).amount().raw()).isEqualByComparingTo("0.0000");
    }

    @Test
    @DisplayName("W-38.2: October 2026, no runs, imported 10,000 for each of April-September ⇒ 10,000.0000")
    void importedTaxCountsAsAlreadyDeducted() {
        YearMonth period = YearMonth.of(2026, 10);
        EmployeeTds record = record("2026-2027", new BigDecimal("120000.0000"), "2026-04");
        when(tdsService.active(EMPLOYEE_ID, "2026-2027")).thenReturn(Optional.of(record));
        when(lineRepository.sumTaxLines(TENANT, EMPLOYEE_ID, "2026-04", "2026-10", PAYRUN_ID))
                .thenReturn(BigDecimal.ZERO);
        // 10,000 for each of 2026-04 .. 2026-09
        when(priorTax.total(TENANT, EMPLOYEE_ID, FY_2026)).thenReturn(new BigDecimal("60000.0000"));

        List<PayLine> lines = contributor.contribute(context(period));

        assertThat(lines).hasSize(1);
        assertThat(lines.get(0).amount().raw()).isEqualByComparingTo("10000.0000");
    }

    @Test
    @DisplayName("W-38.2: October 2026, no runs, imported 70,000 ⇒ 50,000 / 6 ⇒ 8,333.3333")
    void importedSeventyThousand() {
        YearMonth period = YearMonth.of(2026, 10);
        EmployeeTds record = record("2026-2027", new BigDecimal("120000.0000"), "2026-04");
        when(tdsService.active(EMPLOYEE_ID, "2026-2027")).thenReturn(Optional.of(record));
        when(lineRepository.sumTaxLines(TENANT, EMPLOYEE_ID, "2026-04", "2026-10", PAYRUN_ID))
                .thenReturn(BigDecimal.ZERO);
        when(priorTax.total(TENANT, EMPLOYEE_ID, FY_2026)).thenReturn(new BigDecimal("70000.0000"));

        List<PayLine> lines = contributor.contribute(context(period));

        assertThat(lines).hasSize(1);
        assertThat(lines.get(0).amount().raw()).isEqualByComparingTo("8333.3333");
    }

    @Test
    @DisplayName("W-38.2: imported TDS at or above the annual tax ⇒ no tax line")
    void importedAtOrAboveAnnualProducesNoLine() {
        YearMonth period = YearMonth.of(2026, 10);
        EmployeeTds record = record("2026-2027", new BigDecimal("120000.0000"), "2026-04");
        when(tdsService.active(EMPLOYEE_ID, "2026-2027")).thenReturn(Optional.of(record));
        when(lineRepository.sumTaxLines(TENANT, EMPLOYEE_ID, "2026-04", "2026-10", PAYRUN_ID))
                .thenReturn(BigDecimal.ZERO);

        when(priorTax.total(TENANT, EMPLOYEE_ID, FY_2026)).thenReturn(new BigDecimal("120000.0000"));
        assertThat(contributor.contribute(context(period))).isEmpty();

        when(priorTax.total(TENANT, EMPLOYEE_ID, FY_2026)).thenReturn(new BigDecimal("130000.0000"));
        assertThat(contributor.contribute(context(period))).isEmpty();
    }

    @Test
    @DisplayName("D-141: company TDS off ⇒ no line with an active record, and no note without one")
    void companySwitchOffHoldsLineAndNote() {
        YearMonth period = YearMonth.of(2026, 10);
        companyTds(false);
        when(tdsService.active(EMPLOYEE_ID, "2026-2027"))
                .thenReturn(Optional.of(record("2026-2027", new BigDecimal("120000.0000"), "2026-04")));

        assertThat(contributor.contribute(context(period))).isEmpty();
        assertThat(contributor.note(context(period))).isNull();
        verifyNoInteractions(lineRepository);

        when(tdsService.active(EMPLOYEE_ID, "2026-2027")).thenReturn(Optional.empty());
        assertThat(contributor.note(context(period))).isNull();
        verify(profileService, never()).isTdsApplicable(any());
    }

    @Test
    @DisplayName("D-141: employee not TDS applicable ⇒ no line with an active record, and no note without one")
    void employeeFlagOffHoldsLineAndNote() {
        YearMonth period = YearMonth.of(2026, 10);
        when(profileService.isTdsApplicable(EMPLOYEE_ID)).thenReturn(false);
        when(tdsService.active(EMPLOYEE_ID, "2026-2027"))
                .thenReturn(Optional.of(record("2026-2027", new BigDecimal("120000.0000"), "2026-04")));

        assertThat(contributor.contribute(context(period))).isEmpty();
        verifyNoInteractions(lineRepository);

        when(tdsService.active(EMPLOYEE_ID, "2026-2027")).thenReturn(Optional.empty());
        assertThat(contributor.note(context(period))).isNull();
    }

    @Test
    @DisplayName("D-141: the profile carried on the context decides, without a read")
    void profileOnContextDecides() {
        YearMonth period = YearMonth.of(2026, 10);
        when(tdsService.active(EMPLOYEE_ID, "2026-2027"))
                .thenReturn(Optional.of(record("2026-2027", new BigDecimal("120000.0000"), "2026-04")));
        when(lineRepository.sumTaxLines(TENANT, EMPLOYEE_ID, "2026-04", "2026-10", PAYRUN_ID))
                .thenReturn(new BigDecimal("60000.0000"));

        assertThat(contributor.contribute(context(period).withStatutoryProfile(profile(false))))
                .isEmpty();
        assertThat(contributor.contribute(context(period).withStatutoryProfile(profile(true))))
                .hasSize(1);
        verify(profileService, never()).isTdsApplicable(any());
    }

    @Test
    @DisplayName("D-141: both switches on ⇒ unchanged, 10,000.0000 in October and the note when no record")
    void bothOnUnchanged() {
        YearMonth period = YearMonth.of(2026, 10);
        when(tdsService.active(EMPLOYEE_ID, "2026-2027"))
                .thenReturn(Optional.of(record("2026-2027", new BigDecimal("120000.0000"), "2026-04")));
        when(lineRepository.sumTaxLines(TENANT, EMPLOYEE_ID, "2026-04", "2026-10", PAYRUN_ID))
                .thenReturn(new BigDecimal("60000.0000"));

        List<PayLine> lines = contributor.contribute(context(period));
        assertThat(lines).hasSize(1);
        assertThat(lines.get(0).amount().raw()).isEqualByComparingTo("10000.0000");

        when(tdsService.active(EMPLOYEE_ID, "2026-2027")).thenReturn(Optional.empty());
        assertThat(contributor.note(context(period))).isEqualTo("No TDS record for 2026-2027");
    }

    @Test
    @DisplayName("W-125.4: no PAN, annual tax 30,000 on 6,00,000, ytd 15,000 in October ⇒ (1,20,000 − 15,000) / 6")
    void noPanSpreadsTheFloor() {
        YearMonth period = YearMonth.of(2026, 10);
        pan(null);
        when(tdsService.active(EMPLOYEE_ID, "2026-2027"))
                .thenReturn(Optional.of(
                        record("2026-2027", new BigDecimal("600000.0000"), new BigDecimal("30000.0000"), "2026-04")));
        when(lineRepository.sumTaxLines(TENANT, EMPLOYEE_ID, "2026-04", "2026-10", PAYRUN_ID))
                .thenReturn(new BigDecimal("15000.0000"));

        List<PayLine> lines = contributor.contribute(context(period));

        assertThat(lines).hasSize(1);
        assertThat(lines.get(0).amount().raw()).isEqualByComparingTo("17500.0000");
        verify(identificationService).find(EMPLOYEE_ID);
    }

    @Test
    @DisplayName("W-125.4: a malformed PAN counts as none; a lower-case PAN with spaces counts as valid")
    void malformedAndLowerCasePan() {
        YearMonth period = YearMonth.of(2026, 4);
        when(tdsService.active(EMPLOYEE_ID, "2026-2027"))
                .thenReturn(Optional.of(
                        record("2026-2027", new BigDecimal("600000.0000"), new BigDecimal("30000.0000"), "2026-04")));
        when(lineRepository.sumTaxLines(TENANT, EMPLOYEE_ID, "2026-04", "2026-04", PAYRUN_ID))
                .thenReturn(BigDecimal.ZERO);

        pan("ABCDE1234");
        assertThat(contributor.contribute(context(period)).get(0).amount().raw())
                .isEqualByComparingTo("10000.0000");

        pan("  abcde1234f ");
        assertThat(contributor.contribute(context(period)).get(0).amount().raw())
                .isEqualByComparingTo("2500.0000");
    }

    @Test
    @DisplayName("W-125.4: no PAN but the average rate is above 20% ⇒ the annual tax is spread, unchanged")
    void noPanAboveTwentyPercentUnchanged() {
        YearMonth period = YearMonth.of(2026, 4);
        pan(null);
        when(tdsService.active(EMPLOYEE_ID, "2026-2027"))
                .thenReturn(Optional.of(record("2026-2027", new BigDecimal("300000.0000"), "2026-04")));
        when(lineRepository.sumTaxLines(TENANT, EMPLOYEE_ID, "2026-04", "2026-04", PAYRUN_ID))
                .thenReturn(BigDecimal.ZERO);

        assertThat(contributor.contribute(context(period)).get(0).amount().raw())
                .isEqualByComparingTo("25000.0000");
    }

    @Test
    @DisplayName("W-125.4: no PAN and annual tax 0 ⇒ no line, and the PAN is not read")
    void noPanZeroTaxNoLine() {
        YearMonth period = YearMonth.of(2026, 4);
        pan(null);
        when(tdsService.active(EMPLOYEE_ID, "2026-2027"))
                .thenReturn(Optional.of(
                        record("2026-2027", new BigDecimal("600000.0000"), new BigDecimal("0.0000"), "2026-04")));
        when(lineRepository.sumTaxLines(TENANT, EMPLOYEE_ID, "2026-04", "2026-04", PAYRUN_ID))
                .thenReturn(BigDecimal.ZERO);

        assertThat(contributor.contribute(context(period))).isEmpty();
        verifyNoInteractions(identificationService);
    }

    @Test
    @DisplayName("W-125.4: no PAN, company or employee TDS off ⇒ still no line, and the PAN is not read")
    void noPanSwitchesStillWin() {
        YearMonth period = YearMonth.of(2026, 10);
        pan(null);
        when(tdsService.active(EMPLOYEE_ID, "2026-2027"))
                .thenReturn(Optional.of(
                        record("2026-2027", new BigDecimal("600000.0000"), new BigDecimal("30000.0000"), "2026-04")));

        companyTds(false);
        assertThat(contributor.contribute(context(period))).isEmpty();

        companyTds(true);
        when(profileService.isTdsApplicable(EMPLOYEE_ID)).thenReturn(false);
        assertThat(contributor.contribute(context(period))).isEmpty();

        verifyNoInteractions(identificationService);
        verifyNoInteractions(lineRepository);
    }

    private void pan(String panNumber) {
        when(identificationService.find(EMPLOYEE_ID))
                .thenReturn(Optional.of(new EmployeeIdentificationResponse(
                        UUID.randomUUID(),
                        TENANT,
                        EMPLOYEE_ID,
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

    private void companyTds(boolean enabled) {
        when(statutorySettingsService.tds(TENANT))
                .thenReturn(new TdsSettingResponse(null, TENANT, enabled, null, null, SettingSource.DEFAULT));
    }

    private static StatutoryProfileResponse profile(boolean tdsApplicable) {
        return new StatutoryProfileResponse(
                UUID.randomUUID(),
                EMPLOYEE_ID,
                false,
                false,
                false,
                false,
                false,
                false,
                false,
                null,
                null,
                null,
                tdsApplicable);
    }

    private static EmployeeTds record(String fy, BigDecimal annualTax, String effectiveFrom) {
        return record(fy, new BigDecimal("1000000.0000"), annualTax, effectiveFrom);
    }

    private static EmployeeTds record(String fy, BigDecimal taxableIncome, BigDecimal annualTax, String effectiveFrom) {
        return new EmployeeTds(
                TENANT,
                EMPLOYEE_ID,
                fy,
                TaxRegime.NEW,
                TdsSource.OFFICER,
                null,
                new BigDecimal("1200000.0000"),
                taxableIncome,
                annualTax,
                effectiveFrom,
                "test note",
                "tester",
                Instant.now());
    }

    private static PayRunEmployeeContext context(YearMonth period) {
        return context(period, PayRunType.REGULAR);
    }

    private static PayRunEmployeeContext context(YearMonth period, PayRunType runType) {
        EmployeeResponse employee = new EmployeeResponse(
                EMPLOYEE_ID,
                TENANT,
                "EMP-01",
                "Asha",
                null,
                "Rao",
                "FEMALE",
                LocalDate.of(2025, 1, 1),
                null,
                null,
                "asha@example.com",
                null,
                false,
                null,
                null,
                null,
                null,
                Instant.now(),
                Instant.now());

        SalaryVersionResponse version = new SalaryVersionResponse(
                UUID.randomUUID(),
                EMPLOYEE_ID,
                LocalDate.of(2025, 4, 1),
                BigDecimal.valueOf(1200000),
                BigDecimal.valueOf(100000),
                false,
                null,
                null,
                BigDecimal.ZERO,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                null);
        WorkingDayBasisResponse basis = new WorkingDayBasisResponse(
                BigDecimal.valueOf(30), BigDecimal.valueOf(30), UUID.randomUUID(), LopRounding.HALF_UP_2);

        return new PayRunEmployeeContext(
                TENANT,
                PAYRUN_ID,
                UUID.randomUUID(),
                period,
                period.atDay(1),
                period.atEndOfMonth(),
                employee,
                version,
                basis,
                LopRounding.HALF_UP_2,
                List.of(),
                PayRunDays.zero(),
                Set.of(),
                List.of(),
                runType);
    }
}
