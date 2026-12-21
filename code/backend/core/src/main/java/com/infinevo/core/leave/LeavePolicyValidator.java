package com.infinevo.core.leave;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Set;

/**
 * Validates leave policy requests according to W-16.1 specifications.
 */
public final class LeavePolicyValidator {

    /** {@code employee}: the policy is limited to named employees, value = employee id (W-79.1). */
    private static final Set<String> ALLOWED_DIMENSIONS =
            Set.of("department", "designation", "work_location", "employee");

    private LeavePolicyValidator() {}

    public static void validate(LeavePolicyRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Leave policy request must not be null");
        }
        if (request.annualDays() == null || request.annualDays().compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("annualDays must not be null and must be non-negative");
        }
        // effectiveFrom is optional (D-55): LeaveTypeServiceImpl.configurePolicy defaults a missing
        // date to the first day of the tenant's current leave year and refuses one before it.
        if (request.exceedBalanceMode() == null) {
            throw new IllegalArgumentException("exceedBalanceMode must not be null");
        }

        // Exceed balance mode limit enforcement (W-16.1 spec section 4 & 6)
        if (request.exceedBalanceMode() == ExceedBalanceMode.YEAR_END_LIMIT) {
            if (request.exceedBalanceLimitDays() == null) {
                throw new IllegalArgumentException(
                        "exceedBalanceLimitDays is required when exceedBalanceMode is yearEndLimit");
            }
            if (request.exceedBalanceLimitDays().compareTo(BigDecimal.ZERO) < 0) {
                throw new IllegalArgumentException("exceedBalanceLimitDays must be non-negative");
            }
        } else {
            if (request.exceedBalanceLimitDays() != null) {
                throw new IllegalArgumentException(
                        "exceedBalanceLimitDays must be null when exceedBalanceMode is not yearEndLimit");
            }
        }

        // Accrual validation
        if (Boolean.TRUE.equals(request.accrualEnabled())) {
            if (request.accrualFrequency() == null) {
                throw new IllegalArgumentException("accrualFrequency is required when accrual is enabled");
            }
            if (request.accrualUnits() == null || request.accrualUnits().compareTo(BigDecimal.ZERO) <= 0) {
                throw new IllegalArgumentException("accrualUnits must be positive when accrual is enabled");
            }
        }

        // Worked-days accrual validation (W-130)
        if (request.minDaysWorkedForAccrual() != null) {
            if (request.minDaysWorkedForAccrual() < 1 || request.minDaysWorkedForAccrual() > 366) {
                throw new IllegalArgumentException("minDaysWorkedForAccrual must be between 1 and 366");
            }
            if (!Boolean.TRUE.equals(request.accrualEnabled())
                    || request.accrualFrequency() != AccrualFrequency.MONTHLY) {
                throw new IllegalArgumentException(
                        "minDaysWorkedForAccrual requires accrualEnabled=true and accrualFrequency=monthly");
            }
            if (request.workedDaysSource() == null) {
                throw new IllegalArgumentException("workedDaysSource is required when minDaysWorkedForAccrual is set");
            }
            if (request.workedDaysSource() == WorkedDaysSource.TIMESHEET) {
                BigDecimal full = request.timesheetFullDayHours();
                BigDecimal half = request.timesheetHalfDayHours();
                if (full == null
                        || full.compareTo(BigDecimal.ZERO) <= 0
                        || full.compareTo(BigDecimal.valueOf(24)) > 0) {
                    throw new IllegalArgumentException(
                            "timesheetFullDayHours must be > 0 and <= 24 when workedDaysSource is timesheet");
                }
                if (half == null || half.compareTo(BigDecimal.ZERO) <= 0 || half.compareTo(full) >= 0) {
                    throw new IllegalArgumentException(
                            "timesheetHalfDayHours must be > 0 and < timesheetFullDayHours when workedDaysSource is timesheet");
                }
            }
        }

        // Reset validation
        if (Boolean.TRUE.equals(request.resetEnabled())) {
            if (request.resetFrequency() == null) {
                throw new IllegalArgumentException("resetFrequency is required when reset is enabled");
            }
        }

        // Carry forward validation
        if (Boolean.TRUE.equals(request.carryForwardEnabled())) {
            if (request.carryForwardCap() == null || request.carryForwardCap().compareTo(BigDecimal.ZERO) < 0) {
                throw new IllegalArgumentException(
                        "carryForwardCap must be non-negative when carry forward is enabled");
            }
        }

        // Document threshold validation
        if (request.documentRequiredAfterDays() != null) {
            if (!Boolean.TRUE.equals(request.requiresDocument())) {
                throw new IllegalArgumentException(
                        "documentRequiredAfterDays must be null when requiresDocument is false");
            }
            if (request.documentRequiredAfterDays().compareTo(BigDecimal.ZERO) <= 0) {
                throw new IllegalArgumentException("documentRequiredAfterDays must be positive");
            }
        }

        // Eligibility dimensions validation
        if (request.eligibility() != null) {
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (LeavePolicyEligibilityRequest elig : request.eligibility()) {
                if (elig.dimension() == null || elig.dimension().isBlank()) {
                    throw new IllegalArgumentException("Eligibility dimension must not be blank");
                }
                String dim = elig.dimension().trim().toLowerCase(Locale.ROOT);
                if ("employment_type".equals(dim)) {
                    throw new IllegalArgumentException(
                            "employment_type dimension is not supported until employment type master exists");
                }
                if (!ALLOWED_DIMENSIONS.contains(dim)) {
                    throw new IllegalArgumentException("Unsupported eligibility dimension: '" + elig.dimension()
                            + "'. Allowed: department, designation, work_location, employee");
                }
                if (elig.valueId() == null) {
                    throw new IllegalArgumentException("Eligibility valueId must not be null");
                }
                if (!seen.add(dim + ":" + elig.valueId())) {
                    throw new IllegalArgumentException("Eligibility row is repeated: " + dim + " " + elig.valueId());
                }
            }
        }
    }
}
