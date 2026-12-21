package com.infinevo.core.attendance;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

/**
 * Port: checks whether an employee currently has an open (unclosed) clock session and returns its attendance date
 * (W-130). Declared in {@code core}, implemented by {@code hrms}.
 */
public interface OpenAttendanceSession {

    Optional<LocalDate> openAttendanceDate(UUID tenantId, UUID employeeId);
}
