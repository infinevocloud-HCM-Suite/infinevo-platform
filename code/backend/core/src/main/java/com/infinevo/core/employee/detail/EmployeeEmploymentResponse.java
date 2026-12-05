package com.infinevo.core.employee.detail;

import com.infinevo.core.org.EmploymentNature;
import com.infinevo.core.org.EmploymentType;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

/**
 * An employee's working arrangement as the API returns it (W-13.2, spec section 4).
 *
 * <p>Output only: {@code id}, {@code tenantId}, {@code employeeId} and the two audit timestamps have
 * no counterpart on {@link EmployeeEmploymentRequest}.
 *
 * <p>W-125.1: the type is the company's list entry — its id, code, name and nature. All four are null
 * when the employee holds none.
 */
public record EmployeeEmploymentResponse(
        UUID id,
        UUID tenantId,
        UUID employeeId,
        String payGrade,
        String workstationId,
        String timeZone,
        LocalTime shiftStartTime,
        LocalTime shiftEndTime,
        String note,
        UUID employmentTypeId,
        String employmentTypeCode,
        String employmentTypeName,
        EmploymentNature employmentTypeNature,
        LocalDate probationEndDate,
        Integer noticePeriodDays,
        Instant createdAt,
        Instant updatedAt) {

    /**
     * The shape before W-125.1, with the old type as its code. Kept so the test stand-ins in {@code hrms} and
     * {@code payroll} that build one with the fourteen arguments still compile; the id, name and nature are null.
     */
    public EmployeeEmploymentResponse(
            UUID id,
            UUID tenantId,
            UUID employeeId,
            String payGrade,
            String workstationId,
            String timeZone,
            LocalTime shiftStartTime,
            LocalTime shiftEndTime,
            String note,
            String employmentTypeCode,
            LocalDate probationEndDate,
            Integer noticePeriodDays,
            Instant createdAt,
            Instant updatedAt) {
        this(
                id,
                tenantId,
                employeeId,
                payGrade,
                workstationId,
                timeZone,
                shiftStartTime,
                shiftEndTime,
                note,
                null,
                employmentTypeCode,
                null,
                null,
                probationEndDate,
                noticePeriodDays,
                createdAt,
                updatedAt);
    }

    /** Repacks a persisted section. The only way one of these is built. */
    public static EmployeeEmploymentResponse from(EmployeeEmployment employment) {
        EmploymentType type = employment.getEmploymentType();
        return new EmployeeEmploymentResponse(
                employment.getId(),
                employment.getTenantId(),
                employment.getEmployee().getId(),
                employment.getPayGrade(),
                employment.getWorkstationId(),
                employment.getTimeZone(),
                employment.getShiftStartTime(),
                employment.getShiftEndTime(),
                employment.getNote(),
                type == null ? null : type.getId(),
                type == null ? employment.getEmploymentTypeCode() : type.getCode(),
                type == null ? null : type.getName(),
                type == null ? null : type.getNature(),
                employment.getProbationEndDate(),
                employment.getNoticePeriodDays(),
                employment.getCreatedAt(),
                employment.getUpdatedAt());
    }
}
