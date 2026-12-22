package com.infinevo.core.leave;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Response representation of a leave policy matrix (W-16.1).
 */
public record LeavePolicyResponse(
        UUID id,
        UUID leaveTypeId,
        BigDecimal annualDays,
        Boolean accrualEnabled,
        AccrualFrequency accrualFrequency,
        BigDecimal accrualUnits,
        Integer minDaysWorkedForAccrual,
        WorkedDaysSource workedDaysSource,
        boolean accrualCountHolidaysWeekends,
        BigDecimal timesheetFullDayHours,
        BigDecimal timesheetHalfDayHours,
        Boolean resetEnabled,
        ResetFrequency resetFrequency,
        Boolean carryForwardEnabled,
        BigDecimal carryForwardCap,
        Integer carryForwardExpiresAfterMonths,
        boolean requiresDocument,
        BigDecimal documentRequiredAfterDays,
        Integer pastBookingLimitDays,
        Integer futureBookingLimitDays,
        Boolean includeWeekend,
        Boolean includeHoliday,
        ExceedBalanceMode exceedBalanceMode,
        BigDecimal exceedBalanceLimitDays,
        Boolean proRateEnabled,
        BigDecimal maxDaysPerApplication,
        String gender,
        LocalDate effectiveFrom,
        List<LeavePolicyEligibilityResponse> eligibility,
        Instant createdAt,
        Instant updatedAt,
        List<OverdrawnEmployee> overdrawnEmployees) {

    public LeavePolicyResponse(
            UUID id,
            UUID leaveTypeId,
            BigDecimal annualDays,
            Boolean accrualEnabled,
            AccrualFrequency accrualFrequency,
            BigDecimal accrualUnits,
            Boolean resetEnabled,
            ResetFrequency resetFrequency,
            Boolean carryForwardEnabled,
            BigDecimal carryForwardCap,
            Integer carryForwardExpiresAfterMonths,
            boolean requiresDocument,
            Integer pastBookingLimitDays,
            Integer futureBookingLimitDays,
            Boolean includeWeekend,
            Boolean includeHoliday,
            ExceedBalanceMode exceedBalanceMode,
            BigDecimal exceedBalanceLimitDays,
            Boolean proRateEnabled,
            BigDecimal maxDaysPerApplication,
            String gender,
            LocalDate effectiveFrom,
            List<LeavePolicyEligibilityResponse> eligibility,
            Instant createdAt,
            Instant updatedAt,
            List<OverdrawnEmployee> overdrawnEmployees) {
        this(
                id,
                leaveTypeId,
                annualDays,
                accrualEnabled,
                accrualFrequency,
                accrualUnits,
                null,
                null,
                false,
                null,
                null,
                resetEnabled,
                resetFrequency,
                carryForwardEnabled,
                carryForwardCap,
                carryForwardExpiresAfterMonths,
                requiresDocument,
                null,
                pastBookingLimitDays,
                futureBookingLimitDays,
                includeWeekend,
                includeHoliday,
                exceedBalanceMode,
                exceedBalanceLimitDays,
                proRateEnabled,
                maxDaysPerApplication,
                gender,
                effectiveFrom,
                eligibility,
                createdAt,
                updatedAt,
                overdrawnEmployees);
    }

    public LeavePolicyResponse(
            UUID id,
            UUID leaveTypeId,
            BigDecimal annualDays,
            Boolean accrualEnabled,
            AccrualFrequency accrualFrequency,
            BigDecimal accrualUnits,
            Boolean resetEnabled,
            ResetFrequency resetFrequency,
            Boolean carryForwardEnabled,
            BigDecimal carryForwardCap,
            Integer carryForwardExpiresAfterMonths,
            boolean requiresDocument,
            Integer pastBookingLimitDays,
            Integer futureBookingLimitDays,
            Boolean includeWeekend,
            Boolean includeHoliday,
            ExceedBalanceMode exceedBalanceMode,
            BigDecimal exceedBalanceLimitDays,
            Boolean proRateEnabled,
            BigDecimal maxDaysPerApplication,
            String gender,
            LocalDate effectiveFrom,
            List<LeavePolicyEligibilityResponse> eligibility,
            Instant createdAt,
            Instant updatedAt) {
        this(
                id,
                leaveTypeId,
                annualDays,
                accrualEnabled,
                accrualFrequency,
                accrualUnits,
                null,
                null,
                false,
                null,
                null,
                resetEnabled,
                resetFrequency,
                carryForwardEnabled,
                carryForwardCap,
                carryForwardExpiresAfterMonths,
                requiresDocument,
                null,
                pastBookingLimitDays,
                futureBookingLimitDays,
                includeWeekend,
                includeHoliday,
                exceedBalanceMode,
                exceedBalanceLimitDays,
                proRateEnabled,
                maxDaysPerApplication,
                gender,
                effectiveFrom,
                eligibility,
                createdAt,
                updatedAt,
                Collections.emptyList());
    }

    public static LeavePolicyResponse from(LeavePolicy policy, List<LeavePolicyEligibility> eligibilities) {
        return from(policy, eligibilities, Collections.emptyList());
    }

    public static LeavePolicyResponse from(
            LeavePolicy policy,
            List<LeavePolicyEligibility> eligibilities,
            List<OverdrawnEmployee> overdrawnEmployees) {
        if (policy == null) {
            return null;
        }
        List<LeavePolicyEligibilityResponse> eligibilityResponses = eligibilities != null
                ? eligibilities.stream()
                        .map(LeavePolicyEligibilityResponse::from)
                        .toList()
                : Collections.emptyList();

        return new LeavePolicyResponse(
                policy.getId(),
                policy.getLeaveTypeId(),
                policy.getAnnualDays(),
                policy.getAccrualEnabled(),
                policy.getAccrualFrequency(),
                policy.getAccrualUnits(),
                policy.getMinDaysWorkedForAccrual(),
                policy.getWorkedDaysSource(),
                policy.isAccrualCountHolidaysWeekends(),
                policy.getTimesheetFullDayHours(),
                policy.getTimesheetHalfDayHours(),
                policy.getResetEnabled(),
                policy.getResetFrequency(),
                policy.getCarryForwardEnabled(),
                policy.getCarryForwardCap(),
                policy.getCarryForwardExpiresAfterMonths(),
                policy.isRequiresDocument(),
                policy.getDocumentRequiredAfterDays(),
                policy.getPastBookingLimitDays(),
                policy.getFutureBookingLimitDays(),
                policy.getIncludeWeekend(),
                policy.getIncludeHoliday(),
                policy.getExceedBalanceMode(),
                policy.getExceedBalanceLimitDays(),
                policy.getProRateEnabled(),
                policy.getMaxDaysPerApplication(),
                policy.getGender(),
                policy.getEffectiveFrom(),
                eligibilityResponses,
                policy.getCreatedAt(),
                policy.getUpdatedAt(),
                overdrawnEmployees != null ? overdrawnEmployees : Collections.emptyList());
    }
}
