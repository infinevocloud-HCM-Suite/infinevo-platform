package com.infinevo.core.approval;

import com.infinevo.core.employee.Employee;
import com.infinevo.core.employee.EmployeeRepository;
import com.infinevo.core.notification.NotificationEvent;
import com.infinevo.core.notification.NotificationService;
import com.infinevo.core.org.ReportingLineService;
import com.infinevo.core.tenant.TenantBranding;
import com.infinevo.core.tenant.TenantProfileService;
import com.infinevo.shared.tenant.TenantContext;
import java.net.URI;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Production implementation of {@link EscalationService} (W-15.3, spec section 4).
 */
@Service
@Transactional
public class EscalationServiceImpl implements EscalationService {

    private static final Logger log = LoggerFactory.getLogger(EscalationServiceImpl.class);
    private static final String DEFAULT_PORTAL_URL = "/approvals";

    private final ApprovalInstanceRepository instanceRepository;
    private final ApprovalDefinitionRepository definitionRepository;
    private final ApprovalStepRepository stepRepository;
    private final EmployeeRepository employeeRepository;
    private final ReportingLineService reportingLineService;
    private final HolidayQueryService holidayQueryService;

    private NotificationService notificationService;
    private ApprovalEmailActionService emailActionService;
    private ApprovalEmailTokenInvalidator emailTokenInvalidator;
    private CoreApproverResolver approverResolver;
    private DelegationService delegationService;
    private TenantProfileService tenantProfileService;
    private Map<ApprovalFlowType, ApprovalSubjectDetailsProvider> subjectDetailsProviders = Map.of();
    private String portalBaseUrl = DEFAULT_PORTAL_URL;

    @Autowired
    public EscalationServiceImpl(
            ApprovalInstanceRepository instanceRepository,
            ApprovalDefinitionRepository definitionRepository,
            ApprovalStepRepository stepRepository,
            EmployeeRepository employeeRepository,
            ReportingLineService reportingLineService,
            @Autowired(required = false) HolidayQueryService holidayQueryService) {
        this.instanceRepository = Objects.requireNonNull(instanceRepository, "instanceRepository must not be null");
        this.definitionRepository =
                Objects.requireNonNull(definitionRepository, "definitionRepository must not be null");
        this.stepRepository = Objects.requireNonNull(stepRepository, "stepRepository must not be null");
        this.employeeRepository = Objects.requireNonNull(employeeRepository, "employeeRepository must not be null");
        this.reportingLineService =
                Objects.requireNonNull(reportingLineService, "reportingLineService must not be null");
        this.holidayQueryService = holidayQueryService != null ? holidayQueryService : new DefaultHolidayQueryService();
    }

    @Autowired(required = false)
    void setNotificationService(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @Autowired(required = false)
    void setEmailActionService(ApprovalEmailActionService emailActionService) {
        this.emailActionService = emailActionService;
    }

    @Autowired(required = false)
    void setEmailTokenInvalidator(ApprovalEmailTokenInvalidator emailTokenInvalidator) {
        this.emailTokenInvalidator = emailTokenInvalidator;
    }

    @Autowired(required = false)
    void setApproverResolver(CoreApproverResolver approverResolver) {
        this.approverResolver = approverResolver;
    }

    @Autowired(required = false)
    void setDelegationService(DelegationService delegationService) {
        this.delegationService = delegationService;
    }

    @Autowired(required = false)
    void setTenantProfileService(TenantProfileService tenantProfileService) {
        this.tenantProfileService = tenantProfileService;
    }

    @Autowired(required = false)
    void setSubjectDetailsProviders(List<ApprovalSubjectDetailsProvider> providers) {
        Map<ApprovalFlowType, ApprovalSubjectDetailsProvider> map = new EnumMap<>(ApprovalFlowType.class);
        if (providers != null) {
            for (ApprovalSubjectDetailsProvider provider : providers) {
                if (provider != null && provider.flowType() != null) {
                    map.put(provider.flowType(), provider);
                }
            }
        }
        this.subjectDetailsProviders = Map.copyOf(map);
    }

    @Autowired(required = false)
    void setPortalBaseUrl(@Value("${approval.portal.base-url:}") String portalBaseUrl) {
        this.portalBaseUrl =
                (portalBaseUrl != null && !portalBaseUrl.isBlank()) ? portalBaseUrl.trim() : DEFAULT_PORTAL_URL;
    }

    @Override
    public int escalateOverdueSteps(UUID tenantId, LocalDate asOf) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        LocalDate evaluationDate = asOf != null ? asOf : LocalDate.now(ZoneOffset.UTC);

        boolean clearTenant = false;
        if (!TenantContext.isBound()) {
            TenantContext.set(tenantId);
            clearTenant = true;
        }

        try {
            List<ApprovalStep> pendingSteps =
                    stepRepository.findByTenantIdAndDecisionIsNullOrderByCreatedAtAsc(tenantId);
            int escalatedCount = 0;

            for (ApprovalStep step : pendingSteps) {
                UUID assigneeId = step.getAssigneeEmployeeId();
                UUID roleId = step.getAssigneeRoleId();
                if (assigneeId == null && roleId == null) {
                    // Already unassignable, avoid cycling
                    continue;
                }

                Optional<ApprovalInstance> instanceOpt =
                        instanceRepository.findByTenantIdAndId(tenantId, step.getInstanceId());
                if (instanceOpt.isEmpty()) {
                    continue;
                }
                ApprovalInstance instance = instanceOpt.get();
                if (instance.getStatus() != InstanceStatus.PENDING) {
                    continue;
                }

                int threshold = ApprovalStepDefinition.DEFAULT_ESCALATE_AFTER_DAYS;
                List<ApprovalStepDefinition> stepDefs = Collections.emptyList();
                Optional<ApprovalDefinition> defOpt = definitionRepository.findById(instance.getDefinitionId());
                if (defOpt.isPresent() && defOpt.get().getSteps() != null) {
                    stepDefs = defOpt.get().getSteps();
                    if (step.getStepIndex() >= 0 && step.getStepIndex() < stepDefs.size()) {
                        Integer days = stepDefs.get(step.getStepIndex()).getEscalateAfterDays();
                        if (days != null) {
                            threshold = days;
                        }
                    }
                }

                // W-126.5: a role-queue step keeps no person in escalatedFrom, so its clock restarts from the last
                // escalation (updatedAt); otherwise the requester's manager is told again on every daily run.
                Instant baseline = (step.getEscalatedFromEmployeeId() != null
                                        || step.getReassignedFromEmployeeId() != null
                                        || (assigneeId == null && roleId != null))
                                && step.getUpdatedAt() != null
                        ? step.getUpdatedAt()
                        : (step.getCreatedAt() != null ? step.getCreatedAt() : step.getUpdatedAt());
                if (baseline == null) {
                    baseline = Instant.now();
                }
                LocalDate fromDate = baseline.atZone(ZoneOffset.UTC).toLocalDate();

                UUID workLocationId = null;
                Optional<Employee> empOpt =
                        assigneeId != null ? employeeRepository.findById(assigneeId) : Optional.empty();
                if (empOpt.isPresent() && empOpt.get().getWorkLocation() != null) {
                    workLocationId = empOpt.get().getWorkLocation().getId();
                }
                List<LocalDate> holidays =
                        holidayQueryService.holidaysBetween(workLocationId, fromDate, evaluationDate);

                int workingDays = countWorkingDays(fromDate, evaluationDate, holidays);

                if (assigneeId != null
                        && threshold >= 2
                        && step.getEscalationWarningSentAt() == null
                        && workingDays >= (threshold - 1)
                        && workingDays <= threshold) {
                    sendPreEscalationWarning(tenantId, instance, step, stepDefs, empOpt.orElse(null));
                }

                if (workingDays > threshold) {
                    if (emailTokenInvalidator != null) {
                        emailTokenInvalidator.invalidateForStep(tenantId, step.getId());
                    }
                    if (shouldEscalateToNextStep(instance, step, stepDefs)) {
                        escalateToNextStep(tenantId, instance, step, stepDefs, evaluationDate, empOpt.orElse(null));
                    } else {
                        // Overdue! Escalate one level up via ReportingLineService
                        UUID reportingSubjectId = assigneeId != null ? assigneeId : instance.getSubjectEmployeeId();
                        List<Employee> chain = reportingLineService.chainAbove(reportingSubjectId, evaluationDate);
                        step.setEscalatedFromEmployeeId(assigneeId);
                        if (chain != null && !chain.isEmpty() && chain.get(0) != null) {
                            Employee nextManager = chain.get(0);
                            if (assigneeId != null) {
                                step.setAssigneeEmployeeId(nextManager.getId());
                            }
                            step.setEscalationWarningSentAt(null);
                            notifyEscalatedApprover(
                                    tenantId,
                                    instance,
                                    nextManager.getId(),
                                    displayName(
                                            empOpt.orElse(null),
                                            assigneeId == null ? "Role queue" : "Previous approver"));
                        } else if (assigneeId != null) {
                            // An approver with no manager above yields unassignable rather than looping
                            step.setAssigneeEmployeeId(null);
                        }
                        step.setUpdatedAt(Instant.now());
                        stepRepository.save(step);
                    }
                    escalatedCount++;
                }
            }
            return escalatedCount;
        } finally {
            if (clearTenant) {
                TenantContext.clear();
            }
        }
    }

    @Override
    public ApprovalStepResponse reassign(UUID tenantId, UUID instanceId, ApprovalReassignRequest request) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(instanceId, "instanceId must not be null");
        Objects.requireNonNull(request, "request must not be null");

        UUID targetEmployeeId = Objects.requireNonNull(request.employeeId(), "employeeId must not be null");

        Employee target = employeeRepository
                .findById(targetEmployeeId)
                .filter(e -> e.getTenantId().equals(tenantId) && !e.isDeleted())
                .orElseThrow(
                        () -> new IllegalArgumentException("Target employee not found in tenant: " + targetEmployeeId));

        ApprovalInstance instance = instanceRepository
                .findByTenantIdAndId(tenantId, instanceId)
                .orElseThrow(() -> new NoSuchElementException("Approval instance not found: " + instanceId));

        if (instance.getStatus() != InstanceStatus.PENDING) {
            throw new IllegalStateException(
                    "Cannot reassign step for non-pending instance: status is " + instance.getStatus());
        }

        if (targetEmployeeId.equals(instance.getSubjectEmployeeId())) {
            throw new IllegalArgumentException("Target cannot be the requester");
        }

        List<ApprovalStep> steps = stepRepository.findByTenantIdAndInstanceIdOrderByStepIndexAsc(tenantId, instanceId);
        ApprovalStep pendingStep = steps.stream()
                .filter(s -> s.getDecision() == null)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No pending step found for instance " + instanceId));

        Optional<ApprovalStep> escalatedEarlierStep = findEscalatedEarlierStep(steps, pendingStep, targetEmployeeId);
        if (escalatedEarlierStep.isPresent()) {
            return reopenEscalatedStep(
                    tenantId, steps, escalatedEarlierStep.get(), pendingStep, targetEmployeeId, request.reason());
        }

        pendingStep.setReassignedFromEmployeeId(pendingStep.getAssigneeEmployeeId());
        pendingStep.setAssigneeEmployeeId(targetEmployeeId);
        pendingStep.setAssigneeRoleId(null);
        pendingStep.setReassignReason(request.reason());
        pendingStep.setEscalationWarningSentAt(null);
        pendingStep.setUpdatedAt(Instant.now());

        if (emailTokenInvalidator != null) {
            emailTokenInvalidator.invalidateForStep(tenantId, pendingStep.getId());
        }

        ApprovalStep saved = stepRepository.save(pendingStep);
        return ApprovalStepResponse.from(saved);
    }

    private Optional<ApprovalStep> findEscalatedEarlierStep(
            List<ApprovalStep> steps, ApprovalStep pendingStep, UUID targetEmployeeId) {
        if (pendingStep.getStepIndex() <= 0) {
            return Optional.empty();
        }
        return steps.stream()
                .filter(s -> s.getStepIndex() < pendingStep.getStepIndex())
                .filter(s -> s.getDecision() == ApprovalDecision.APPROVED
                        && "Escalated to next approver".equals(s.getComment())
                        && s.getEscalatedFromEmployeeId() != null)
                .filter(s -> targetEmployeeId.equals(s.getEscalatedFromEmployeeId())
                        || targetEmployeeId.equals(s.getAssigneeEmployeeId()))
                .findFirst();
    }

    private ApprovalStepResponse reopenEscalatedStep(
            UUID tenantId,
            List<ApprovalStep> steps,
            ApprovalStep targetStep,
            ApprovalStep pendingStep,
            UUID targetEmployeeId,
            String reason) {
        List<ApprovalStep> downstreamSteps = steps.stream()
                .filter(s -> s.getStepIndex() > targetStep.getStepIndex())
                .filter(s -> s.getDecision() == null || "Escalated to next approver".equals(s.getComment()))
                .toList();

        if (emailTokenInvalidator != null) {
            emailTokenInvalidator.invalidateForStep(tenantId, targetStep.getId());
            for (ApprovalStep downstream : downstreamSteps) {
                emailTokenInvalidator.invalidateForStep(tenantId, downstream.getId());
            }
        }

        if (!downstreamSteps.isEmpty()) {
            stepRepository.deleteAll(downstreamSteps);
        }

        targetStep.setDecision(null);
        targetStep.setDecidedAt(null);
        targetStep.setComment(null);
        targetStep.setReassignedFromEmployeeId(pendingStep.getAssigneeEmployeeId());
        targetStep.setAssigneeEmployeeId(targetEmployeeId);
        targetStep.setReassignReason(reason);
        targetStep.setEscalationWarningSentAt(null);
        targetStep.setUpdatedAt(Instant.now());

        ApprovalStep saved = stepRepository.save(targetStep);
        return ApprovalStepResponse.from(saved);
    }

    private void sendPreEscalationWarning(
            UUID tenantId,
            ApprovalInstance instance,
            ApprovalStep step,
            List<ApprovalStepDefinition> stepDefs,
            Employee assignee) {
        if (notificationService == null || emailActionService == null || !emailActionService.isSigningConfigured()) {
            return;
        }
        try {
            ApprovalEmailActionService.EmailActionLinks links =
                    emailActionService.issueLinksForStep(tenantId, step, Duration.ofHours(48));
            ApprovalSubjectDetails details = resolveSubjectDetails(tenantId, instance);
            String nextApproverLabel = resolveNextApproverLabel(instance, step, stepDefs);
            String approverName = displayName(assignee, "Approver");

            Map<String, Object> data = new LinkedHashMap<>();
            putTenantBranding(data);
            data.put("employee_name", approverName);
            data.put("requester_name", details.requesterName());
            data.put("leave_type", details.subjectTypeLabel());
            data.put("from_date", details.fromDate());
            data.put("to_date", details.toDate());
            data.put("days_count", details.daysCount());
            data.put("reason", details.reason());
            data.put("next_approver_name", nextApproverLabel);
            data.put("approve_url", links.approveUrl());
            data.put("reject_url", links.rejectUrl());
            data.put("portal_url", portalBaseUrl);

            notificationService.compose(
                    NotificationEvent.APPROVAL_ESCALATION_WARNING, step.getAssigneeEmployeeId(), data);

            step.setEscalationWarningSentAt(Instant.now());
            stepRepository.save(step);
        } catch (RuntimeException e) {
            log.error("Failed to send pre-escalation warning for step {} in tenant {}", step.getId(), tenantId, e);
        }
    }

    private static boolean shouldEscalateToNextStep(
            ApprovalInstance instance, ApprovalStep step, List<ApprovalStepDefinition> stepDefs) {
        if (stepDefs == null || step.getStepIndex() + 1 >= stepDefs.size()) {
            return false;
        }
        ApprovalStepDefinition currentDef = stepDefs.get(step.getStepIndex());
        if (currentDef.getEscalationTarget() == EscalationTarget.REPORTING_LINE) {
            return false;
        }
        if (currentDef.getEscalationTarget() == EscalationTarget.NEXT_STEP) {
            return true;
        }
        return instance.getFlowType() == ApprovalFlowType.LEAVE;
    }

    private void escalateToNextStep(
            UUID tenantId,
            ApprovalInstance instance,
            ApprovalStep currentStep,
            List<ApprovalStepDefinition> stepDefs,
            LocalDate evaluationDate,
            Employee previousApprover) {
        UUID previousAssigneeId = currentStep.getAssigneeEmployeeId();
        Instant now = Instant.now();

        currentStep.setEscalatedFromEmployeeId(previousAssigneeId);
        currentStep.setDecision(ApprovalDecision.APPROVED);
        currentStep.setComment("Escalated to next approver");
        currentStep.setDecidedAt(now);
        currentStep.setUpdatedAt(now);
        stepRepository.save(currentStep);

        int nextIndex = currentStep.getStepIndex() + 1;
        ApprovalStepDefinition nextDef = stepDefs.get(nextIndex);
        UUID stepInstanceId = currentStep.getInstanceId();
        List<ApprovalStep> existingNext =
                stepRepository.findByTenantIdAndInstanceIdAndStepIndex(tenantId, stepInstanceId, nextIndex);

        if (existingNext.isEmpty()) {
            CoreApproverResolver.Resolved nextTarget =
                    resolveTargetSafe(tenantId, instance, nextDef, currentStep.getItemRef(), evaluationDate);
            UUID nextAssigneeId =
                    nextTarget instanceof CoreApproverResolver.Resolved.Employee emp ? emp.employeeId() : null;
            UUID nextRoleId = nextTarget instanceof CoreApproverResolver.Resolved.Role role ? role.roleId() : null;
            ApprovalStep nextStep = new ApprovalStep(
                    tenantId, stepInstanceId, nextIndex, currentStep.getItemRef(), nextDef.kind(), nextAssigneeId);
            nextStep.setAssigneeRoleId(nextRoleId);
            nextStep.setEscalatedFromEmployeeId(previousAssigneeId);
            nextStep.setCreatedAt(now);
            nextStep.setUpdatedAt(now);
            stepRepository.save(nextStep);
            if (nextAssigneeId != null) {
                notifyEscalatedApprover(
                        tenantId, instance, nextAssigneeId, displayName(previousApprover, "Previous approver"));
            }
        } else {
            for (ApprovalStep nextStep : existingNext) {
                if (nextStep.getAssigneeEmployeeId() == null && nextStep.getAssigneeRoleId() == null) {
                    CoreApproverResolver.Resolved nextTarget =
                            resolveTargetSafe(tenantId, instance, nextDef, nextStep.getItemRef(), evaluationDate);
                    if (nextTarget instanceof CoreApproverResolver.Resolved.Role role) {
                        nextStep.setAssigneeRoleId(role.roleId());
                    } else if (nextTarget instanceof CoreApproverResolver.Resolved.Employee emp) {
                        nextStep.setAssigneeEmployeeId(emp.employeeId());
                    }
                }
                nextStep.setEscalatedFromEmployeeId(previousAssigneeId);
                nextStep.setCreatedAt(now);
                nextStep.setUpdatedAt(now);
                stepRepository.save(nextStep);
                if (nextStep.getAssigneeEmployeeId() != null) {
                    notifyEscalatedApprover(
                            tenantId,
                            instance,
                            nextStep.getAssigneeEmployeeId(),
                            displayName(previousApprover, "Previous approver"));
                }
            }
        }
    }

    private CoreApproverResolver.Resolved resolveTargetSafe(
            UUID tenantId,
            ApprovalInstance instance,
            ApprovalStepDefinition stepDef,
            String itemRef,
            LocalDate evaluationDate) {
        if (approverResolver == null) {
            return CoreApproverResolver.Resolved.unassigned();
        }
        String contextRef =
                stepDef.kind() == ApproverKind.PROJECT_MANAGER && itemRef != null ? itemRef : stepDef.assignee();
        CoreApproverResolver.Resolved resolved =
                approverResolver.resolveTarget(tenantId, instance.getSubjectEmployeeId(), stepDef.kind(), contextRef);
        if (resolved == null) {
            resolved = approverResolver
                    .resolve(tenantId, instance.getSubjectEmployeeId(), stepDef.kind(), contextRef)
                    .map(CoreApproverResolver.Resolved::employee)
                    .orElseGet(CoreApproverResolver.Resolved::unassigned);
        }
        if (resolved instanceof CoreApproverResolver.Resolved.Employee emp) {
            UUID assignedId = emp.employeeId();
            if (delegationService != null && assignedId != null) {
                Optional<UUID> delegate =
                        delegationService.resolveDelegate(tenantId, assignedId, instance.getFlowType(), evaluationDate);
                if (delegate.isPresent()) {
                    assignedId = delegate.get();
                }
            }
            return CoreApproverResolver.Resolved.employee(assignedId);
        }
        return resolved;
    }

    private void notifyEscalatedApprover(
            UUID tenantId, ApprovalInstance instance, UUID recipientEmployeeId, String previousApproverName) {
        if (notificationService == null || recipientEmployeeId == null) {
            return;
        }
        try {
            Employee recipient =
                    employeeRepository.findById(recipientEmployeeId).orElse(null);
            ApprovalSubjectDetails details = resolveSubjectDetails(tenantId, instance);
            Map<String, Object> data = new LinkedHashMap<>();
            putTenantBranding(data);
            data.put("employee_name", displayName(recipient, "Approver"));
            data.put("requester_name", details.requesterName());
            data.put("leave_type", details.subjectTypeLabel());
            data.put("from_date", details.fromDate());
            data.put("to_date", details.toDate());
            data.put("days_count", details.daysCount());
            data.put("reason", details.reason());
            data.put("previous_approver_name", previousApproverName);
            data.put("portal_url", portalBaseUrl);

            notificationService.compose(NotificationEvent.APPROVAL_ESCALATED, recipientEmployeeId, data);
        } catch (RuntimeException e) {
            log.error(
                    "Failed to send escalation notice to employee {} for instance {} in tenant {}",
                    recipientEmployeeId,
                    instance.getId(),
                    tenantId,
                    e);
        }
    }

    private void putTenantBranding(Map<String, Object> data) {
        String tenantName = "Company";
        String logoUrl = "";
        if (tenantProfileService != null) {
            try {
                Optional<TenantBranding> brandingOpt = tenantProfileService.branding();
                if (brandingOpt.isPresent()) {
                    TenantBranding branding = brandingOpt.get();
                    if (branding.name() != null && !branding.name().isBlank()) {
                        tenantName = branding.name().trim();
                    }
                    if (branding.logoUrl() != null && !branding.logoUrl().isBlank()) {
                        logoUrl = toAbsoluteEmailUrl(branding.logoUrl().trim());
                    }
                }
            } catch (RuntimeException e) {
                log.warn("Failed to resolve tenant branding for escalation email", e);
            }
        }
        data.put("tenant_name", tenantName);
        data.put("tenant_logo_url", logoUrl);
    }

    private String toAbsoluteEmailUrl(String url) {
        if (url.startsWith("http://") || url.startsWith("https://")) {
            return url;
        }
        try {
            URI portalUri = URI.create(portalBaseUrl);
            if (portalUri.getScheme() != null && portalUri.getHost() != null) {
                String origin = portalUri.getScheme()
                        + "://"
                        + portalUri.getHost()
                        + (portalUri.getPort() != -1 ? ":" + portalUri.getPort() : "");
                return url.startsWith("/") ? origin + url : origin + "/" + url;
            }
        } catch (IllegalArgumentException ignored) {
            // Fall through if portalBaseUrl is relative
        }
        return url;
    }

    private ApprovalSubjectDetails resolveSubjectDetails(UUID tenantId, ApprovalInstance instance) {
        ApprovalSubjectDetailsProvider provider =
                instance.getFlowType() != null ? subjectDetailsProviders.get(instance.getFlowType()) : null;
        if (provider != null && instance.getSubjectId() != null) {
            Optional<ApprovalSubjectDetails> provided = provider.details(tenantId, instance.getSubjectId());
            if (provided.isPresent()) {
                return provided.get();
            }
        }
        Employee subject = instance.getSubjectEmployeeId() != null
                ? employeeRepository.findById(instance.getSubjectEmployeeId()).orElse(null)
                : null;
        String flowLabel =
                instance.getFlowType() != null ? instance.getFlowType().name() : "Approval";
        return new ApprovalSubjectDetails(displayName(subject, "Employee"), flowLabel, "-", "-", "-", "Not specified");
    }

    private static String resolveNextApproverLabel(
            ApprovalInstance instance, ApprovalStep step, List<ApprovalStepDefinition> stepDefs) {
        if (shouldEscalateToNextStep(instance, step, stepDefs)) {
            ApprovalStepDefinition nextDef = stepDefs.get(step.getStepIndex() + 1);
            if (nextDef.kind() == ApproverKind.ROLE && nextDef.assignee() != null) {
                if ("hr".equalsIgnoreCase(nextDef.assignee())) {
                    return "HR";
                }
                return nextDef.assignee().replace('-', ' ').toUpperCase();
            }
            return "next approver";
        }
        return "next level approver";
    }

    private static String displayName(Employee emp, String fallback) {
        if (emp == null) {
            return fallback;
        }
        String first = emp.getFirstName() != null ? emp.getFirstName().trim() : "";
        String last = emp.getLastName() != null ? emp.getLastName().trim() : "";
        String full = (first + " " + last).trim();
        return full.isEmpty() ? fallback : full;
    }

    /**
     * Counts working days between {@code from} and {@code to}, excluding weekends (Saturday/Sunday) and holidays.
     * Starts evaluation from the day after {@code from} up to {@code to} inclusive.
     */
    public static int countWorkingDays(LocalDate from, LocalDate to, List<LocalDate> holidays) {
        if (from == null || to == null || from.isAfter(to) || from.isEqual(to)) {
            return 0;
        }
        Set<LocalDate> holidaySet = holidays != null ? new HashSet<>(holidays) : Collections.emptySet();
        int count = 0;
        LocalDate current = from.plusDays(1);
        while (!current.isAfter(to)) {
            DayOfWeek dow = current.getDayOfWeek();
            if (dow != DayOfWeek.SATURDAY && dow != DayOfWeek.SUNDAY && !holidaySet.contains(current)) {
                count++;
            }
            current = current.plusDays(1);
        }
        return count;
    }
}
