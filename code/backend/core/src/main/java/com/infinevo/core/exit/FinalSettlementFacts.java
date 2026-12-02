package com.infinevo.core.exit;

import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Port: what {@code hrms} may know about a leaver's full and final settlement (W-103 §5). Declared in {@code core},
 * implemented by {@code payroll} and read by {@code hrms} as an optional bean, so neither module references the
 * other ({@code hrms/pom.xml}, {@code payroll/pom.xml}). With no implementation, or for a tenant without Payroll,
 * every answer is empty.
 */
public interface FinalSettlementFacts {

    /** The latest settlement of the employee that is not cancelled, or empty. */
    Optional<FinalSettlement> settlementOf(UUID tenantId, UUID employeeId);

    /**
     * The status of each employee's latest settlement that is not cancelled, for a list (the exits list): an
     * employee with none is absent. The default asks {@link #settlementOf} per employee; payroll answers in one
     * query.
     */
    default Map<UUID, Status> statusesOf(UUID tenantId, Collection<UUID> employeeIds) {
        Map<UUID, Status> statuses = new HashMap<>();
        if (tenantId == null || employeeIds == null) {
            return statuses;
        }
        for (UUID employeeId : employeeIds) {
            if (employeeId != null) {
                settlementOf(tenantId, employeeId).ifPresent(s -> statuses.put(employeeId, s.status()));
            }
        }
        return statuses;
    }

    /** Where a settlement stands. */
    enum Status {
        DRAFT,
        APPROVED,
        PAID
    }

    /**
     * @param lastWorkingDay the last working day the settlement was worked out on
     * @param paidOn the day it was paid; null until {@link Status#PAID}
     */
    record FinalSettlement(Status status, LocalDate lastWorkingDay, LocalDate paidOn) {}
}
