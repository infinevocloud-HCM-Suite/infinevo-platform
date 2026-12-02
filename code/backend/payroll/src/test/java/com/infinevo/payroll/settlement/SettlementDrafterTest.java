package com.infinevo.payroll.settlement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmploymentStatus;
import com.infinevo.core.employee.detail.EmployeeEmploymentResponse;
import com.infinevo.core.employee.detail.EmployeeEmploymentService;
import com.infinevo.core.leave.LeaveBalanceResponse;
import com.infinevo.core.leave.LeaveBalanceService;
import com.infinevo.payroll.gratuity.GratuityEstimateRequest;
import com.infinevo.payroll.gratuity.GratuityEstimateResponse;
import com.infinevo.payroll.gratuity.GratuityReason;
import com.infinevo.payroll.gratuity.GratuityService;
import com.infinevo.payroll.gratuity.GratuityWageBase;
import com.infinevo.payroll.salary.SalaryNotFoundException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Drafting the system lines (W-90.3 §4, §5), with every collaborator mocked. The employee joined on
 * 1 April 2018, earns Basic 30,000 in a gross of 60,000, and leaves on 20 August 2025.
 */
class SettlementDrafterTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID EMPLOYEE = UUID.randomUUID();
    private static final LocalDate JOINED = LocalDate.of(2018, 4, 1);
    private static final LocalDate LAST_DAY = LocalDate.of(2025, 8, 20);
    private static final SettlementWages WAGES =
            new SettlementWages(new BigDecimal("30000"), BigDecimal.ZERO, new BigDecimal("60000"));

    private SettlementWageReader wageReader;
    private FnfSettingService settingService;
    private LeaveBalanceService leaveBalanceService;
    private EmployeeEmploymentService employmentService;
    private GratuityService gratuityService;
    private SettlementTaxCalculator taxCalculator;
    private SettlementDrafter drafter;

    @BeforeEach
    void setUp() {
        wageReader = mock(SettlementWageReader.class);
        settingService = mock(FnfSettingService.class);
        leaveBalanceService = mock(LeaveBalanceService.class);
        employmentService = mock(EmployeeEmploymentService.class);
        gratuityService = mock(GratuityService.class);
        taxCalculator = mock(SettlementTaxCalculator.class);
        when(wageReader.wagesOn(EMPLOYEE, LAST_DAY)).thenReturn(WAGES);
        when(wageReader.averageBasicAndDa(EMPLOYEE, LAST_DAY)).thenReturn(new BigDecimal("30000.00"));
        when(settingService.get()).thenReturn(new FnfSettingValues(LeaveDayRate.BASIC_DA_30, NoticeDayRate.GROSS_30));
        when(leaveBalanceService.getBalancesForEmployee(TENANT, EMPLOYEE, LAST_DAY))
                .thenReturn(List.of(balance("EL", "12.00", true), balance("SL", "5.00", false)));
        when(employmentService.find(EMPLOYEE)).thenReturn(Optional.of(employment(60)));
        when(gratuityService.estimateGratuity(any())).thenReturn(estimate(true, "121153.85", "121153.85"));
        when(taxCalculator.leaveEncashmentExemptedEarlier(TENANT, EMPLOYEE, LAST_DAY))
                .thenReturn(new BigDecimal("0.00"));
        drafter = new SettlementDrafter(
                wageReader, settingService, leaveBalanceService, employmentService, gratuityService, taxCalculator);
    }

    @Test
    @DisplayName("Resignation with 30 of 60 notice days served: leave encashment, gratuity and a notice recovery,"
            + " each with its workings")
    void resignationWithShortNotice() {
        SettlementDrafter.Draft draft =
                drafter.draft(request(SettlementReason.RESIGNATION, LocalDate.of(2025, 7, 22), null));

        assertThat(draft.lines())
                .extracting(SettlementDrafter.DraftLine::code)
                .containsExactly(
                        SettlementLineCode.LEAVE_ENCASHMENT,
                        SettlementLineCode.GRATUITY,
                        SettlementLineCode.NOTICE_RECOVERY);
        assertThat(draft.notes()).isEmpty();

        // Only the encashable type: 12 days at 30,000 / 30. Wholly within every tax-free limit.
        SettlementDrafter.DraftLine leave = draft.lines().get(0);
        assertThat(leave.kind()).isEqualTo(SettlementLineKind.EARNING);
        assertThat(leave.label()).isEqualTo("Leave encashment");
        assertThat(leave.amount()).isEqualByComparingTo("12000.00");
        assertThat(leave.taxExemptAmount()).isEqualByComparingTo("12000.00");
        assertThat(leave.taxable()).isTrue();
        JsonNode leaveWorkings = SettlementJson.read(leave.workings());
        assertThat(leaveWorkings.get("rule").asText()).isEqualTo("BASIC_DA_30");
        assertThat(leaveWorkings.get("dayRate").decimalValue()).isEqualByComparingTo("1000.00");
        assertThat(leaveWorkings.get("days").decimalValue()).isEqualByComparingTo("12");
        assertThat(leaveWorkings.get("completedYears").asInt()).isEqualTo(7);
        assertThat(leaveWorkings.get("leaveTypes")).hasSize(1);
        // The id of the leave type rides with its days: the days come off that balance when the settlement is paid.
        assertThat(java.util.UUID.fromString(leaveWorkings
                        .get("leaveTypes")
                        .get(0)
                        .get("leaveTypeId")
                        .asText()))
                .isNotNull();
        assertThat(leaveWorkings.get("leaveTypes").get(0).get("days").decimalValue())
                .isEqualByComparingTo("12");
        assertThat(leaveWorkings.get("taxExemptAmount").decimalValue()).isEqualByComparingTo("12000.00");
        assertThat(leaveWorkings.get("limitTenMonthsSalary").decimalValue()).isEqualByComparingTo("300000.00");

        SettlementDrafter.DraftLine gratuity = draft.lines().get(1);
        assertThat(gratuity.label()).isEqualTo("Gratuity");
        assertThat(gratuity.amount()).isEqualByComparingTo("121153.85");
        assertThat(gratuity.taxExemptAmount()).isEqualByComparingTo("121153.85");
        assertThat(SettlementJson.read(gratuity.workings())
                        .get("completedYears")
                        .asInt())
                .isEqualTo(7);

        // 22 July to 20 August is 30 days served of 60: 30 days at 60,000 / 30, taken after tax.
        SettlementDrafter.DraftLine notice = draft.lines().get(2);
        assertThat(notice.kind()).isEqualTo(SettlementLineKind.DEDUCTION);
        assertThat(notice.label()).isEqualTo("Notice recovery");
        assertThat(notice.amount()).isEqualByComparingTo("60000.00");
        assertThat(notice.taxable()).isFalse();
        JsonNode noticeWorkings = SettlementJson.read(notice.workings());
        assertThat(noticeWorkings.get("requiredDays").asInt()).isEqualTo(60);
        assertThat(noticeWorkings.get("servedDays").asInt()).isEqualTo(30);
        assertThat(noticeWorkings.get("shortfallDays").asInt()).isEqualTo(30);
        assertThat(noticeWorkings.get("requiredDaysSetByHr").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("The company ends the employment without full notice: notice pay, a taxable earning; the notice"
            + " days HR sets win over the employee record")
    void terminationPaysNotice() {
        SettlementDrafter.Draft draft =
                drafter.draft(request(SettlementReason.TERMINATION, LocalDate.of(2025, 8, 11), 30));

        SettlementDrafter.DraftLine notice = draft.lines().get(2);
        assertThat(notice.code()).isEqualTo(SettlementLineCode.NOTICE_PAY);
        assertThat(notice.kind()).isEqualTo(SettlementLineKind.EARNING);
        assertThat(notice.label()).isEqualTo("Notice pay");
        assertThat(notice.taxable()).isTrue();
        // 10 days served of the 30 HR set: 20 days at 2,000.
        assertThat(notice.amount()).isEqualByComparingTo("40000.00");
        assertThat(SettlementJson.read(notice.workings())
                        .get("requiredDaysSetByHr")
                        .asBoolean())
                .isTrue();
    }

    @Test
    @DisplayName("An expired balance and a balance below zero are not encashed: only the live type with days left"
            + " is paid")
    void expiredLeaveIsNotEncashed() {
        when(leaveBalanceService.getBalancesForEmployee(TENANT, EMPLOYEE, LAST_DAY))
                .thenReturn(List.of(
                        balance("EL", "4.00", true),
                        balance("OLD", "20.00", true, true),
                        balance("CO", "-2.00", true)));

        SettlementDrafter.Draft draft = drafter.draft(request(SettlementReason.RESIGNATION, null, null));

        SettlementDrafter.DraftLine leave = draft.lines().get(0);
        assertThat(leave.code()).isEqualTo(SettlementLineCode.LEAVE_ENCASHMENT);
        // 4 days at 30,000 / 30; the 20 expired days and the negative balance are left out.
        assertThat(leave.amount()).isEqualByComparingTo("4000.00");
        JsonNode workings = SettlementJson.read(leave.workings());
        assertThat(workings.get("days").decimalValue()).isEqualByComparingTo("4");
        assertThat(workings.get("leaveTypes")).hasSize(1);
        assertThat(workings.get("leaveTypes").get(0).get("leaveTypeCode").asText())
                .isEqualTo("EL");

        // Only an expired balance: no leave line at all.
        when(leaveBalanceService.getBalancesForEmployee(TENANT, EMPLOYEE, LAST_DAY))
                .thenReturn(List.of(balance("OLD", "20.00", true, true)));
        assertThat(drafter.draft(request(SettlementReason.RESIGNATION, null, null))
                        .lines())
                .extracting(SettlementDrafter.DraftLine::code)
                .doesNotContain(SettlementLineCode.LEAVE_ENCASHMENT);
    }

    @Test
    @DisplayName("Nothing to draft: no encashable leave, no gratuity, no notice date - no lines, and the notes say"
            + " why for gratuity and notice")
    void nothingToDraft() {
        when(leaveBalanceService.getBalancesForEmployee(TENANT, EMPLOYEE, LAST_DAY))
                .thenReturn(List.of(balance("SL", "5.00", false), balance("EL", "0.00", true)));
        when(gratuityService.estimateGratuity(any())).thenReturn(estimate(false, "0.00", "0.00"));

        SettlementDrafter.Draft draft = drafter.draft(request(SettlementReason.RESIGNATION, null, null));

        assertThat(draft.lines()).isEmpty();
        assertThat(draft.notes())
                .containsExactly(
                        "No gratuity is due: the employee has 7 completed years of service on the last working day",
                        "No notice date is recorded, so notice was not worked out");
    }

    @Test
    @DisplayName("Death: leave encashment is wholly tax-free, gratuity is asked for with the same reason, no notice")
    void death() {
        when(wageReader.averageBasicAndDa(EMPLOYEE, LAST_DAY)).thenReturn(new BigDecimal("100.00"));

        SettlementDrafter.Draft draft = drafter.draft(request(SettlementReason.DEATH, null, null));

        SettlementDrafter.DraftLine leave = draft.lines().get(0);
        assertThat(leave.taxExemptAmount()).isEqualByComparingTo(leave.amount());
        assertThat(draft.lines())
                .extracting(SettlementDrafter.DraftLine::code)
                .doesNotContain(SettlementLineCode.NOTICE_PAY, SettlementLineCode.NOTICE_RECOVERY);
        assertThat(draft.notes()).containsExactly("No notice applies to this reason for leaving");
        org.mockito.Mockito.verify(gratuityService)
                .estimateGratuity(new GratuityEstimateRequest(EMPLOYEE, LAST_DAY, GratuityReason.DEATH));
    }

    @Test
    @DisplayName("Leave encashment above a limit: the tax-free part is the limit and the rest is taxable")
    void leaveAboveTheLimit() {
        // An earlier employer already used all but 5,000 of the lifetime ceiling.
        when(taxCalculator.leaveEncashmentExemptedEarlier(TENANT, EMPLOYEE, LAST_DAY))
                .thenReturn(new BigDecimal("2495000.00"));

        SettlementDrafter.DraftLine leave = drafter.draft(request(SettlementReason.RETIREMENT, null, null))
                .lines()
                .get(0);

        assertThat(leave.amount()).isEqualByComparingTo("12000.00");
        assertThat(leave.taxExemptAmount()).isEqualByComparingTo("5000.00");
        assertThat(SettlementJson.read(leave.workings()).get("taxableAmount").decimalValue())
                .isEqualByComparingTo("7000.00");
    }

    @Test
    @DisplayName("No salary in force on the last working day: a validation error on the last working day")
    void noSalary() {
        when(wageReader.wagesOn(EMPLOYEE, LAST_DAY)).thenThrow(new SalaryNotFoundException("no salary"));

        assertThatThrownBy(() -> drafter.draft(request(SettlementReason.RESIGNATION, null, null)))
                .isInstanceOf(SettlementValidationException.class)
                .satisfies(e -> assertThat(((SettlementValidationException) e).getFieldErrors())
                        .containsKey("lastWorkingDay"));
    }

    @Test
    @DisplayName("Completed years count the last working day itself")
    void completedYears() {
        assertThat(SettlementDrafter.completedYears(LocalDate.of(2020, 4, 1), LocalDate.of(2025, 3, 31)))
                .isEqualTo(5);
        assertThat(SettlementDrafter.completedYears(LocalDate.of(2020, 4, 1), LocalDate.of(2025, 3, 30)))
                .isEqualTo(4);
        assertThat(SettlementDrafter.completedYears(null, LAST_DAY)).isZero();
    }

    private static SettlementDrafter.Request request(SettlementReason reason, LocalDate noticeGivenOn, Integer days) {
        EmployeeResponse employee = new EmployeeResponse(
                EMPLOYEE,
                TENANT,
                "E-001",
                "Asha",
                null,
                "Rao",
                "FEMALE",
                JOINED,
                null,
                EmploymentStatus.ACTIVE,
                null,
                null,
                false,
                null,
                null,
                null,
                null,
                Instant.now(),
                Instant.now());
        return new SettlementDrafter.Request(TENANT, employee, LAST_DAY, noticeGivenOn, reason, days);
    }

    private static LeaveBalanceResponse balance(String code, String remaining, boolean encashable) {
        return balance(code, remaining, encashable, false);
    }

    private static LeaveBalanceResponse balance(String code, String remaining, boolean encashable, boolean expired) {
        BigDecimal days = new BigDecimal(remaining);
        return new LeaveBalanceResponse(
                EMPLOYEE,
                UUID.randomUUID(),
                code,
                code + " leave",
                "2025",
                days,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                days,
                null,
                null,
                expired,
                BigDecimal.ZERO,
                days,
                encashable);
    }

    private static EmployeeEmploymentResponse employment(Integer noticeDays) {
        return new EmployeeEmploymentResponse(
                UUID.randomUUID(),
                TENANT,
                EMPLOYEE,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                noticeDays,
                Instant.now(),
                Instant.now());
    }

    private static GratuityEstimateResponse estimate(boolean eligible, String payable, String exempt) {
        return new GratuityEstimateResponse(
                EMPLOYEE,
                JOINED,
                LAST_DAY,
                GratuityReason.RESIGNATION,
                eligible,
                false,
                7,
                GratuityWageBase.BASIC_DA_MIN_HALF_GROSS,
                new BigDecimal("30000.00"),
                new BigDecimal("0.00"),
                new BigDecimal("60000.00"),
                new BigDecimal("30000.00"),
                new BigDecimal(payable),
                new BigDecimal("2000000.00"),
                new BigDecimal(payable),
                new BigDecimal(exempt),
                new BigDecimal("0.00"));
    }
}
