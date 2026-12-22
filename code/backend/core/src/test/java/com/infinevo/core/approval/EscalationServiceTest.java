package com.infinevo.core.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.infinevo.core.employee.Employee;
import com.infinevo.core.employee.EmployeeRepository;
import com.infinevo.core.notification.NotificationEvent;
import com.infinevo.core.notification.NotificationService;
import com.infinevo.core.org.ReportingLineService;
import com.infinevo.core.tenant.TenantBranding;
import com.infinevo.core.tenant.TenantProfileService;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class EscalationServiceTest {

    private ApprovalInstanceRepository instanceRepository;
    private ApprovalDefinitionRepository definitionRepository;
    private ApprovalStepRepository stepRepository;
    private EmployeeRepository employeeRepository;
    private ReportingLineService reportingLineService;
    private HolidayQueryService holidayQueryService;
    private EscalationServiceImpl escalationService;

    private final UUID tenantId = UUID.randomUUID();
    private final UUID instanceId = UUID.randomUUID();
    private final UUID definitionId = UUID.randomUUID();
    private final UUID approverId = UUID.randomUUID();
    private final UUID managerId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        instanceRepository = mock(ApprovalInstanceRepository.class);
        definitionRepository = mock(ApprovalDefinitionRepository.class);
        stepRepository = mock(ApprovalStepRepository.class);
        employeeRepository = mock(EmployeeRepository.class);
        reportingLineService = mock(ReportingLineService.class);
        holidayQueryService = mock(HolidayQueryService.class);

        escalationService = new EscalationServiceImpl(
                instanceRepository,
                definitionRepository,
                stepRepository,
                employeeRepository,
                reportingLineService,
                holidayQueryService);
    }

    @Test
    @DisplayName("a step assigned on Friday with escalate_after_days = 3 is not overdue on Monday")
    void stepUnderThresholdIsUntouched() {
        // Friday 2026-09-18
        LocalDate friday = LocalDate.of(2026, 9, 18);
        Instant fridayInstant = friday.atStartOfDay(ZoneOffset.UTC).toInstant();
        LocalDate monday = LocalDate.of(2026, 9, 21);

        ApprovalStep step = new ApprovalStep(tenantId, instanceId, 0, null, ApproverKind.REPORTING_MANAGER, approverId);
        step.setCreatedAt(fridayInstant);
        step.setUpdatedAt(fridayInstant);

        ApprovalInstance instance = new ApprovalInstance(
                tenantId,
                ApprovalFlowType.LEAVE,
                definitionId,
                new SubjectRef("core.leave_request", UUID.randomUUID()),
                UUID.randomUUID());
        instance.setStatus(InstanceStatus.PENDING);

        ApprovalDefinition definition = new ApprovalDefinition(
                tenantId,
                ApprovalFlowType.LEAVE,
                StepOrdering.SEQUENTIAL,
                List.of(new ApprovalStepDefinition(ApproverKind.REPORTING_MANAGER, null, 3, false)),
                CommentScope.PER_STEP,
                true,
                LocalDate.of(2024, 1, 1),
                "system");

        when(stepRepository.findByTenantIdAndDecisionIsNullOrderByCreatedAtAsc(tenantId))
                .thenReturn(List.of(step));
        when(instanceRepository.findByTenantIdAndId(tenantId, instanceId)).thenReturn(Optional.of(instance));
        when(definitionRepository.findById(definitionId)).thenReturn(Optional.of(definition));

        int escalated = escalationService.escalateOverdueSteps(tenantId, monday);

        assertThat(escalated).isEqualTo(0);
        assertThat(step.getAssigneeEmployeeId()).isEqualTo(approverId);
        assertThat(step.getEscalatedFromEmployeeId()).isNull();
        verify(stepRepository, never()).save(any());
    }

    @Test
    @DisplayName("a step over threshold moves one level up")
    void stepOverThresholdMovesOneLevel() {
        // Friday 2026-09-18
        LocalDate friday = LocalDate.of(2026, 9, 18);
        Instant fridayInstant = friday.atStartOfDay(ZoneOffset.UTC).toInstant();
        // Thursday 2026-09-24 (4 working days elapsed: Mon, Tue, Wed, Thu)
        LocalDate thursday = LocalDate.of(2026, 9, 24);

        ApprovalStep step = new ApprovalStep(tenantId, instanceId, 0, null, ApproverKind.REPORTING_MANAGER, approverId);
        step.setCreatedAt(fridayInstant);
        step.setUpdatedAt(fridayInstant);

        ApprovalInstance instance = new ApprovalInstance(
                tenantId,
                ApprovalFlowType.LEAVE,
                definitionId,
                new SubjectRef("core.leave_request", UUID.randomUUID()),
                UUID.randomUUID());
        instance.setStatus(InstanceStatus.PENDING);

        ApprovalDefinition definition = new ApprovalDefinition(
                tenantId,
                ApprovalFlowType.LEAVE,
                StepOrdering.SEQUENTIAL,
                List.of(new ApprovalStepDefinition(ApproverKind.REPORTING_MANAGER, null, 3, false)),
                CommentScope.PER_STEP,
                true,
                LocalDate.of(2024, 1, 1),
                "system");

        Employee manager = mock(Employee.class);
        when(manager.getId()).thenReturn(managerId);

        when(stepRepository.findByTenantIdAndDecisionIsNullOrderByCreatedAtAsc(tenantId))
                .thenReturn(List.of(step));
        when(instanceRepository.findByTenantIdAndId(tenantId, instanceId)).thenReturn(Optional.of(instance));
        when(definitionRepository.findById(definitionId)).thenReturn(Optional.of(definition));
        when(reportingLineService.chainAbove(approverId, thursday)).thenReturn(List.of(manager));

        int escalated = escalationService.escalateOverdueSteps(tenantId, thursday);

        assertThat(escalated).isEqualTo(1);
        assertThat(step.getAssigneeEmployeeId()).isEqualTo(managerId);
        assertThat(step.getEscalatedFromEmployeeId()).isEqualTo(approverId);
        verify(stepRepository).save(step);
    }

    @Test
    @DisplayName("W-126.5: an overdue role-queue step escalates once, not again on the next day's run")
    void overdueRoleQueueStepEscalatesOnceNotDaily() {
        LocalDate friday = LocalDate.of(2026, 9, 18);
        Instant fridayInstant = friday.atStartOfDay(ZoneOffset.UTC).toInstant();
        LocalDate thursday = LocalDate.of(2026, 9, 24);
        LocalDate nextFriday = LocalDate.of(2026, 9, 25);
        UUID roleId = UUID.randomUUID();
        UUID requesterId = UUID.randomUUID();

        ApprovalStep step = new ApprovalStep(tenantId, instanceId, 0, null, ApproverKind.ROLE, null);
        step.setAssigneeRoleId(roleId);
        step.setCreatedAt(fridayInstant);
        step.setUpdatedAt(fridayInstant);

        ApprovalInstance instance = new ApprovalInstance(
                tenantId,
                ApprovalFlowType.LEAVE,
                definitionId,
                new SubjectRef("core.leave_request", UUID.randomUUID()),
                requesterId);
        instance.setStatus(InstanceStatus.PENDING);

        ApprovalDefinition definition = new ApprovalDefinition(
                tenantId,
                ApprovalFlowType.LEAVE,
                StepOrdering.SEQUENTIAL,
                List.of(new ApprovalStepDefinition(ApproverKind.ROLE, "hr", 3, false)),
                CommentScope.PER_STEP,
                true,
                LocalDate.of(2024, 1, 1),
                "system");

        Employee manager = mock(Employee.class);
        when(manager.getId()).thenReturn(managerId);

        when(stepRepository.findByTenantIdAndDecisionIsNullOrderByCreatedAtAsc(tenantId))
                .thenReturn(List.of(step));
        when(instanceRepository.findByTenantIdAndId(tenantId, instanceId)).thenReturn(Optional.of(instance));
        when(definitionRepository.findById(definitionId)).thenReturn(Optional.of(definition));
        when(reportingLineService.chainAbove(eq(requesterId), any())).thenReturn(List.of(manager));

        assertThat(escalationService.escalateOverdueSteps(tenantId, thursday)).isEqualTo(1);
        // The step stays on the role queue; only the requester's manager is told.
        assertThat(step.getAssigneeRoleId()).isEqualTo(roleId);
        assertThat(step.getAssigneeEmployeeId()).isNull();

        // Next day's run: the clock restarted at the escalation, so nothing happens again.
        assertThat(escalationService.escalateOverdueSteps(tenantId, nextFriday)).isEqualTo(0);
        verify(stepRepository).save(step);
    }

    @Test
    @DisplayName("an approver with no manager above yields unassignable rather than looping")
    void approverWithNoManagerAboveYieldsUnassignable() {
        LocalDate friday = LocalDate.of(2026, 9, 18);
        Instant fridayInstant = friday.atStartOfDay(ZoneOffset.UTC).toInstant();
        LocalDate thursday = LocalDate.of(2026, 9, 24);

        ApprovalStep step = new ApprovalStep(tenantId, instanceId, 0, null, ApproverKind.REPORTING_MANAGER, approverId);
        step.setCreatedAt(fridayInstant);
        step.setUpdatedAt(fridayInstant);

        ApprovalInstance instance = new ApprovalInstance(
                tenantId,
                ApprovalFlowType.LEAVE,
                definitionId,
                new SubjectRef("core.leave_request", UUID.randomUUID()),
                UUID.randomUUID());
        instance.setStatus(InstanceStatus.PENDING);

        ApprovalDefinition definition = new ApprovalDefinition(
                tenantId,
                ApprovalFlowType.LEAVE,
                StepOrdering.SEQUENTIAL,
                List.of(new ApprovalStepDefinition(ApproverKind.REPORTING_MANAGER, null, 3, false)),
                CommentScope.PER_STEP,
                true,
                LocalDate.of(2024, 1, 1),
                "system");

        when(stepRepository.findByTenantIdAndDecisionIsNullOrderByCreatedAtAsc(tenantId))
                .thenReturn(List.of(step));
        when(instanceRepository.findByTenantIdAndId(tenantId, instanceId)).thenReturn(Optional.of(instance));
        when(definitionRepository.findById(definitionId)).thenReturn(Optional.of(definition));
        // No manager in chain
        when(reportingLineService.chainAbove(approverId, thursday)).thenReturn(Collections.emptyList());

        int escalated = escalationService.escalateOverdueSteps(tenantId, thursday);

        assertThat(escalated).isEqualTo(1);
        assertThat(step.getAssigneeEmployeeId()).isNull(); // unassignable
        assertThat(step.getEscalatedFromEmployeeId()).isEqualTo(approverId);
        verify(stepRepository).save(step);
    }

    @Test
    @DisplayName("a holiday from holidaysBetween extends the escalation clock by a day")
    void holidayExtendsEscalationClock() {
        LocalDate friday = LocalDate.of(2026, 9, 18);
        Instant fridayInstant = friday.atStartOfDay(ZoneOffset.UTC).toInstant();
        LocalDate thursday = LocalDate.of(2026, 9, 24);
        LocalDate fridayNext = LocalDate.of(2026, 9, 25);
        LocalDate mondayHoliday = LocalDate.of(2026, 9, 21);

        ApprovalStep step = new ApprovalStep(tenantId, instanceId, 0, null, ApproverKind.REPORTING_MANAGER, approverId);
        step.setCreatedAt(fridayInstant);
        step.setUpdatedAt(fridayInstant);

        ApprovalInstance instance = new ApprovalInstance(
                tenantId,
                ApprovalFlowType.LEAVE,
                definitionId,
                new SubjectRef("core.leave_request", UUID.randomUUID()),
                UUID.randomUUID());
        instance.setStatus(InstanceStatus.PENDING);

        ApprovalDefinition definition = new ApprovalDefinition(
                tenantId,
                ApprovalFlowType.LEAVE,
                StepOrdering.SEQUENTIAL,
                List.of(new ApprovalStepDefinition(ApproverKind.REPORTING_MANAGER, null, 3, false)),
                CommentScope.PER_STEP,
                true,
                LocalDate.of(2024, 1, 1),
                "system");

        Employee manager = mock(Employee.class);
        when(manager.getId()).thenReturn(managerId);

        when(stepRepository.findByTenantIdAndDecisionIsNullOrderByCreatedAtAsc(tenantId))
                .thenReturn(List.of(step));
        when(instanceRepository.findByTenantIdAndId(tenantId, instanceId)).thenReturn(Optional.of(instance));
        when(definitionRepository.findById(definitionId)).thenReturn(Optional.of(definition));
        // Return Monday holiday
        when(holidayQueryService.holidaysBetween(any(), eq(friday), eq(thursday)))
                .thenReturn(List.of(mondayHoliday));
        when(holidayQueryService.holidaysBetween(any(), eq(friday), eq(fridayNext)))
                .thenReturn(List.of(mondayHoliday));
        when(reportingLineService.chainAbove(approverId, fridayNext)).thenReturn(List.of(manager));

        // On Thursday: with Monday holiday, only 3 working days passed (Tue, Wed, Thu) -> untouched!
        int escalatedThursday = escalationService.escalateOverdueSteps(tenantId, thursday);
        assertThat(escalatedThursday).isEqualTo(0);
        assertThat(step.getAssigneeEmployeeId()).isEqualTo(approverId);

        // On FridayNext: 4 working days passed (Tue, Wed, Thu, Fri) -> escalated!
        int escalatedFriday = escalationService.escalateOverdueSteps(tenantId, fridayNext);
        assertThat(escalatedFriday).isEqualTo(1);
        assertThat(step.getAssigneeEmployeeId()).isEqualTo(managerId);
        assertThat(step.getEscalatedFromEmployeeId()).isEqualTo(approverId);
    }

    @Test
    @DisplayName("sends 24h warning email once after 2 working days when escalate_after_days is 3")
    @SuppressWarnings("unchecked")
    void sendsPreEscalationWarningOnceBeforeEscalation() {
        NotificationService notificationService = mock(NotificationService.class);
        ApprovalEmailActionService emailActionService = mock(ApprovalEmailActionService.class);
        when(emailActionService.isSigningConfigured()).thenReturn(true);
        when(emailActionService.issueLinksForStep(eq(tenantId), any(), any(Duration.class)))
                .thenReturn(new ApprovalEmailActionService.EmailActionLinks(
                        "https://app.test/approvals/email-action?token=approve1",
                        "https://app.test/approvals/email-action?token=reject1"));

        ApprovalSubjectDetailsProvider leaveDetails = mock(ApprovalSubjectDetailsProvider.class);
        when(leaveDetails.flowType()).thenReturn(ApprovalFlowType.LEAVE);
        UUID leaveId = UUID.randomUUID();
        when(leaveDetails.details(tenantId, leaveId))
                .thenReturn(Optional.of(new ApprovalSubjectDetails(
                        "Rahul Sharma",
                        "Casual Leave",
                        "15 Dec 2026",
                        "17 Dec 2026",
                        "3 working days",
                        "Family event")));

        escalationService.setNotificationService(notificationService);
        escalationService.setEmailActionService(emailActionService);
        escalationService.setSubjectDetailsProviders(List.of(leaveDetails));
        escalationService.setPortalBaseUrl("https://app.test/approvals");

        LocalDate monday = LocalDate.of(2026, 9, 21);
        Instant mondayInstant = monday.atStartOfDay(ZoneOffset.UTC).toInstant();
        LocalDate wednesday = LocalDate.of(2026, 9, 23); // 2 working days elapsed (Tue, Wed)

        ApprovalStep step = new ApprovalStep(tenantId, instanceId, 0, null, ApproverKind.REPORTING_MANAGER, approverId);
        step.setId(UUID.randomUUID());
        step.setCreatedAt(mondayInstant);
        step.setUpdatedAt(mondayInstant);

        Employee approver = mock(Employee.class);
        when(approver.getFirstName()).thenReturn("Priya");
        when(approver.getLastName()).thenReturn("Verma");
        when(employeeRepository.findById(approverId)).thenReturn(Optional.of(approver));

        ApprovalInstance instance = new ApprovalInstance(
                tenantId,
                ApprovalFlowType.LEAVE,
                definitionId,
                new SubjectRef("leave_request", leaveId),
                UUID.randomUUID());
        instance.setId(instanceId);
        instance.setStatus(InstanceStatus.PENDING);

        ApprovalDefinition definition = new ApprovalDefinition(
                tenantId,
                ApprovalFlowType.LEAVE,
                StepOrdering.SEQUENTIAL,
                List.of(
                        new ApprovalStepDefinition(ApproverKind.REPORTING_MANAGER, null, 3, false),
                        new ApprovalStepDefinition(ApproverKind.ROLE, "hr", 3, false)),
                CommentScope.PER_STEP,
                true,
                LocalDate.of(2024, 1, 1),
                "system");

        when(stepRepository.findByTenantIdAndDecisionIsNullOrderByCreatedAtAsc(tenantId))
                .thenReturn(List.of(step));
        when(instanceRepository.findByTenantIdAndId(tenantId, instanceId)).thenReturn(Optional.of(instance));
        when(definitionRepository.findById(definitionId)).thenReturn(Optional.of(definition));

        int escalated = escalationService.escalateOverdueSteps(tenantId, wednesday);

        assertThat(escalated).isEqualTo(0);
        assertThat(step.getEscalationWarningSentAt()).isNotNull();

        ArgumentCaptor<Map<String, Object>> payloadCaptor = ArgumentCaptor.forClass(Map.class);
        verify(notificationService)
                .compose(eq(NotificationEvent.APPROVAL_ESCALATION_WARNING), eq(approverId), payloadCaptor.capture());
        assertThat(payloadCaptor.getValue())
                .containsEntry("employee_name", "Priya Verma")
                .containsEntry("requester_name", "Rahul Sharma")
                .containsEntry("leave_type", "Casual Leave")
                .containsEntry("next_approver_name", "HR")
                .containsEntry("approve_url", "https://app.test/approvals/email-action?token=approve1")
                .containsEntry("reject_url", "https://app.test/approvals/email-action?token=reject1");

        // Second sweep on the same day must NOT send a duplicate warning
        escalationService.escalateOverdueSteps(tenantId, wednesday);
        verify(notificationService).compose(eq(NotificationEvent.APPROVAL_ESCALATION_WARNING), eq(approverId), any());
    }

    @Test
    @DisplayName("pre-escalation warning includes tenant name and absolute tenant logo URL")
    void preEscalationWarningIncludesTenantLogoUrl() {
        NotificationService notificationService = mock(NotificationService.class);
        ApprovalEmailActionService emailActionService = mock(ApprovalEmailActionService.class);
        TenantProfileService tenantProfileService = mock(TenantProfileService.class);

        when(emailActionService.isSigningConfigured()).thenReturn(true);
        when(emailActionService.issueLinksForStep(eq(tenantId), any(), eq(Duration.ofHours(48))))
                .thenReturn(new ApprovalEmailActionService.EmailActionLinks(
                        "https://app.test/approvals/email-action?token=approve1",
                        "https://app.test/approvals/email-action?token=reject1"));
        when(tenantProfileService.branding())
                .thenReturn(Optional.of(
                        new TenantBranding("Acme Corp", null, UUID.randomUUID(), "/api/v1/documents/download?t=sig1")));

        escalationService.setNotificationService(notificationService);
        escalationService.setEmailActionService(emailActionService);
        escalationService.setTenantProfileService(tenantProfileService);
        escalationService.setPortalBaseUrl("https://app.test/approvals");

        LocalDate monday = LocalDate.of(2026, 9, 21);
        LocalDate wednesday = LocalDate.of(2026, 9, 23);

        UUID instanceId = UUID.randomUUID();
        UUID definitionId = UUID.randomUUID();
        UUID requesterId = UUID.randomUUID();
        UUID approverId = UUID.randomUUID();

        ApprovalInstance instance = new ApprovalInstance(
                tenantId,
                ApprovalFlowType.LEAVE,
                definitionId,
                new SubjectRef("leave_request", UUID.randomUUID()),
                requesterId);
        instance.setId(instanceId);
        instance.setStatus(InstanceStatus.PENDING);

        ApprovalStep step = new ApprovalStep(tenantId, instanceId, 0, null, ApproverKind.REPORTING_MANAGER, approverId);
        step.setId(UUID.randomUUID());
        step.setCreatedAt(monday.atStartOfDay(ZoneOffset.UTC).toInstant());

        ApprovalStepDefinition step1 = new ApprovalStepDefinition(ApproverKind.REPORTING_MANAGER, null, 3, false);
        ApprovalDefinition definition = new ApprovalDefinition(
                tenantId,
                ApprovalFlowType.LEAVE,
                StepOrdering.SEQUENTIAL,
                List.of(step1),
                CommentScope.PER_STEP,
                true,
                LocalDate.of(2024, 1, 1),
                "system");

        when(stepRepository.findByTenantIdAndDecisionIsNullOrderByCreatedAtAsc(tenantId))
                .thenReturn(List.of(step));
        when(instanceRepository.findByTenantIdAndId(tenantId, instanceId)).thenReturn(Optional.of(instance));
        when(definitionRepository.findById(definitionId)).thenReturn(Optional.of(definition));

        escalationService.escalateOverdueSteps(tenantId, wednesday);

        ArgumentCaptor<Map<String, Object>> payloadCaptor = ArgumentCaptor.forClass(Map.class);
        verify(notificationService)
                .compose(eq(NotificationEvent.APPROVAL_ESCALATION_WARNING), eq(approverId), payloadCaptor.capture());
        assertThat(payloadCaptor.getValue())
                .containsEntry("tenant_name", "Acme Corp")
                .containsEntry("tenant_logo_url", "https://app.test/api/v1/documents/download?t=sig1");
    }

    @Test
    @DisplayName("overdue step 1 in 2-step LEAVE workflow escalates to step 2 (HR) and invalidates old email tokens")
    void overdueLeaveStepOneEscalatesToSecondApprover() {
        ApprovalEmailTokenInvalidator invalidator = mock(ApprovalEmailTokenInvalidator.class);
        CoreApproverResolver resolver = mock(CoreApproverResolver.class);
        NotificationService notificationService = mock(NotificationService.class);

        UUID hrEmployeeId = UUID.randomUUID();
        when(resolver.resolve(eq(tenantId), any(), eq(ApproverKind.ROLE), eq("hr")))
                .thenReturn(Optional.of(hrEmployeeId));

        Employee hrEmp = mock(Employee.class);
        when(hrEmp.getFirstName()).thenReturn("HR");
        when(hrEmp.getLastName()).thenReturn("Team");
        when(employeeRepository.findById(hrEmployeeId)).thenReturn(Optional.of(hrEmp));

        escalationService.setEmailTokenInvalidator(invalidator);
        escalationService.setApproverResolver(resolver);
        escalationService.setNotificationService(notificationService);

        LocalDate friday = LocalDate.of(2026, 9, 18);
        Instant fridayInstant = friday.atStartOfDay(ZoneOffset.UTC).toInstant();
        LocalDate thursday = LocalDate.of(2026, 9, 24); // 4 working days -> overdue

        UUID stepId = UUID.randomUUID();
        ApprovalStep step = new ApprovalStep(tenantId, instanceId, 0, null, ApproverKind.REPORTING_MANAGER, approverId);
        step.setId(stepId);
        step.setCreatedAt(fridayInstant);
        step.setUpdatedAt(fridayInstant);

        ApprovalInstance instance = new ApprovalInstance(
                tenantId,
                ApprovalFlowType.LEAVE,
                definitionId,
                new SubjectRef("leave_request", UUID.randomUUID()),
                UUID.randomUUID());
        instance.setId(instanceId);
        instance.setStatus(InstanceStatus.PENDING);

        ApprovalDefinition definition = new ApprovalDefinition(
                tenantId,
                ApprovalFlowType.LEAVE,
                StepOrdering.SEQUENTIAL,
                List.of(
                        new ApprovalStepDefinition(ApproverKind.REPORTING_MANAGER, null, 3, false),
                        new ApprovalStepDefinition(ApproverKind.ROLE, "hr", 3, false)),
                CommentScope.PER_STEP,
                true,
                LocalDate.of(2024, 1, 1),
                "system");

        when(stepRepository.findByTenantIdAndDecisionIsNullOrderByCreatedAtAsc(tenantId))
                .thenReturn(List.of(step));
        when(instanceRepository.findByTenantIdAndId(tenantId, instanceId)).thenReturn(Optional.of(instance));
        when(definitionRepository.findById(definitionId)).thenReturn(Optional.of(definition));
        when(stepRepository.findByTenantIdAndInstanceIdAndStepIndex(tenantId, instanceId, 1))
                .thenReturn(Collections.emptyList());

        int escalated = escalationService.escalateOverdueSteps(tenantId, thursday);

        assertThat(escalated).isEqualTo(1);
        assertThat(step.getDecision()).isEqualTo(ApprovalDecision.APPROVED);
        assertThat(step.getComment()).isEqualTo("Escalated to next approver");
        assertThat(step.getEscalatedFromEmployeeId()).isEqualTo(approverId);
        verify(invalidator).invalidateForStep(tenantId, stepId);

        ArgumentCaptor<ApprovalStep> savedSteps = ArgumentCaptor.forClass(ApprovalStep.class);
        verify(stepRepository, org.mockito.Mockito.times(2)).save(savedSteps.capture());
        ApprovalStep createdHrStep = savedSteps.getAllValues().get(1);
        assertThat(createdHrStep.getStepIndex()).isEqualTo(1);
        assertThat(createdHrStep.getAssigneeEmployeeId()).isEqualTo(hrEmployeeId);
        assertThat(createdHrStep.getEscalatedFromEmployeeId()).isEqualTo(approverId);

        verify(notificationService).compose(eq(NotificationEvent.APPROVAL_ESCALATED), eq(hrEmployeeId), any());
    }
}
