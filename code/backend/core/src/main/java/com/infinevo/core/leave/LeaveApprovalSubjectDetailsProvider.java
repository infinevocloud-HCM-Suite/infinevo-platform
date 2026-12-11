package com.infinevo.core.leave;

import com.infinevo.core.approval.ApprovalFlowType;
import com.infinevo.core.approval.ApprovalSubjectDetails;
import com.infinevo.core.approval.ApprovalSubjectDetailsProvider;
import com.infinevo.core.employee.EmployeeService;
import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Supplies leave request details (employee name, leave type, dates, working days, and reason)
 * for escalation warning emails and email-action confirmation pages.
 */
@Component
public class LeaveApprovalSubjectDetailsProvider implements ApprovalSubjectDetailsProvider {

    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

    private final LeaveRequestRepository leaveRequestRepository;
    private final LeaveTypeRepository leaveTypeRepository;
    private final EmployeeService employeeService;

    public LeaveApprovalSubjectDetailsProvider(
            LeaveRequestRepository leaveRequestRepository,
            LeaveTypeRepository leaveTypeRepository,
            EmployeeService employeeService) {
        this.leaveRequestRepository = Objects.requireNonNull(leaveRequestRepository);
        this.leaveTypeRepository = Objects.requireNonNull(leaveTypeRepository);
        this.employeeService = Objects.requireNonNull(employeeService);
    }

    @Override
    public ApprovalFlowType flowType() {
        return ApprovalFlowType.LEAVE;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ApprovalSubjectDetails> details(UUID tenantId, UUID subjectId) {
        if (tenantId == null || subjectId == null) {
            return Optional.empty();
        }
        return leaveRequestRepository.findByIdAndTenantId(subjectId, tenantId).map(req -> {
            Map<UUID, String> names = employeeService.displayNames(List.of(req.getEmployeeId()));
            String requesterName = names != null && names.get(req.getEmployeeId()) != null
                    ? names.get(req.getEmployeeId())
                    : "Employee";
            String leaveTypeName = leaveTypeRepository
                    .findByTenantIdAndId(tenantId, req.getLeaveTypeId())
                    .map(LeaveType::getName)
                    .orElse("Leave");
            String from = req.getFromDate().format(DATE_FORMAT);
            String to = req.getToDate().format(DATE_FORMAT);
            String daysCount = formatDays(req);
            String reason = (req.getReason() != null && !req.getReason().isBlank())
                    ? req.getReason().trim()
                    : "Not specified";
            return new ApprovalSubjectDetails(requesterName, leaveTypeName, from, to, daysCount, reason);
        });
    }

    private static String formatDays(LeaveRequest req) {
        if (req.isHalfDay()) {
            String period = req.getHalfDayPeriod() != null
                    ? " (" + req.getHalfDayPeriod().name().replace('_', ' ').toLowerCase(Locale.ENGLISH) + ")"
                    : "";
            return "0.5 working day" + period;
        }
        BigDecimal days = req.getWorkingDays() != null ? req.getWorkingDays().stripTrailingZeros() : BigDecimal.ONE;
        String num = days.scale() <= 0 ? days.toPlainString() : days.toPlainString();
        return BigDecimal.ONE.compareTo(days) == 0 ? "1 working day" : num + " working days";
    }
}
