package com.infinevo.core.leave;

import java.time.LocalDate;

/**
 * Request payload for creating or updating a leave type (W-16.1, spec section 4).
 * {@code encashable} is optional: null means false on create and unchanged on update (W-90.1).
 */
public record LeaveTypeRequest(
        String name,
        String code,
        Boolean isPaid,
        LeaveUnit unit,
        Boolean allowHalfDay,
        LocalDate validFrom,
        LocalDate validTo,
        Boolean isActive,
        LeavePolicyRequest policy,
        Boolean encashable) {

    /** Without the encashable flag: false on create, unchanged on update (W-90.1). */
    public LeaveTypeRequest(
            String name,
            String code,
            Boolean isPaid,
            LeaveUnit unit,
            Boolean allowHalfDay,
            LocalDate validFrom,
            LocalDate validTo,
            Boolean isActive,
            LeavePolicyRequest policy) {
        this(name, code, isPaid, unit, allowHalfDay, validFrom, validTo, isActive, policy, null);
    }

    public LeaveTypeRequest(
            String name,
            String code,
            Boolean isPaid,
            LeaveUnit unit,
            Boolean allowHalfDay,
            LocalDate validFrom,
            LocalDate validTo) {
        this(name, code, isPaid, unit, allowHalfDay, validFrom, validTo, true, null);
    }
}
