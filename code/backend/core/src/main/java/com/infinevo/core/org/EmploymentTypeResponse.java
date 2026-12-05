package com.infinevo.core.org;

import java.time.Instant;
import java.util.UUID;

/**
 * One employment type as the API returns it (W-125.1, spec section 4).
 *
 * @param natureLabel the nature in plain words, so every screen says it the same way
 * @param paidBySalary {@link EmploymentNature#paidBySalary()}
 * @param defaultType true on the company's one default type
 * @param employeeCount how many employment records hold this type — the "in use" column, and what the
 *     form shows before a nature change moves every holder at once (spec section 9)
 */
public record EmploymentTypeResponse(
        UUID id,
        UUID tenantId,
        String code,
        String name,
        EmploymentNature nature,
        String natureLabel,
        boolean paidBySalary,
        boolean defaultType,
        boolean active,
        long employeeCount,
        Instant createdAt,
        Instant updatedAt) {

    /** Repacks a persisted type with its holder count. The only way one of these is built. */
    public static EmploymentTypeResponse from(EmploymentType type, long employeeCount) {
        return new EmploymentTypeResponse(
                type.getId(),
                type.getTenantId(),
                type.getCode(),
                type.getName(),
                type.getNature(),
                type.getNature() == null ? null : type.getNature().label(),
                type.getNature() != null && type.getNature().paidBySalary(),
                type.isDefaultType(),
                type.isActive(),
                employeeCount,
                type.getCreatedAt(),
                type.getUpdatedAt());
    }
}
