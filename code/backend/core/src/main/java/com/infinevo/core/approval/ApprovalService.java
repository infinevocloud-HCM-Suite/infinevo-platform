package com.infinevo.core.approval;

import com.infinevo.core.authz.Role;
import com.infinevo.core.authz.RoleRepository;
import com.infinevo.core.authz.UserRoleRepository;
import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.shared.authz.PermissionService;
import com.infinevo.shared.authz.UserAccountIdResolver;
import com.infinevo.shared.tenant.TenantContext;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service orchestrating the approval instance lifecycle, routing, and decisions (W-15.2).
 */
@Service
public class ApprovalService {

    public static final int MAX_BULK_SIZE = 50;
    public static final int MAX_BULK_COMMENT_LENGTH = 1000;
    public static final Set<ApprovalFlowType> ALLOWED_BULK_FLOW_TYPES = EnumSet.of(
            ApprovalFlowType.LEAVE,
            ApprovalFlowType.WORK_FROM_HOME,
            ApprovalFlowType.REGULARIZATION,
            ApprovalFlowType.OVERTIME,
            ApprovalFlowType.TIMESHEET);

    private final ApprovalDefinitionRepository definitionRepository;
    private final ApprovalInstanceRepository instanceRepository;
    private final ApprovalStepRepository stepRepository;
    private final CoreApproverResolver approverResolver;
    private final EmployeeService employeeService;
    private final OutcomeDispatcher outcomeDispatcher;
    private final DelegationService delegationService;
    private final PermissionService permissionService;

    public ApprovalService(
            ApprovalDefinitionRepository definitionRepository,
            ApprovalInstanceRepository instanceRepository,
            ApprovalStepRepository stepRepository,
            CoreApproverResolver approverResolver,
            EmployeeService employeeService,
            OutcomeDispatcher outcomeDispatcher) {
        this(
                definitionRepository,
                instanceRepository,
                stepRepository,
                approverResolver,
                employeeService,
                outcomeDispatcher,
                null,
                null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public ApprovalService(
            ApprovalDefinitionRepository definitionRepository,
            ApprovalInstanceRepository instanceRepository,
            ApprovalStepRepository stepRepository,
            CoreApproverResolver approverResolver,
            EmployeeService employeeService,
            OutcomeDispatcher outcomeDispatcher,
            @org.springframework.beans.factory.annotation.Autowired(required = false)
                    DelegationService delegationService,
            @org.springframework.beans.factory.annotation.Autowired(required = false)
                    PermissionService permissionService) {
        this.definitionRepository =
                Objects.requireNonNull(definitionRepository, "definitionRepository must not be null");
        this.instanceRepository = Objects.requireNonNull(instanceRepository, "instanceRepository must not be null");
        this.stepRepository = Objects.requireNonNull(stepRepository, "stepRepository must not be null");
        this.approverResolver = Objects.requireNonNull(approverResolver, "approverResolver must not be null");
        this.employeeService = Objects.requireNonNull(employeeService, "employeeService must not be null");
        this.outcomeDispatcher = Objects.requireNonNull(outcomeDispatcher, "outcomeDispatcher must not be null");
        this.delegationService = delegationService;
        this.permissionService = permissionService;
    }

    /**
     * Modules that title their requests for the inbox; none in a test that builds the service by hand.
     */
    private Map<ApprovalFlowType, ApprovalSummaryProvider> summaryProviders = Map.of();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private ApprovalEmailTokenInvalidator emailTokenInvalidator;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private UserRoleRepository userRoleRepository;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private RoleRepository roleRepository;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private UserAccountIdResolver userAccountIdResolver;

    /** Thrown when a step has already been decided (mapped to HTTP 409 ALREADY_DECIDED). */
    public static class StepAlreadyDecidedException extends IllegalStateException {
        public StepAlreadyDecidedException(String message) {
            super(message);
        }
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSummaryProviders(List<ApprovalSummaryProvider> providers) {
        Map<ApprovalFlowType, ApprovalSummaryProvider> map = new java.util.EnumMap<>(ApprovalFlowType.class);
        if (providers != null) {
            for (ApprovalSummaryProvider p : providers) {
                map.put(p.flowType(), p);
            }
        }
        this.summaryProviders = map;
    }

    /**
     * The module-given title of each instance's subject, keyed by instance id: one read per flow type for the whole
     * page. A provider that fails leaves the default titles; the inbox must still load.
     */
    private Map<UUID, String> summariesFor(UUID tenantId, Collection<ApprovalInstance> instances) {
        if (summaryProviders.isEmpty() || instances.isEmpty()) {
            return Map.of();
        }
        Map<ApprovalFlowType, List<ApprovalInstance>> byType = instances.stream()
                .filter(i -> i.getFlowType() != null && i.getSubjectId() != null)
                .filter(i -> summaryProviders.containsKey(i.getFlowType()))
                .collect(Collectors.groupingBy(ApprovalInstance::getFlowType));
        Map<UUID, String> out = new java.util.HashMap<>();
        byType.forEach((type, list) -> {
            Map<UUID, String> bySubject;
            try {
                bySubject = summaryProviders
                        .get(type)
                        .summaries(
                                tenantId,
                                list.stream()
                                        .map(ApprovalInstance::getSubjectId)
                                        .distinct()
                                        .toList());
            } catch (RuntimeException e) {
                return;
            }
            if (bySubject == null) {
                return;
            }
            for (ApprovalInstance i : list) {
                String s = bySubject.get(i.getSubjectId());
                if (s != null) {
                    out.put(i.getId(), s);
                }
            }
        });
        return out;
    }

    /**
     * Starts an approval instance for the given flow type and polymorphic subject (12-core-contracts.md §5 row 7).
     */
    @Transactional
    public UUID start(ApprovalFlowType flowType, SubjectRef subject, UUID subjectEmployeeId) {
        return start(flowType, subject, subjectEmployeeId, Collections.emptyList());
    }

    /**
     * Starts an approval instance with optional per-item references for item-level review.
     */
    @Transactional
    public UUID start(ApprovalFlowType flowType, SubjectRef subject, UUID subjectEmployeeId, List<String> itemRefs) {
        UUID tenantId = TenantContext.require();
        Objects.requireNonNull(flowType, "flowType must not be null");
        Objects.requireNonNull(subject, "subject must not be null");
        Objects.requireNonNull(subjectEmployeeId, "subjectEmployeeId must not be null");

        List<ApprovalDefinition> activeDefs =
                definitionRepository.findEffectiveDefinitions(tenantId, flowType, LocalDate.now());
        if (activeDefs.isEmpty()) {
            throw new IllegalStateException("No active approval definition found for flow " + flowType);
        }
        ApprovalDefinition definition = activeDefs.get(0);

        ApprovalInstance instance =
                new ApprovalInstance(tenantId, flowType, definition.getId(), subject, subjectEmployeeId);
        instance = instanceRepository.save(instance);

        List<ApprovalStepDefinition> stepDefs = definition.getSteps();
        int initialStepsCount = definition.getStepOrdering() == StepOrdering.SEQUENTIAL ? 1 : stepDefs.size();
        for (int i = 0; i < initialStepsCount && i < stepDefs.size(); i++) {
            createStepsForIndex(tenantId, instance, flowType, subjectEmployeeId, stepDefs.get(i), i, itemRefs);
        }

        return instance.getId();
    }

    private void createStepsForIndex(
            UUID tenantId,
            ApprovalInstance instance,
            ApprovalFlowType flowType,
            UUID subjectEmployeeId,
            ApprovalStepDefinition stepDef,
            int stepIndex,
            List<String> itemRefs) {
        if (stepDef.perItem() && itemRefs != null && !itemRefs.isEmpty()) {
            for (String itemRef : itemRefs) {
                createSingleStep(tenantId, instance, flowType, subjectEmployeeId, stepDef, stepIndex, itemRef);
            }
        } else {
            createSingleStep(tenantId, instance, flowType, subjectEmployeeId, stepDef, stepIndex, null);
        }
    }

    /**
     * What the approver resolver is told about a step (W-42.2). A {@code PROJECT_MANAGER} step is per item, and its item
     * is the project, so it resolves by the step's {@code itemRef}. Every other kind keeps the definition's
     * {@code assignee}: a per-item {@code ROLE} step, as proof of investment's, still needs its role code, not its item.
     */
    private static String resolverContextRef(ApprovalStepDefinition stepDef, String itemRef) {
        return stepDef.kind() == ApproverKind.PROJECT_MANAGER && itemRef != null ? itemRef : stepDef.assignee();
    }

    private CoreApproverResolver.Resolved resolveTargetSafe(
            UUID tenantId, UUID subjectEmployeeId, ApproverKind kind, String contextRef) {
        CoreApproverResolver.Resolved resolved =
                approverResolver.resolveTarget(tenantId, subjectEmployeeId, kind, contextRef);
        if (resolved != null) {
            return resolved;
        }
        return approverResolver
                .resolve(tenantId, subjectEmployeeId, kind, contextRef)
                .map(CoreApproverResolver.Resolved::employee)
                .orElseGet(CoreApproverResolver.Resolved::unassigned);
    }

    private void createSingleStep(
            UUID tenantId,
            ApprovalInstance instance,
            ApprovalFlowType flowType,
            UUID subjectEmployeeId,
            ApprovalStepDefinition stepDef,
            int stepIndex,
            String itemRef) {
        CoreApproverResolver.Resolved resolved =
                resolveTargetSafe(tenantId, subjectEmployeeId, stepDef.kind(), resolverContextRef(stepDef, itemRef));
        UUID assignedId = null;
        UUID assignedRoleId = null;
        UUID delegatedFromId = null;
        if (resolved instanceof CoreApproverResolver.Resolved.Role roleTarget) {
            assignedRoleId = roleTarget.roleId();
        } else if (resolved instanceof CoreApproverResolver.Resolved.Employee empTarget) {
            assignedId = empTarget.employeeId();
            if (delegationService != null && assignedId != null) {
                Optional<UUID> delegate =
                        delegationService.resolveDelegate(tenantId, assignedId, flowType, LocalDate.now());
                if (delegate.isPresent()) {
                    delegatedFromId = assignedId;
                    assignedId = delegate.get();
                }
            }
        }
        ApprovalStep step =
                new ApprovalStep(tenantId, instance.getId(), stepIndex, itemRef, stepDef.kind(), assignedId);
        step.setAssigneeRoleId(assignedRoleId);
        step.setDelegatedFromEmployeeId(delegatedFromId);
        step.setCreatedAt(Instant.now());
        stepRepository.save(step);
    }

    /**
     * Records a decision on an individual approval step.
     */
    @Transactional
    public void decide(UUID stepId, ApprovalDecideRequest request) {
        UUID tenantId = TenantContext.require();
        Objects.requireNonNull(stepId, "stepId must not be null");
        Objects.requireNonNull(request, "request must not be null");

        ApprovalStep step = stepRepository
                .findByTenantIdAndIdForUpdate(tenantId, stepId)
                .or(() -> stepRepository.findByTenantIdAndId(tenantId, stepId))
                .orElseThrow(() -> new NoSuchElementException("No approval step found with id " + stepId));

        if (step.getDecision() != null) {
            throw new StepAlreadyDecidedException("Step " + stepId + " has already been decided");
        }

        ApprovalInstance instance = instanceRepository
                .findByTenantIdAndId(tenantId, step.getInstanceId())
                .orElseThrow(() -> new NoSuchElementException("Approval instance not found: " + step.getInstanceId()));

        Optional<EmployeeResponse> currentEmployee = employeeService.currentEmployee();
        boolean hasManage = permissionService != null && permissionService.holds("core.approval.manage");
        verifyStepCaller(tenantId, step, instance, currentEmployee, hasManage);

        ApprovalDefinition definition = definitionRepository
                .findById(instance.getDefinitionId())
                .orElseThrow(() ->
                        new IllegalStateException("Approval definition not found: " + instance.getDefinitionId()));

        verifySequentialOrdering(tenantId, step, instance, definition, Collections.emptySet());

        if (request.approvedAmount() != null && request.approvedAmount().compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("approvedAmount must not be negative");
        }

        applyStepDecision(
                tenantId,
                step,
                instance,
                definition,
                request.decision(),
                request.comment(),
                request.approvedAmount(),
                currentEmployee);
    }

    /**
     * Records a decision authenticated by a single-use signed email action token (without a SecurityContext session).
     */
    @Transactional
    public InstanceStatus decideViaEmailToken(
            UUID tenantId, UUID stepId, UUID approverEmployeeId, ApprovalDecision decision, String comment) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(stepId, "stepId must not be null");
        Objects.requireNonNull(approverEmployeeId, "approverEmployeeId must not be null");
        Objects.requireNonNull(decision, "decision must not be null");

        ApprovalStep step = stepRepository
                .findByTenantIdAndId(tenantId, stepId)
                .orElseThrow(() -> new NoSuchElementException("No approval step found with id " + stepId));

        if (step.getDecision() != null) {
            throw new IllegalStateException("This step has already been decided");
        }
        if (step.getAssigneeEmployeeId() == null
                || !step.getAssigneeEmployeeId().equals(approverEmployeeId)) {
            throw new AccessDeniedException("This approval step is no longer assigned to you");
        }

        ApprovalInstance instance = instanceRepository
                .findByTenantIdAndId(tenantId, step.getInstanceId())
                .orElseThrow(() -> new NoSuchElementException("Approval instance not found: " + step.getInstanceId()));
        if (instance.getStatus() != InstanceStatus.PENDING) {
            throw new IllegalStateException("Approval instance is no longer pending");
        }

        ApprovalDefinition definition = definitionRepository
                .findById(instance.getDefinitionId())
                .orElseThrow(() ->
                        new IllegalStateException("Approval definition not found: " + instance.getDefinitionId()));

        verifySequentialOrdering(tenantId, step, instance, definition, Collections.emptySet());

        applyStepDecision(tenantId, step, instance, definition, decision, comment, null, Optional.empty());
        return instance.getStatus();
    }

    /**
     * Records one decision across up to {@value #MAX_BULK_SIZE} eligible pending steps atomically (W-120).
     */
    @Transactional
    public ApprovalBulkDecideResponse bulkDecide(ApprovalBulkDecideRequest request) {
        UUID tenantId = TenantContext.require();
        if (request == null) {
            throw new IllegalArgumentException("request must not be null");
        }
        List<UUID> stepIds = request.stepIds();
        if (stepIds == null || stepIds.isEmpty()) {
            throw new IllegalArgumentException("stepIds must not be empty");
        }
        if (stepIds.size() > MAX_BULK_SIZE) {
            throw new IllegalArgumentException("At most " + MAX_BULK_SIZE + " steps can be decided at once");
        }
        Set<UUID> uniqueIds = new HashSet<>();
        for (UUID id : stepIds) {
            if (id == null) {
                throw new IllegalArgumentException("stepIds must not contain null");
            }
            if (!uniqueIds.add(id)) {
                throw new IllegalArgumentException("Duplicate stepId: " + id);
            }
        }

        ApprovalDecision decision = request.decision();
        if (decision == null) {
            throw new IllegalArgumentException("decision must not be null");
        }
        String comment = request.comment();
        if (comment != null && comment.length() > MAX_BULK_COMMENT_LENGTH) {
            throw new IllegalArgumentException("comment must not exceed " + MAX_BULK_COMMENT_LENGTH + " characters");
        }
        if (decision == ApprovalDecision.REJECTED && (comment == null || comment.isBlank())) {
            throw new IllegalArgumentException("A comment is required when rejecting");
        }

        // Lock selected rows in deterministic id order before any state checks
        List<ApprovalStep> lockedSteps = stepRepository.findAllForUpdate(tenantId, stepIds);
        Map<UUID, ApprovalStep> stepsById =
                lockedSteps.stream().collect(Collectors.toMap(ApprovalStep::getId, Function.identity()));
        for (UUID id : stepIds) {
            if (!stepsById.containsKey(id)) {
                throw new NoSuchElementException("No approval step found with id " + id);
            }
        }

        Optional<EmployeeResponse> currentEmployee = employeeService.currentEmployee();
        boolean hasManage = permissionService != null && permissionService.holds("core.approval.manage");

        Map<UUID, ApprovalInstance> instancesById = new LinkedHashMap<>();
        Map<UUID, ApprovalDefinition> definitionsById = new LinkedHashMap<>();
        Map<UUID, List<ApprovalStep>> stepsByInstance = new LinkedHashMap<>();

        for (UUID id : stepIds) {
            ApprovalStep step = stepsById.get(id);
            if (step.getDecision() != null) {
                throw new StepAlreadyDecidedException("Step " + step.getId() + " has already been decided");
            }

            ApprovalInstance instance =
                    instancesById.computeIfAbsent(step.getInstanceId(), instanceId -> instanceRepository
                            .findByTenantIdAndId(tenantId, instanceId)
                            .orElseThrow(
                                    () -> new NoSuchElementException("Approval instance not found: " + instanceId)));

            verifyStepCaller(tenantId, step, instance, currentEmployee, hasManage);

            if (instance.getFlowType() == null || !ALLOWED_BULK_FLOW_TYPES.contains(instance.getFlowType())) {
                throw new IllegalArgumentException(
                        "Bulk decision is not allowed for flow type " + instance.getFlowType());
            }

            definitionsById.computeIfAbsent(instance.getDefinitionId(), defId -> definitionRepository
                    .findById(defId)
                    .orElseThrow(() -> new IllegalStateException("Approval definition not found: " + defId)));

            stepsByInstance
                    .computeIfAbsent(instance.getId(), ignored -> new java.util.ArrayList<>())
                    .add(step);
        }

        Comparator<ApprovalStep> byStepOrder =
                Comparator.comparingInt(ApprovalStep::getStepIndex).thenComparing(ApprovalStep::getId);

        for (Map.Entry<UUID, List<ApprovalStep>> entry : stepsByInstance.entrySet()) {
            UUID instanceId = entry.getKey();
            List<ApprovalStep> selectedForInstance = entry.getValue();
            selectedForInstance.sort(byStepOrder);

            ApprovalInstance instance = instancesById.get(instanceId);
            ApprovalDefinition definition = definitionsById.get(instance.getDefinitionId());

            if (decision == ApprovalDecision.APPROVED) {
                Set<UUID> selectedIds =
                        selectedForInstance.stream().map(ApprovalStep::getId).collect(Collectors.toSet());
                for (ApprovalStep step : selectedForInstance) {
                    verifySequentialOrdering(tenantId, step, instance, definition, selectedIds);
                }
            } else {
                verifySequentialOrdering(
                        tenantId, selectedForInstance.get(0), instance, definition, Collections.emptySet());
            }
        }

        for (Map.Entry<UUID, List<ApprovalStep>> entry : stepsByInstance.entrySet()) {
            UUID instanceId = entry.getKey();
            List<ApprovalStep> selectedForInstance = entry.getValue();
            ApprovalInstance instance = instancesById.get(instanceId);
            ApprovalDefinition definition = definitionsById.get(instance.getDefinitionId());

            if (decision == ApprovalDecision.REJECTED) {
                // Reject only the first selected step; it closes the instance and marks other open steps rejected.
                applyStepDecision(
                        tenantId,
                        selectedForInstance.get(0),
                        instance,
                        definition,
                        ApprovalDecision.REJECTED,
                        comment,
                        null,
                        currentEmployee);
            } else {
                for (ApprovalStep step : selectedForInstance) {
                    applyStepDecision(
                            tenantId,
                            step,
                            instance,
                            definition,
                            ApprovalDecision.APPROVED,
                            comment,
                            null,
                            currentEmployee);
                }
            }
        }

        return new ApprovalBulkDecideResponse(lockedSteps.size(), decision);
    }

    private void verifyStepCaller(
            UUID tenantId,
            ApprovalStep step,
            ApprovalInstance instance,
            Optional<EmployeeResponse> currentEmployee,
            boolean hasManage) {
        if (step.getAssigneeEmployeeId() != null) {
            if (currentEmployee.isEmpty()
                    || !step.getAssigneeEmployeeId()
                            .equals(currentEmployee.get().id())) {
                throw new AccessDeniedException("Caller is not the assigned approver for step " + step.getId());
            }
            return;
        }
        if (step.getAssigneeRoleId() != null) {
            if (currentEmployee.isPresent()
                    && instance != null
                    && currentEmployee.get().id().equals(instance.getSubjectEmployeeId())) {
                throw new AccessDeniedException("Requester cannot decide their own role-queue step");
            }
            if (currentEmployee.isPresent()
                    && callerRoleIds(tenantId, currentEmployee).contains(step.getAssigneeRoleId())) {
                return;
            }
            if (hasManage) {
                return;
            }
            throw new AccessDeniedException("Caller does not hold the assigned role for step " + step.getId());
        }
        if (!hasManage) {
            throw new AccessDeniedException(
                    "Step has no assigned approver and caller does not hold core.approval.manage");
        }
    }

    private Set<UUID> callerRoleIds(UUID tenantId, Optional<EmployeeResponse> currentEmployee) {
        if (userRoleRepository == null) {
            return Set.of();
        }
        UUID userAccountId =
                currentEmployee.map(EmployeeResponse::userAccountId).orElse(null);
        if (userAccountId == null) {
            userAccountId = resolveUserAccountIdFromSecurityContext(tenantId);
        }
        if (userAccountId == null) {
            return Set.of();
        }
        Set<UUID> roleIds = userRoleRepository.findRoleIdsOfUser(tenantId, userAccountId);
        return roleIds != null ? roleIds : Set.of();
    }

    private UUID resolveUserAccountIdFromSecurityContext(UUID tenantId) {
        if (userAccountIdResolver == null) {
            return null;
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            return null;
        }
        String subject = auth.getPrincipal() instanceof Jwt jwt ? jwt.getSubject() : auth.getName();
        if (subject == null || subject.isBlank()) {
            return null;
        }
        try {
            return userAccountIdResolver
                    .userAccountIdOf(tenantId, UUID.fromString(subject.trim()))
                    .orElse(null);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * The rule {@link #verifyStepCaller} applies, as a yes or no: the step's assignee (after delegation, escalation or
     * reassignment the engine has already written the new assignee on the step), a holder of the step's role queue
     * (excluding the requester), or anyone holding {@code core.approval.manage} for an unassigned step.
     */
    private boolean mayAct(
            UUID tenantId,
            ApprovalStep step,
            ApprovalInstance instance,
            Optional<EmployeeResponse> currentEmployee,
            boolean hasManage) {
        if (step.getAssigneeEmployeeId() != null) {
            return currentEmployee.isPresent()
                    && step.getAssigneeEmployeeId().equals(currentEmployee.get().id());
        }
        if (step.getAssigneeRoleId() != null) {
            if (currentEmployee.isPresent()
                    && instance != null
                    && currentEmployee.get().id().equals(instance.getSubjectEmployeeId())) {
                return false;
            }
            return hasManage
                    || (currentEmployee.isPresent()
                            && callerRoleIds(tenantId, currentEmployee).contains(step.getAssigneeRoleId()));
        }
        return hasManage;
    }

    /**
     * Whether the signed-in caller may decide the open step of this instance now (W-103): the instance is pending and
     * a step not yet decided passes the caller rule {@link #decide} applies. Under sequential ordering only the
     * lowest undecided step is open. Lets a module that shows the subject (an exit) admit the escalated approver or a
     * delegate as well as the person it routed to. False for an unknown instance; no exception.
     */
    @Transactional(readOnly = true)
    public boolean callerMayDecide(UUID instanceId) {
        UUID tenantId = TenantContext.require();
        if (instanceId == null) {
            return false;
        }
        Optional<ApprovalInstance> instance = instanceRepository.findByTenantIdAndId(tenantId, instanceId);
        if (instance.isEmpty() || instance.get().getStatus() != InstanceStatus.PENDING) {
            return false;
        }
        List<ApprovalStep> open =
                stepRepository.findByTenantIdAndInstanceIdOrderByStepIndexAsc(tenantId, instanceId).stream()
                        .filter(s -> s.getDecision() == null)
                        .toList();
        if (open.isEmpty()) {
            return false;
        }
        boolean sequential = instance.get().getDefinitionId() != null
                && definitionRepository
                        .findById(instance.get().getDefinitionId())
                        .map(d -> d.getStepOrdering() == StepOrdering.SEQUENTIAL)
                        .orElse(false);
        int first = open.get(0).getStepIndex();
        Optional<EmployeeResponse> currentEmployee = employeeService.currentEmployee();
        boolean hasManage = permissionService != null && permissionService.holds("core.approval.manage");
        return open.stream()
                .filter(s -> !sequential || s.getStepIndex() == first)
                .anyMatch(s -> mayAct(tenantId, s, instance.get(), currentEmployee, hasManage));
    }

    /**
     * The subjects of one flow whose pending step the signed-in caller may decide, in one read of the caller's
     * pending steps and one of their instances (W-103: the exits list of an escalated approver or a delegate). The
     * same caller rule as {@link #getPendingSteps}; only pending instances of {@code flowType} on
     * {@code subjectTable} count.
     */
    @Transactional(readOnly = true)
    public Set<UUID> subjectsCallerMayDecide(ApprovalFlowType flowType, String subjectTable) {
        UUID tenantId = TenantContext.require();
        Page<ApprovalStep> steps = pendingForCaller(tenantId, Pageable.unpaged());
        List<UUID> instanceIds = steps.getContent().stream()
                .map(ApprovalStep::getInstanceId)
                .distinct()
                .toList();
        if (instanceIds.isEmpty()) {
            return Set.of();
        }
        return instanceRepository.findAllById(instanceIds).stream()
                .filter(inst -> tenantId.equals(inst.getTenantId()))
                .filter(inst -> inst.getStatus() == InstanceStatus.PENDING)
                .filter(inst -> inst.getFlowType() == flowType)
                .filter(inst -> subjectTable == null || subjectTable.equals(inst.getSubjectTable()))
                .map(ApprovalInstance::getSubjectId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }

    /**
     * The pending steps the caller may decide: their own, role-queue steps for roles they hold (excluding their own
     * requests), plus unassigned ones with {@code core.approval.manage}.
     */
    private Page<ApprovalStep> pendingForCaller(UUID tenantId, Pageable pageable) {
        Optional<EmployeeResponse> currentEmployee = employeeService.currentEmployee();
        boolean hasManage = permissionService != null && permissionService.holds("core.approval.manage");
        if (currentEmployee.isPresent()) {
            UUID empId = currentEmployee.get().id();
            Set<UUID> roleIds = callerRoleIds(tenantId, currentEmployee);
            if (!roleIds.isEmpty()) {
                return hasManage
                        ? stepRepository.findPendingForEmployeeOrRolesOrUnassigned(tenantId, empId, roleIds, pageable)
                        : stepRepository.findPendingForEmployeeOrRoles(tenantId, empId, roleIds, pageable);
            }
            if (hasManage) {
                return stepRepository.findPendingForAssigneeOrUnassigned(tenantId, empId, pageable);
            }
            return stepRepository.findByTenantIdAndAssigneeEmployeeIdAndDecisionIsNullOrderByCreatedAtAsc(
                    tenantId, empId, pageable);
        }
        if (hasManage) {
            return stepRepository.findUnassignedPendingSteps(tenantId, pageable);
        }
        return Page.empty(pageable);
    }

    private void verifySequentialOrdering(
            UUID tenantId,
            ApprovalStep step,
            ApprovalInstance instance,
            ApprovalDefinition definition,
            Set<UUID> batchApprovedStepIds) {
        if (definition.getStepOrdering() != StepOrdering.SEQUENTIAL) {
            return;
        }
        List<ApprovalStep> allSteps =
                stepRepository.findByTenantIdAndInstanceIdOrderByStepIndexAsc(tenantId, instance.getId());
        for (ApprovalStep s : allSteps) {
            if (s.getStepIndex() < step.getStepIndex()) {
                boolean approvedInBatch = batchApprovedStepIds.contains(s.getId());
                if (!approvedInBatch && (s.getDecision() == null || s.getDecision() != ApprovalDecision.APPROVED)) {
                    throw new IllegalStateException(
                            "Sequential ordering requires step " + s.getStepIndex() + " to be approved first");
                }
            }
        }
    }

    private void applyStepDecision(
            UUID tenantId,
            ApprovalStep step,
            ApprovalInstance instance,
            ApprovalDefinition definition,
            ApprovalDecision decision,
            String comment,
            BigDecimal approvedAmount,
            Optional<EmployeeResponse> currentEmployee) {
        if (step.getAssigneeEmployeeId() == null && currentEmployee.isPresent()) {
            step.setAssigneeEmployeeId(currentEmployee.get().id());
        }
        if (approvedAmount != null) {
            step.setApprovedAmount(approvedAmount);
        }

        step.setDecision(decision);
        step.setComment(comment);
        step.setDecidedAt(Instant.now());
        stepRepository.save(step);
        invalidateStepTokens(tenantId, step.getId());

        if (decision == ApprovalDecision.REJECTED) {
            instance.setStatus(InstanceStatus.REJECTED);
            instance.setCompletedAt(Instant.now());
            instanceRepository.save(instance);

            // Cancel any remaining undecided steps for this instance so none survive rejection
            List<ApprovalStep> allSteps =
                    stepRepository.findByTenantIdAndInstanceIdOrderByStepIndexAsc(tenantId, instance.getId());
            for (ApprovalStep s : allSteps) {
                if (s.getDecision() == null && !s.getId().equals(step.getId())) {
                    s.setDecision(ApprovalDecision.REJECTED);
                    s.setComment("Instance rejected");
                    s.setDecidedAt(Instant.now());
                    stepRepository.save(s);
                    invalidateStepTokens(tenantId, s.getId());
                }
            }
            outcomeDispatcher.dispatchAfterCommit(instance.getId());
        } else {
            // Decision is APPROVED
            List<ApprovalStepDefinition> stepDefs = definition.getSteps();
            if (definition.getStepOrdering() == StepOrdering.SEQUENTIAL) {
                // Check if all steps for the current stepIndex are approved
                List<ApprovalStep> currentLevelSteps = stepRepository.findByTenantIdAndInstanceIdAndStepIndex(
                        tenantId, instance.getId(), step.getStepIndex());
                boolean currentLevelAllApproved =
                        currentLevelSteps.stream().allMatch(s -> s.getDecision() == ApprovalDecision.APPROVED);

                if (currentLevelAllApproved) {
                    int nextIndex = step.getStepIndex() + 1;
                    if (nextIndex < stepDefs.size()) {
                        // Activate next sequential step
                        List<ApprovalStep> existingNext = stepRepository.findByTenantIdAndInstanceIdAndStepIndex(
                                tenantId, instance.getId(), nextIndex);
                        if (existingNext.isEmpty()) {
                            List<String> nextItemRefs = null;
                            if (stepDefs.get(nextIndex).perItem()) {
                                nextItemRefs = currentLevelSteps.stream()
                                        .map(ApprovalStep::getItemRef)
                                        .filter(Objects::nonNull)
                                        .toList();
                            }
                            createStepsForIndex(
                                    tenantId,
                                    instance,
                                    instance.getFlowType(),
                                    instance.getSubjectEmployeeId(),
                                    stepDefs.get(nextIndex),
                                    nextIndex,
                                    nextItemRefs);
                        } else {
                            // If next steps already existed (e.g. from tests), activate their clocks
                            for (ApprovalStep nextStep : existingNext) {
                                if (nextStep.getAssigneeEmployeeId() == null && nextStep.getAssigneeRoleId() == null) {
                                    CoreApproverResolver.Resolved resolved = resolveTargetSafe(
                                            tenantId,
                                            instance.getSubjectEmployeeId(),
                                            stepDefs.get(nextIndex).kind(),
                                            resolverContextRef(stepDefs.get(nextIndex), nextStep.getItemRef()));
                                    if (resolved instanceof CoreApproverResolver.Resolved.Role roleTarget) {
                                        nextStep.setAssigneeRoleId(roleTarget.roleId());
                                    } else if (resolved instanceof CoreApproverResolver.Resolved.Employee empTarget) {
                                        nextStep.setAssigneeEmployeeId(empTarget.employeeId());
                                    }
                                }
                                nextStep.setCreatedAt(Instant.now());
                                stepRepository.save(nextStep);
                            }
                        }
                    } else {
                        // No more steps: instance is APPROVED
                        instance.setStatus(InstanceStatus.APPROVED);
                        instance.setCompletedAt(Instant.now());
                        instanceRepository.save(instance);
                        outcomeDispatcher.dispatchAfterCommit(instance.getId());
                    }
                }
            } else {
                // ANY_ORDER
                List<ApprovalStep> allSteps =
                        stepRepository.findByTenantIdAndInstanceIdOrderByStepIndexAsc(tenantId, instance.getId());
                boolean allApproved = allSteps.size() >= stepDefs.size()
                        && allSteps.stream().allMatch(s -> s.getDecision() == ApprovalDecision.APPROVED);
                if (allApproved) {
                    instance.setStatus(InstanceStatus.APPROVED);
                    instance.setCompletedAt(Instant.now());
                    instanceRepository.save(instance);
                    outcomeDispatcher.dispatchAfterCommit(instance.getId());
                }
            }
        }
    }

    /**
     * Lists pending steps assigned to the current employee, or unassigned steps if the caller holds core.approval.manage.
     */
    @Transactional(readOnly = true)
    public Page<ApprovalStepResponse> getPendingSteps(Pageable pageable) {
        UUID tenantId = TenantContext.require();
        Page<ApprovalStep> stepPage = pendingForCaller(tenantId, pageable);

        List<UUID> instanceIds = stepPage.getContent().stream()
                .map(ApprovalStep::getInstanceId)
                .distinct()
                .toList();

        Map<UUID, ApprovalInstance> instanceMap = instanceIds.isEmpty()
                ? Collections.emptyMap()
                : instanceRepository.findAllById(instanceIds).stream()
                        .filter(inst -> inst.getTenantId().equals(tenantId))
                        .collect(Collectors.toMap(ApprovalInstance::getId, Function.identity()));

        List<UUID> definitionIds = instanceMap.values().stream()
                .map(ApprovalInstance::getDefinitionId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();

        Map<UUID, Integer> totalStepsMap = definitionIds.isEmpty()
                ? Collections.emptyMap()
                : definitionRepository.findAllById(definitionIds).stream()
                        .filter(def -> def.getTenantId().equals(tenantId))
                        .collect(Collectors.toMap(
                                ApprovalDefinition::getId,
                                def -> def.getSteps() != null ? def.getSteps().size() : 1));

        // One lookup for the page, not one per row: the inbox names the subject of each request.
        List<UUID> subjectIds = instanceMap.values().stream()
                .map(ApprovalInstance::getSubjectEmployeeId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        Map<UUID, String> subjectNames =
                subjectIds.isEmpty() ? Collections.emptyMap() : employeeService.displayNames(subjectIds);
        Map<UUID, String> roleNames = roleNames(tenantId, stepPage.getContent());
        Map<UUID, String> summaries = summariesFor(tenantId, instanceMap.values());

        return stepPage.map(step -> {
            ApprovalInstance inst = instanceMap.get(step.getInstanceId());
            Integer totalSteps =
                    (inst != null && inst.getDefinitionId() != null) ? totalStepsMap.get(inst.getDefinitionId()) : null;
            String subjectName =
                    (inst != null && subjectNames != null) ? subjectNames.get(inst.getSubjectEmployeeId()) : null;
            return ApprovalStepResponse.from(step, inst, totalSteps, subjectName, null, roleNames)
                    .withSummary(summaries.get(step.getInstanceId()));
        });
    }

    /**
     * Fetches details of an approval instance and all its steps.
     */
    @Transactional(readOnly = true)
    public ApprovalInstanceDetailResponse getInstance(UUID instanceId) {
        UUID tenantId = TenantContext.require();
        Objects.requireNonNull(instanceId, "instanceId must not be null");
        ApprovalInstance instance = instanceRepository
                .findByTenantIdAndId(tenantId, instanceId)
                .orElseThrow(() -> new NoSuchElementException("Approval instance not found: " + instanceId));
        return toDetail(tenantId, instance);
    }

    /**
     * The approval instance for a subject in the bound tenant, with its steps (W-48.5 §4) — lets a
     * module that holds no instance id (hrms reading an overtime request) show who must approve.
     * The repository returns instances unordered; when a subject has more than one, the newest by
     * {@code created_at} wins, ties broken by the higher id. No permission check: the caller decides
     * visibility.
     */
    @Transactional(readOnly = true)
    public Optional<ApprovalInstanceDetailResponse> findInstanceBySubject(SubjectRef subject) {
        UUID tenantId = TenantContext.require();
        Objects.requireNonNull(subject, "subject must not be null");
        return instanceRepository
                .findByTenantIdAndSubjectTableAndSubjectId(tenantId, subject.table(), subject.id())
                .stream()
                .max(Comparator.comparing(
                                ApprovalInstance::getCreatedAt, Comparator.nullsFirst(Comparator.naturalOrder()))
                        .thenComparing(ApprovalInstance::getId))
                .map(instance -> toDetail(tenantId, instance));
    }

    private ApprovalInstanceDetailResponse toDetail(UUID tenantId, ApprovalInstance instance) {
        List<ApprovalStep> steps =
                stepRepository.findByTenantIdAndInstanceIdOrderByStepIndexAsc(tenantId, instance.getId());
        return ApprovalInstanceDetailResponse.from(
                instance,
                steps,
                peopleNames(instance, steps),
                roleNames(tenantId, steps),
                summariesFor(tenantId, List.of(instance)).get(instance.getId()));
    }

    private Map<UUID, String> roleNames(UUID tenantId, Collection<ApprovalStep> steps) {
        if (roleRepository == null || steps == null || steps.isEmpty()) {
            return Collections.emptyMap();
        }
        Set<UUID> roleIds = steps.stream()
                .map(ApprovalStep::getAssigneeRoleId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (roleIds.isEmpty()) {
            return Collections.emptyMap();
        }
        return roleRepository.findByTenantIdAndIdIn(tenantId, roleIds).stream()
                .collect(Collectors.toMap(Role::getId, Role::getName, (a, b) -> a));
    }

    /**
     * D-79: the display names of everyone an instance and its steps name - the subject employee, each
     * assignee and whoever a step was delegated, escalated or reassigned from - in one
     * {@code displayNames} read, never one per step.
     */
    private Map<UUID, String> peopleNames(ApprovalInstance instance, List<ApprovalStep> steps) {
        java.util.Set<UUID> ids = new java.util.HashSet<>();
        if (instance.getSubjectEmployeeId() != null) {
            ids.add(instance.getSubjectEmployeeId());
        }
        for (ApprovalStep step : steps) {
            java.util.stream.Stream.of(
                            step.getAssigneeEmployeeId(),
                            step.getDelegatedFromEmployeeId(),
                            step.getEscalatedFromEmployeeId(),
                            step.getReassignedFromEmployeeId())
                    .filter(Objects::nonNull)
                    .forEach(ids::add);
        }
        Map<UUID, String> names = ids.isEmpty() ? Collections.emptyMap() : employeeService.displayNames(ids);
        return names != null ? names : Collections.emptyMap();
    }

    /**
     * Fetches detailed history for an approval instance (W-15.3, spec section 4).
     */
    @Transactional(readOnly = true)
    public ApprovalHistoryResponse getHistory(UUID instanceId) {
        UUID tenantId = TenantContext.require();
        Objects.requireNonNull(instanceId, "instanceId must not be null");
        ApprovalInstance instance = instanceRepository
                .findByTenantIdAndId(tenantId, instanceId)
                .orElseThrow(() -> new NoSuchElementException("Approval instance not found: " + instanceId));

        // D-126: If caller does not hold admin/manager approval permissions, ensure caller
        // is the subject employee of this instance (self-service ownership check).
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken)) {
            if (permissionService != null
                    && !permissionService.holds("core.approval.read")
                    && !permissionService.holds("core.approval.manage")) {
                boolean isApprover = permissionService.holds("core.approval.decide");
                if (!isApprover) {
                    Optional<EmployeeResponse> currentEmployee = employeeService.currentEmployee();
                    UUID currentEmployeeId =
                            currentEmployee.map(EmployeeResponse::id).orElse(null);
                    boolean isSubject =
                            currentEmployeeId != null && currentEmployeeId.equals(instance.getSubjectEmployeeId());
                    if (!isSubject) {
                        throw new AccessDeniedException(
                                "Caller is not authorized to view approval history for this instance");
                    }
                }
            }
        }

        List<ApprovalStep> steps = stepRepository.findByTenantIdAndInstanceIdOrderByStepIndexAsc(tenantId, instanceId);
        // D-71, D-79: one lookup for the trail, not one per step, as the inbox names its subjects.
        Map<UUID, String> names = peopleNames(instance, steps);
        Map<UUID, String> roleNames = roleNames(tenantId, steps);
        return new ApprovalHistoryResponse(
                instance.getId(),
                instance.getFlowType(),
                instance.getStatus(),
                instance.getSubjectTable(),
                instance.getSubjectId(),
                instance.getSubjectEmployeeId(),
                ApprovalStepResponse.nameOf(names, instance.getSubjectEmployeeId()),
                instance.getCreatedAt(),
                instance.getCompletedAt(),
                steps.stream()
                        .map(step -> ApprovalHistoryResponse.ApprovalHistoryStepResponse.from(step, names, roleNames))
                        .toList());
    }

    /**
     * Cancels an active approval instance and all its pending steps (W-16.3).
     */
    @Transactional
    public void cancelInstance(UUID tenantId, UUID instanceId, String reason) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(instanceId, "instanceId must not be null");

        instanceRepository.findByTenantIdAndId(tenantId, instanceId).ifPresent(instance -> {
            if (instance.getStatus() == InstanceStatus.PENDING) {
                instance.setStatus(InstanceStatus.REJECTED);
                instance.setCompletedAt(Instant.now());
                instanceRepository.save(instance);

                List<ApprovalStep> openSteps =
                        stepRepository.findByTenantIdAndInstanceIdOrderByStepIndexAsc(tenantId, instanceId);
                for (ApprovalStep step : openSteps) {
                    if (step.getDecision() == null) {
                        step.setDecision(ApprovalDecision.REJECTED);
                        step.setComment(reason != null && !reason.isBlank() ? "Withdrawn: " + reason : "Withdrawn");
                        step.setDecidedAt(Instant.now());
                        stepRepository.save(step);
                        invalidateStepTokens(tenantId, step.getId());
                    }
                }
            }
        });
    }

    /**
     * Closes an active instance and its undecided steps with this comment as it stands (W-103): an exit HR
     * confirmed over a manager who had not answered reads "Confirmed by HR", not "Withdrawn". The outcome is
     * {@code REJECTED}, as {@link #cancelInstance} leaves it, so a consumer's handler must ignore a subject it has
     * already moved on. An instance that is not {@code PENDING} is left alone.
     */
    @Transactional
    public void closeInstance(UUID tenantId, UUID instanceId, String comment) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(instanceId, "instanceId must not be null");
        instanceRepository.findByTenantIdAndId(tenantId, instanceId).ifPresent(instance -> {
            if (instance.getStatus() != InstanceStatus.PENDING) {
                return;
            }
            Instant now = Instant.now();
            instance.setStatus(InstanceStatus.REJECTED);
            instance.setCompletedAt(now);
            instanceRepository.save(instance);
            for (ApprovalStep step :
                    stepRepository.findByTenantIdAndInstanceIdOrderByStepIndexAsc(tenantId, instanceId)) {
                if (step.getDecision() == null) {
                    step.setDecision(ApprovalDecision.REJECTED);
                    step.setComment(comment);
                    step.setDecidedAt(now);
                    stepRepository.save(step);
                    invalidateStepTokens(tenantId, step.getId());
                }
            }
        });
    }

    private void invalidateStepTokens(UUID tenantId, UUID stepId) {
        if (emailTokenInvalidator != null) {
            emailTokenInvalidator.invalidateForStep(tenantId, stepId);
        }
    }

    @Transactional
    public void cancelInstance(UUID instanceId, String reason) {
        cancelInstance(TenantContext.require(), instanceId, reason);
    }
}
