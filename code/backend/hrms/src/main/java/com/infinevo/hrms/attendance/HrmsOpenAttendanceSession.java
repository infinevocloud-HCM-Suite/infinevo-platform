package com.infinevo.hrms.attendance;

import com.infinevo.core.attendance.OpenAttendanceSession;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * HRMS implementation of {@link OpenAttendanceSession} (W-130).
 */
@Component
@Transactional(readOnly = true)
public class HrmsOpenAttendanceSession implements OpenAttendanceSession {

    private final ClockSessionRepository clockSessionRepository;

    public HrmsOpenAttendanceSession(ClockSessionRepository clockSessionRepository) {
        this.clockSessionRepository =
                Objects.requireNonNull(clockSessionRepository, "clockSessionRepository must not be null");
    }

    @Override
    public Optional<LocalDate> openAttendanceDate(UUID tenantId, UUID employeeId) {
        if (tenantId == null || employeeId == null) {
            return Optional.empty();
        }
        return clockSessionRepository
                .findByTenantIdAndEmployeeIdAndClockOutAtIsNullAndVoidedAtIsNull(tenantId, employeeId)
                .map(ClockSession::getAttendanceDate);
    }
}
