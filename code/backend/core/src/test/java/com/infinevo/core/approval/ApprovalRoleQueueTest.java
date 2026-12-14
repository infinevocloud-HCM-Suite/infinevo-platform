package com.infinevo.core.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.infinevo.core.authz.Role;
import com.infinevo.core.authz.RoleRepository;
import com.infinevo.core.authz.UserRoleRepository;
import com.infinevo.core.employee.EmployeeRepository;
import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.core.employee.EmploymentStatus;
import com.infinevo.core.org.ReportingLineService;
import com.infinevo.shared.tenant.TenantContext;
import java.lang.reflect.Field;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;

class ApprovalRoleQueueTest {

    private UUID tenantId;
    private ApprovalDefinitionRepository defRepo;
    private ApprovalInstanceRepository instRepo;
    private ApprovalStepRepository stepRepo;
    private CoreApproverResolver resolver;
    private EmployeeService employeeService;
    private OutcomeDispatcher dispatcher;
    private UserRoleRepository userRoleRepo;
    private RoleRepository roleRepo;
    private ApprovalService service;

    @BeforeEach
    void setUp() throws Exception {
        tenantId = UUID.randomUUID();
        TenantContext.set(tenantId);
        defRepo = mock(ApprovalDefinitionRepository.class);
        instRepo = mock(ApprovalInstanceRepository.class);
        stepRepo = mock(ApprovalStepRepository.class);
        roleRepo = mock(RoleRepository.class);
        userRoleRepo = mock(UserRoleRepository.class);
        employeeService = mock(EmployeeService.class);
        dispatcher = mock(OutcomeDispatcher.class);
        resolver = new CoreApproverResolver(
                mock(ReportingLineService.class), roleRepo, userRoleRepo, mock(EmployeeRepository.class), List.of());
        service = new ApprovalService(defRepo, instRepo, stepRepo, resolver, employeeService, dispatcher);

        Field urField = ApprovalService.class.getDeclaredField("userRoleRepository");
        urField.setAccessible(true);
        urField.set(service, userRoleRepo);
        Field rField = ApprovalService.class.getDeclaredField("roleRepository");
        rField.setAccessible(true);
        rField.set(service, roleRepo);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private static EmployeeResponse emp(UUID id, UUID userAccountId) {
        return new EmployeeResponse(
                id,
                UUID.randomUUID(),
                "E-" + id.toString().substring(0, 4),
                "First",
                null,
                "Last",
                "OTHER",
                LocalDate.of(2024, 1, 1),
                null,
                EmploymentStatus.ACTIVE,
                "e@test.com",
                null,
                true,
                userAccountId,
                null,
                null,
                null,
                Instant.now(),
                Instant.now(),
                null,
                null);
    }

    @Test
    void resolveTargetReturnsRoleForActiveRole() {
        UUID roleId = UUID.randomUUID();
        Role role = mock(Role.class);
        when(role.getId()).thenReturn(roleId);
        when(role.getArchivedAt()).thenReturn(null);
        when(roleRepo.findByTenantIdAndCode(tenantId, "senior-hr")).thenReturn(Optional.of(role));

        CoreApproverResolver.Resolved resolved =
                resolver.resolveTarget(tenantId, UUID.randomUUID(), ApproverKind.ROLE, "senior-hr");
        assertThat(resolved).isEqualTo(CoreApproverResolver.Resolved.role(roleId));
    }

    @Test
    void decideClaimsRoleQueueStepAndRejectsSecondAttemptWithAlreadyDecided() {
        UUID roleId = UUID.randomUUID();
        UUID holderA = UUID.randomUUID();
        UUID acctA = UUID.randomUUID();
        UUID requester = UUID.randomUUID();
        UUID instanceId = UUID.randomUUID();
        UUID defId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();

        ApprovalStep step = new ApprovalStep(tenantId, instanceId, 0, null, ApproverKind.ROLE, null);
        step.setId(stepId);
        step.setAssigneeRoleId(roleId);

        ApprovalInstance instance = new ApprovalInstance(
                tenantId,
                ApprovalFlowType.REGULARIZATION,
                defId,
                new SubjectRef("core.attendance_regularization", UUID.randomUUID()),
                requester);
        instance.setId(instanceId);

        ApprovalDefinition def = new ApprovalDefinition(
                tenantId,
                ApprovalFlowType.REGULARIZATION,
                StepOrdering.SEQUENTIAL,
                List.of(new ApprovalStepDefinition(ApproverKind.ROLE, "senior-hr", 3, false)),
                CommentScope.PER_STEP,
                true,
                LocalDate.of(2024, 1, 1),
                "test");

        when(stepRepo.findByTenantIdAndIdForUpdate(tenantId, stepId)).thenReturn(Optional.of(step));
        when(instRepo.findByTenantIdAndId(tenantId, instanceId)).thenReturn(Optional.of(instance));
        when(defRepo.findById(defId)).thenReturn(Optional.of(def));
        when(employeeService.currentEmployee()).thenReturn(Optional.of(emp(holderA, acctA)));
        when(userRoleRepo.findRoleIdsOfUser(tenantId, acctA)).thenReturn(Set.of(roleId));
        when(stepRepo.findByTenantIdAndInstanceIdAndStepIndex(tenantId, instanceId, 0))
                .thenReturn(List.of(step));

        service.decide(stepId, new ApprovalDecideRequest(ApprovalDecision.APPROVED, "ok"));

        assertThat(step.getAssigneeEmployeeId()).isEqualTo(holderA);
        assertThat(step.getAssigneeRoleId()).isEqualTo(roleId);
        assertThat(step.getDecision()).isEqualTo(ApprovalDecision.APPROVED);
        verify(stepRepo).save(step);

        // Second decision gets StepAlreadyDecidedException (409 ALREADY_DECIDED in controller)
        assertThatThrownBy(() -> service.decide(stepId, new ApprovalDecideRequest(ApprovalDecision.APPROVED, "again")))
                .isInstanceOf(ApprovalService.StepAlreadyDecidedException.class);
    }

    @Test
    void requesterHoldingRoleCannotDecideOwnRoleQueueStep() {
        UUID roleId = UUID.randomUUID();
        UUID requester = UUID.randomUUID();
        UUID requesterAcct = UUID.randomUUID();
        UUID instanceId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();

        ApprovalStep step = new ApprovalStep(tenantId, instanceId, 0, null, ApproverKind.ROLE, null);
        step.setId(stepId);
        step.setAssigneeRoleId(roleId);

        ApprovalInstance instance = new ApprovalInstance(
                tenantId,
                ApprovalFlowType.REGULARIZATION,
                UUID.randomUUID(),
                new SubjectRef("core.attendance_regularization", UUID.randomUUID()),
                requester);
        instance.setId(instanceId);

        when(stepRepo.findByTenantIdAndIdForUpdate(tenantId, stepId)).thenReturn(Optional.of(step));
        when(instRepo.findByTenantIdAndId(tenantId, instanceId)).thenReturn(Optional.of(instance));
        when(employeeService.currentEmployee()).thenReturn(Optional.of(emp(requester, requesterAcct)));
        when(userRoleRepo.findRoleIdsOfUser(tenantId, requesterAcct)).thenReturn(Set.of(roleId));

        assertThatThrownBy(() -> service.decide(stepId, new ApprovalDecideRequest(ApprovalDecision.APPROVED, "self")))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void pendingStepsIncludeRoleQueueAndBatchResolveRoleName() {
        UUID roleId = UUID.randomUUID();
        UUID holderB = UUID.randomUUID();
        UUID acctB = UUID.randomUUID();
        UUID instanceId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();

        ApprovalStep step = new ApprovalStep(tenantId, instanceId, 0, null, ApproverKind.ROLE, null);
        step.setId(stepId);
        step.setAssigneeRoleId(roleId);

        ApprovalInstance instance = new ApprovalInstance(
                tenantId,
                ApprovalFlowType.REGULARIZATION,
                UUID.randomUUID(),
                new SubjectRef("core.attendance_regularization", UUID.randomUUID()),
                UUID.randomUUID());
        instance.setId(instanceId);

        Role role = mock(Role.class);
        when(role.getId()).thenReturn(roleId);
        when(role.getName()).thenReturn("Senior HR");

        when(employeeService.currentEmployee()).thenReturn(Optional.of(emp(holderB, acctB)));
        when(userRoleRepo.findRoleIdsOfUser(tenantId, acctB)).thenReturn(Set.of(roleId));
        when(stepRepo.findPendingForEmployeeOrRoles(eq(tenantId), eq(holderB), eq(Set.of(roleId)), any()))
                .thenReturn(new PageImpl<>(List.of(step)));
        when(instRepo.findAllById(List.of(instanceId))).thenReturn(List.of(instance));
        when(roleRepo.findByTenantIdAndIdIn(tenantId, Set.of(roleId))).thenReturn(List.of(role));

        Page<ApprovalStepResponse> page = service.getPendingSteps(PageRequest.of(0, 20));
        assertThat(page.getContent()).hasSize(1);
        assertThat(page.getContent().get(0).assigneeRoleId()).isEqualTo(roleId);
        assertThat(page.getContent().get(0).assigneeRoleName()).isEqualTo("Senior HR");
    }
}
