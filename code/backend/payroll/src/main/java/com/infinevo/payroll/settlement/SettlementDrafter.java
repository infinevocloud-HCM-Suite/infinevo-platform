package com.infinevo.payroll.settlement;

import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.detail.EmployeeEmploymentResponse;
import com.infinevo.core.employee.detail.EmployeeEmploymentService;
import com.infinevo.core.leave.LeaveBalanceResponse;
import com.infinevo.core.leave.LeaveBalanceService;
import com.infinevo.payroll.gratuity.GratuityEstimateRequest;
import com.infinevo.payroll.gratuity.GratuityEstimateResponse;
import com.infinevo.payroll.gratuity.GratuityService;
import com.infinevo.payroll.salary.SalaryNotFoundException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.Period;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Drafts the system lines of a settlement (W-90.3 §4, §5): leave encashment, gratuity, and notice pay
 * or notice recovery. It reads and calculates; it saves nothing. The final tax line is
 * {@link SettlementTaxCalculator}'s.
 *
 * <p>Call it with no transaction open: each read then runs in its own, and a missing salary is an
 * answer here and not a transaction marked for rollback.
 */
@Component
public class SettlementDrafter {

    static final String LABEL_LEAVE = "Leave encashment";
    static final String LABEL_GRATUITY = "Gratuity";
    static final String LABEL_NOTICE_PAY = "Notice pay";
    static final String LABEL_NOTICE_RECOVERY = "Notice recovery";
    static final String LABEL_TDS = "Income tax (TDS)";

    /** The workings key that keeps the drafted tax-free part, so a changed amount can be restored. */
    static final String WORKINGS_TAX_EXEMPT = "taxExemptAmount";

    static final String WORKINGS_LEAVE_TYPES = "leaveTypes";
    static final String WORKINGS_LEAVE_TYPE_ID = "leaveTypeId";
    static final String WORKINGS_DAYS = "days";

    /**
     * What is settled.
     *
     * @param requiredNoticeDays HR's own figure for this settlement; null means the employee's notice period
     */
    public record Request(
            UUID tenantId,
            EmployeeResponse employee,
            LocalDate lastWorkingDay,
            LocalDate noticeGivenOn,
            SettlementReason reason,
            Integer requiredNoticeDays) {}

    /** One drafted line. {@code workings} is JSON text. */
    public record DraftLine(
            SettlementLineCode code,
            SettlementLineKind kind,
            String label,
            BigDecimal amount,
            BigDecimal taxExemptAmount,
            boolean taxable,
            String workings) {}

    /** The drafted lines, and plain sentences saying why a line was not drafted. */
    public record Draft(List<DraftLine> lines, List<String> notes) {}

    private final SettlementWageReader wageReader;
    private final FnfSettingService settingService;
    private final LeaveBalanceService leaveBalanceService;
    private final EmployeeEmploymentService employmentService;
    private final GratuityService gratuityService;
    private final SettlementTaxCalculator taxCalculator;

    public SettlementDrafter(
            SettlementWageReader wageReader,
            FnfSettingService settingService,
            LeaveBalanceService leaveBalanceService,
            EmployeeEmploymentService employmentService,
            GratuityService gratuityService,
            SettlementTaxCalculator taxCalculator) {
        this.wageReader = Objects.requireNonNull(wageReader, "wageReader must not be null");
        this.settingService = Objects.requireNonNull(settingService, "settingService must not be null");
        this.leaveBalanceService = Objects.requireNonNull(leaveBalanceService, "leaveBalanceService must not be null");
        this.employmentService = Objects.requireNonNull(employmentService, "employmentService must not be null");
        this.gratuityService = Objects.requireNonNull(gratuityService, "gratuityService must not be null");
        this.taxCalculator = Objects.requireNonNull(taxCalculator, "taxCalculator must not be null");
    }

    /**
     * @throws SettlementValidationException when no salary is in force on the last working day
     */
    public Draft draft(Request request) {
        Objects.requireNonNull(request, "request must not be null");
        try {
            return doDraft(request);
        } catch (SalaryNotFoundException e) {
            throw new SettlementValidationException(
                    "No salary is in force on the last working day",
                    Map.of(
                            "lastWorkingDay",
                            "the employee has no salary in force on " + request.lastWorkingDay()
                                    + "; add the salary first"));
        }
    }

    private Draft doDraft(Request request) {
        UUID employeeId = request.employee().id();
        LocalDate lastWorkingDay = request.lastWorkingDay();
        SettlementWages wages = wageReader.wagesOn(employeeId, lastWorkingDay);
        FnfSettingValues setting = settingService.get();

        List<DraftLine> lines = new ArrayList<>();
        List<String> notes = new ArrayList<>();

        DraftLine leave = leaveEncashment(request, wages, setting.leaveDayRate());
        if (leave != null) {
            lines.add(leave);
        }
        DraftLine gratuity = gratuity(request, notes);
        if (gratuity != null) {
            lines.add(gratuity);
        }
        DraftLine notice = notice(request, wages, setting.noticeDayRate(), notes);
        if (notice != null) {
            lines.add(notice);
        }
        return new Draft(List.copyOf(lines), List.copyOf(notes));
    }

    private DraftLine leaveEncashment(Request request, SettlementWages wages, LeaveDayRate rule) {
        UUID employeeId = request.employee().id();
        LocalDate lastWorkingDay = request.lastWorkingDay();
        List<LeaveEncashmentCalculator.LeaveDays> leave = new ArrayList<>();
        for (LeaveBalanceResponse balance :
                leaveBalanceService.getBalancesForEmployee(request.tenantId(), employeeId, lastWorkingDay)) {
            // An expired balance (leave type switched off, or past its Valid To) can no longer be taken,
            // so it is not paid out either.
            if (balance.encashable()
                    && !balance.expired()
                    && balance.remainingDays() != null
                    && balance.remainingDays().signum() > 0) {
                leave.add(new LeaveEncashmentCalculator.LeaveDays(
                        balance.leaveTypeId(),
                        balance.leaveTypeCode(),
                        balance.leaveTypeName(),
                        balance.remainingDays()));
            }
        }
        if (leave.isEmpty()) {
            return null;
        }
        boolean death = request.reason() == SettlementReason.DEATH;
        int completedYears = completedYears(request.employee().dateOfJoining(), lastWorkingDay);
        BigDecimal averageSalary = wageReader.averageBasicAndDa(employeeId, lastWorkingDay);
        BigDecimal exemptedEarlier =
                taxCalculator.leaveEncashmentExemptedEarlier(request.tenantId(), employeeId, lastWorkingDay);
        LeaveEncashmentCalculator.Result result = LeaveEncashmentCalculator.calculate(
                leave,
                wages,
                rule,
                new LeaveEncashmentCalculator.ExemptionInput(averageSalary, completedYears, exemptedEarlier, death));
        if (result.amount().signum() <= 0) {
            return null;
        }

        List<Map<String, Object>> types = new ArrayList<>();
        for (LeaveEncashmentCalculator.TypeAmount type : result.types()) {
            Map<String, Object> row = new LinkedHashMap<>();
            // Read back when the settlement is paid: these days come off this leave type's balance.
            row.put(
                    WORKINGS_LEAVE_TYPE_ID,
                    type.leaveTypeId() == null ? null : type.leaveTypeId().toString());
            row.put("leaveTypeCode", type.leaveTypeCode());
            row.put("leaveTypeName", type.leaveTypeName());
            row.put(WORKINGS_DAYS, type.days());
            row.put("amount", type.amount());
            types.add(row);
        }
        Map<String, Object> workings = new LinkedHashMap<>();
        workings.put("rule", result.rateRule().name());
        workings.put("basic", wages.basic());
        workings.put("da", wages.da());
        workings.put("gross", wages.gross());
        workings.put("dayRate", result.dayRate());
        workings.put("days", result.totalDays());
        workings.put(WORKINGS_LEAVE_TYPES, types);
        workings.put("amount", result.amount());
        workings.put("death", death);
        workings.put("completedYears", completedYears);
        workings.put("averageMonthlySalary", averageSalary);
        workings.put("exemptedByEarlierEmployers", exemptedEarlier);
        workings.put("limitLifetimeCeilingLeft", result.ceilingLeft());
        workings.put("limitTenMonthsSalary", result.tenMonthsSalary());
        workings.put("limitThirtyDaysPerYear", result.thirtyDaysPerYearValue());
        workings.put(WORKINGS_TAX_EXEMPT, result.taxExemptAmount());
        workings.put("taxableAmount", result.taxableAmount());
        return new DraftLine(
                SettlementLineCode.LEAVE_ENCASHMENT,
                SettlementLineKind.EARNING,
                LABEL_LEAVE,
                result.amount(),
                result.taxExemptAmount(),
                true,
                SettlementJson.write(workings));
    }

    private DraftLine gratuity(Request request, List<String> notes) {
        GratuityEstimateResponse estimate = gratuityService.estimateGratuity(new GratuityEstimateRequest(
                request.employee().id(),
                request.lastWorkingDay(),
                request.reason().toGratuityReason()));
        if (!estimate.eligible()
                || estimate.grossGratuityPayable() == null
                || estimate.grossGratuityPayable().signum() <= 0) {
            notes.add("No gratuity is due: the employee has " + estimate.completedYears()
                    + " completed years of service on the last working day");
            return null;
        }
        BigDecimal amount = scale(estimate.grossGratuityPayable());
        BigDecimal exempt = scale(estimate.taxExemptAmount()).min(amount);
        Map<String, Object> workings = new LinkedHashMap<>();
        workings.put("completedYears", estimate.completedYears());
        workings.put("exemptFrom5YrRule", estimate.exemptFrom5YrRule());
        workings.put(
                "wageBase",
                estimate.wageBase() == null ? null : estimate.wageBase().name());
        workings.put("lastDrawnBasic", estimate.lastDrawnBasic());
        workings.put("lastDrawnDa", estimate.lastDrawnDa());
        workings.put("monthlyGross", estimate.monthlyGross());
        workings.put("gratuityWage", estimate.gratuityWage());
        workings.put("formula", "gratuity wage x 15 / 26 x completed years");
        workings.put("calculatedAmount", estimate.calculatedAmount());
        workings.put("statutoryCeiling", estimate.statutoryCeiling());
        workings.put("amount", amount);
        workings.put(WORKINGS_TAX_EXEMPT, exempt);
        workings.put("taxableAmount", amount.subtract(exempt));
        return new DraftLine(
                SettlementLineCode.GRATUITY,
                SettlementLineKind.EARNING,
                LABEL_GRATUITY,
                amount,
                exempt,
                true,
                SettlementJson.write(workings));
    }

    private DraftLine notice(Request request, SettlementWages wages, NoticeDayRate rule, List<String> notes) {
        Integer requiredDays = request.requiredNoticeDays() != null
                ? request.requiredNoticeDays()
                : employmentService
                        .find(request.employee().id())
                        .map(EmployeeEmploymentResponse::noticePeriodDays)
                        .orElse(null);
        NoticeCalculator.Result result = NoticeCalculator.calculate(
                requiredDays, request.noticeGivenOn(), request.lastWorkingDay(), request.reason(), wages, rule);
        if (result.direction() == NoticeCalculator.Direction.NONE
                || result.amount().signum() <= 0) {
            if (result.note() != null) {
                notes.add(result.note());
            }
            return null;
        }
        boolean payout = result.direction() == NoticeCalculator.Direction.PAYOUT;
        Map<String, Object> workings = new LinkedHashMap<>();
        workings.put("rule", result.rateRule().name());
        workings.put("basic", wages.basic());
        workings.put("gross", wages.gross());
        workings.put("dayRate", result.dayRate());
        workings.put("requiredDays", result.requiredDays());
        workings.put("requiredDaysSetByHr", request.requiredNoticeDays() != null);
        workings.put(
                "noticeGivenOn",
                request.noticeGivenOn() == null ? null : request.noticeGivenOn().toString());
        workings.put("servedDays", result.servedDays());
        workings.put("shortfallDays", result.shortfallDays());
        workings.put("amount", result.amount());
        return new DraftLine(
                payout ? SettlementLineCode.NOTICE_PAY : SettlementLineCode.NOTICE_RECOVERY,
                payout ? SettlementLineKind.EARNING : SettlementLineKind.DEDUCTION,
                payout ? LABEL_NOTICE_PAY : LABEL_NOTICE_RECOVERY,
                result.amount(),
                scale(BigDecimal.ZERO),
                payout,
                SettlementJson.write(workings));
    }

    /** Full years from the joining date to the last working day, that day included. */
    static int completedYears(LocalDate dateOfJoining, LocalDate lastWorkingDay) {
        if (dateOfJoining == null || lastWorkingDay.isBefore(dateOfJoining)) {
            return 0;
        }
        return Period.between(dateOfJoining, lastWorkingDay.plusDays(1)).getYears();
    }

    private static BigDecimal scale(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP);
    }
}
