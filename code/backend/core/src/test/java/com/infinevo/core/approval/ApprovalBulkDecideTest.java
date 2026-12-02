package com.infinevo.core.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.shared.tenant.TenantContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

/**
 * W-120 — Unit tests for {@link ApprovalService#bulkDecide(ApprovalBulkDecideRequest)}.
 */
class ApprovalBulkDecideTest {

    private ApprovalDefinitionRepository definitionRepository;
    private ApprovalInstanceRepository instanceRepository;
    private ApprovalStepRepository stepRepository;
    private CoreApproverResolver approverResolver;
    private EmployeeService employeeService;
    private OutcomeDispatcher outcomeDispatcher;
    private ApprovalService approvalService;

    private final UUID tenantId = UUID.randomUUID();
    private final UUID approverId = UUID.randomUUID();
    private final UUID defId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        TenantContext.set(tenantId);

        definitionRepository = mock(ApprovalDefinitionRepository.class);
        instanceRepository = mock(ApprovalInstanceRepository.class);
        stepRepository = mock(ApprovalStepRepository.class);
        approverResolver = mock(CoreApproverResolver.class);
        employeeService = mock(EmployeeService.class);
        outcomeDispatcher = mock(OutcomeDispatcher.class);

        approvalService = new ApprovalService(
                definitionRepository,
                instanceRepository,
                stepRepository,
                approverResolver,
                employeeService,
                outcomeDispatcher);

        EmployeeResponse approver = mock(EmployeeResponse.class);
        when(approver.id()).thenReturn(approverId);
        when(employeeService.currentEmployee()).thenReturn(Optional.of(approver));

        ApprovalDefinition def = mock(ApprovalDefinition.class);
        when(def.getStepOrdering()).thenReturn(StepOrdering.SEQUENTIAL);
        when(def.getSteps()).thenReturn(List.of(new ApprovalStepDefinition(ApproverKind.REPORTING_MANAGER)));
        when(definitionRepository.findById(defId)).thenReturn(Optional.of(def));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private ApprovalInstance newInstance(ApprovalFlowType flowType) {
        ApprovalInstance instance = new ApprovalInstance(
                tenantId, flowType, defId, new SubjectRef("core.test", UUID.randomUUID()), UUID.randomUUID());
        instance.setId(UUID.randomUUID());
        when(instanceRepository.findByTenantIdAndId(tenantId, instance.getId())).thenReturn(Optional.of(instance));
        return instance;
    }

    private ApprovalStep newStep(UUID instanceId, int stepIndex, UUID assigneeId) {
        ApprovalStep step =
                new ApprovalStep(tenantId, instanceId, stepIndex, null, ApproverKind.REPORTING_MANAGER, assigneeId);
        step.setId(UUID.randomUUID());
        return step;
    }

    @Test
    @DisplayName("(1) Bulk approve 3 LEAVE/WFH steps updates all 3, completes instances, dispatches 3 outcomes")
    void bulkApproveThreeStepsCompletesAndDispatches() {
        ApprovalInstance inst1 = newInstance(ApprovalFlowType.LEAVE);
        ApprovalInstance inst2 = newInstance(ApprovalFlowType.WORK_FROM_HOME);
        ApprovalInstance inst3 = newInstance(ApprovalFlowType.LEAVE);

        ApprovalStep s1 = newStep(inst1.getId(), 0, approverId);
        ApprovalStep s2 = newStep(inst2.getId(), 0, approverId);
        ApprovalStep s3 = newStep(inst3.getId(), 0, approverId);

        List<UUID> ids = List.of(s1.getId(), s2.getId(), s3.getId());
        when(stepRepository.findAllForUpdate(tenantId, ids)).thenReturn(List.of(s1, s2, s3));
        when(stepRepository.findByTenantIdAndInstanceIdOrderByStepIndexAsc(tenantId, inst1.getId()))
                .thenReturn(List.of(s1));
        when(stepRepository.findByTenantIdAndInstanceIdOrderByStepIndexAsc(tenantId, inst2.getId()))
                .thenReturn(List.of(s2));
        when(stepRepository.findByTenantIdAndInstanceIdOrderByStepIndexAsc(tenantId, inst3.getId()))
                .thenReturn(List.of(s3));
        when(stepRepository.findByTenantIdAndInstanceIdAndStepIndex(tenantId, inst1.getId(), 0))
                .thenReturn(List.of(s1));
        when(stepRepository.findByTenantIdAndInstanceIdAndStepIndex(tenantId, inst2.getId(), 0))
                .thenReturn(List.of(s2));
        when(stepRepository.findByTenantIdAndInstanceIdAndStepIndex(tenantId, inst3.getId(), 0))
                .thenReturn(List.of(s3));

        ApprovalBulkDecideResponse resp =
                approvalService.bulkDecide(new ApprovalBulkDecideRequest(ids, ApprovalDecision.APPROVED, "Looks good"));

        assertThat(resp.decidedCount()).isEqualTo(3);
        assertThat(resp.decision()).isEqualTo(ApprovalDecision.APPROVED);
        assertThat(s1.getDecision()).isEqualTo(ApprovalDecision.APPROVED);
        assertThat(s2.getDecision()).isEqualTo(ApprovalDecision.APPROVED);
        assertThat(s3.getDecision()).isEqualTo(ApprovalDecision.APPROVED);
        assertThat(s1.getComment()).isEqualTo("Looks good");
        assertThat(inst1.getStatus()).isEqualTo(InstanceStatus.APPROVED);
        assertThat(inst2.getStatus()).isEqualTo(InstanceStatus.APPROVED);
        assertThat(inst3.getStatus()).isEqualTo(InstanceStatus.APPROVED);
        verify(outcomeDispatcher).dispatchAfterCommit(inst1.getId());
        verify(outcomeDispatcher).dispatchAfterCommit(inst2.getId());
        verify(outcomeDispatcher).dispatchAfterCommit(inst3.getId());
    }

    @Test
    @DisplayName("(2) & (8) Bulk reject requires non-blank comment and rejects > 1000 chars")
    void bulkRejectRequiresNonBlankCommentAndEnforcesLength() {
        List<UUID> ids = List.of(UUID.randomUUID());

        assertThatThrownBy(() ->
                        approvalService.bulkDecide(new ApprovalBulkDecideRequest(ids, ApprovalDecision.REJECTED, null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("comment is required");

        assertThatThrownBy(() -> approvalService.bulkDecide(
                        new ApprovalBulkDecideRequest(ids, ApprovalDecision.REJECTED, "   ")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("comment is required");

        String tooLong = "x".repeat(1001);
        assertThatThrownBy(() -> approvalService.bulkDecide(
                        new ApprovalBulkDecideRequest(ids, ApprovalDecision.REJECTED, tooLong)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("1000");

        assertThatThrownBy(() -> approvalService.bulkDecide(
                        new ApprovalBulkDecideRequest(ids, ApprovalDecision.APPROVED, tooLong)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("1000");
    }

    @Test
    @DisplayName("(3) & (7) Rejects REIMBURSEMENT, PROOF_OF_INVESTMENT, PAY_RUN, or null flowType")
    void rejectsDisallowedOrNullFlowTypes() {
        for (ApprovalFlowType disallowed : List.of(
                ApprovalFlowType.REIMBURSEMENT, ApprovalFlowType.PROOF_OF_INVESTMENT, ApprovalFlowType.PAY_RUN)) {
            ApprovalInstance inst = newInstance(disallowed);
            ApprovalStep step = newStep(inst.getId(), 0, approverId);
            List<UUID> ids = List.of(step.getId());
            when(stepRepository.findAllForUpdate(tenantId, ids)).thenReturn(List.of(step));

            assertThatThrownBy(() -> approvalService.bulkDecide(
                            new ApprovalBulkDecideRequest(ids, ApprovalDecision.APPROVED, "ok")))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Bulk decision is not allowed");
        }

        UUID nullFlowInstId = UUID.randomUUID();
        ApprovalInstance nullFlowInst = mock(ApprovalInstance.class);
        when(nullFlowInst.getId()).thenReturn(nullFlowInstId);
        when(nullFlowInst.getFlowType()).thenReturn(null);
        when(instanceRepository.findByTenantIdAndId(tenantId, nullFlowInstId)).thenReturn(Optional.of(nullFlowInst));
        ApprovalStep nullFlowStep = newStep(nullFlowInstId, 0, approverId);
        List<UUID> ids = List.of(nullFlowStep.getId());
        when(stepRepository.findAllForUpdate(tenantId, ids)).thenReturn(List.of(nullFlowStep));

        assertThatThrownBy(() ->
                        approvalService.bulkDecide(new ApprovalBulkDecideRequest(ids, ApprovalDecision.APPROVED, "ok")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Bulk decision is not allowed");
    }

    @Test
    @DisplayName("(4) Empty stepIds, > 50 steps, or duplicate stepIds rejected")
    void rejectsEmptyTooManyOrDuplicateStepIds() {
        assertThatThrownBy(() -> approvalService.bulkDecide(
                        new ApprovalBulkDecideRequest(List.of(), ApprovalDecision.APPROVED, null)))
                .isInstanceOf(IllegalArgumentException.class);

        List<UUID> fiftyOne = new ArrayList<>();
        for (int i = 0; i < 51; i++) {
            fiftyOne.add(UUID.randomUUID());
        }
        assertThatThrownBy(() -> approvalService.bulkDecide(
                        new ApprovalBulkDecideRequest(fiftyOne, ApprovalDecision.APPROVED, null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("50");

        UUID dup = UUID.randomUUID();
        assertThatThrownBy(() -> approvalService.bulkDecide(
                        new ApprovalBulkDecideRequest(List.of(dup, dup), ApprovalDecision.APPROVED, null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Duplicate");
    }

    @Test
    @DisplayName("(5) Unauthorized caller or already-decided step throws before mutating any step")
    void unauthorizedOrAlreadyDecidedThrowsBeforeMutating() {
        ApprovalInstance inst1 = newInstance(ApprovalFlowType.LEAVE);
        ApprovalInstance inst2 = newInstance(ApprovalFlowType.LEAVE);
        ApprovalStep valid = newStep(inst1.getId(), 0, approverId);
        ApprovalStep otherUser = newStep(inst2.getId(), 0, UUID.randomUUID());

        List<UUID> ids = List.of(valid.getId(), otherUser.getId());
        when(stepRepository.findAllForUpdate(tenantId, ids)).thenReturn(List.of(valid, otherUser));

        assertThatThrownBy(() ->
                        approvalService.bulkDecide(new ApprovalBulkDecideRequest(ids, ApprovalDecision.APPROVED, "ok")))
                .isInstanceOf(AccessDeniedException.class);

        assertThat(valid.getDecision()).isNull();
        verify(stepRepository, never()).save(any());

        ApprovalStep alreadyDecided = newStep(inst2.getId(), 0, approverId);
        alreadyDecided.setDecision(ApprovalDecision.APPROVED);
        List<UUID> ids2 = List.of(valid.getId(), alreadyDecided.getId());
        when(stepRepository.findAllForUpdate(tenantId, ids2)).thenReturn(List.of(valid, alreadyDecided));

        assertThatThrownBy(() -> approvalService.bulkDecide(
                        new ApprovalBulkDecideRequest(ids2, ApprovalDecision.APPROVED, "ok")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already been decided");

        assertThat(valid.getDecision()).isNull();
        verify(stepRepository, never()).save(any());
    }

    @Test
    @DisplayName("(6) Two steps of one timesheet: approve decides both; reject decides first and closes second")
    void twoStepsOfOneTimesheetApproveAndReject() {
        UUID anyOrderDefId = UUID.randomUUID();
        ApprovalDefinition anyOrderDef = mock(ApprovalDefinition.class);
        when(anyOrderDef.getStepOrdering()).thenReturn(StepOrdering.ANY_ORDER);
        when(anyOrderDef.getSteps())
                .thenReturn(List.of(
                        new ApprovalStepDefinition(ApproverKind.REPORTING_MANAGER),
                        new ApprovalStepDefinition(ApproverKind.REPORTING_MANAGER)));
        when(definitionRepository.findById(anyOrderDefId)).thenReturn(Optional.of(anyOrderDef));

        // Approve both
        ApprovalInstance tsApprove = new ApprovalInstance(
                tenantId,
                ApprovalFlowType.TIMESHEET,
                anyOrderDefId,
                new SubjectRef("hrms.timesheet", UUID.randomUUID()),
                UUID.randomUUID());
        tsApprove.setId(UUID.randomUUID());
        when(instanceRepository.findByTenantIdAndId(tenantId, tsApprove.getId()))
                .thenReturn(Optional.of(tsApprove));

        ApprovalStep p1 = new ApprovalStep(tenantId, tsApprove.getId(), 0, "proj-1", ApproverKind.ROLE, approverId);
        p1.setId(UUID.randomUUID());
        ApprovalStep p2 = new ApprovalStep(tenantId, tsApprove.getId(), 0, "proj-2", ApproverKind.ROLE, approverId);
        p2.setId(UUID.randomUUID());

        List<UUID> approveIds = List.of(p1.getId(), p2.getId());
        when(stepRepository.findAllForUpdate(tenantId, approveIds)).thenReturn(List.of(p1, p2));
        when(stepRepository.findByTenantIdAndInstanceIdOrderByStepIndexAsc(tenantId, tsApprove.getId()))
                .thenReturn(List.of(p1, p2));

        ApprovalBulkDecideResponse approveResp = approvalService.bulkDecide(
                new ApprovalBulkDecideRequest(approveIds, ApprovalDecision.APPROVED, "All good"));
        assertThat(approveResp.decidedCount()).isEqualTo(2);
        assertThat(p1.getDecision()).isEqualTo(ApprovalDecision.APPROVED);
        assertThat(p2.getDecision()).isEqualTo(ApprovalDecision.APPROVED);
        assertThat(tsApprove.getStatus()).isEqualTo(InstanceStatus.APPROVED);
        verify(outcomeDispatcher, times(1)).dispatchAfterCommit(eq(tsApprove.getId()));

        // Reject both -> only first is decided explicitly, second is closed as "Instance rejected", decidedCount = 2
        ApprovalInstance tsReject = new ApprovalInstance(
                tenantId,
                ApprovalFlowType.TIMESHEET,
                anyOrderDefId,
                new SubjectRef("hrms.timesheet", UUID.randomUUID()),
                UUID.randomUUID());
        tsReject.setId(UUID.randomUUID());
        when(instanceRepository.findByTenantIdAndId(tenantId, tsReject.getId())).thenReturn(Optional.of(tsReject));

        ApprovalStep r1 = new ApprovalStep(tenantId, tsReject.getId(), 0, "proj-1", ApproverKind.ROLE, approverId);
        r1.setId(UUID.fromString("00000000-0000-0000-0000-000000000001"));
        ApprovalStep r2 = new ApprovalStep(tenantId, tsReject.getId(), 0, "proj-2", ApproverKind.ROLE, approverId);
        r2.setId(UUID.fromString("00000000-0000-0000-0000-000000000002"));

        List<UUID> rejectIds = List.of(r1.getId(), r2.getId());
        when(stepRepository.findAllForUpdate(tenantId, rejectIds)).thenReturn(List.of(r1, r2));
        when(stepRepository.findByTenantIdAndInstanceIdOrderByStepIndexAsc(tenantId, tsReject.getId()))
                .thenReturn(List.of(r1, r2));

        ApprovalBulkDecideResponse rejectResp = approvalService.bulkDecide(
                new ApprovalBulkDecideRequest(rejectIds, ApprovalDecision.REJECTED, "Hours mismatch"));
        assertThat(rejectResp.decidedCount()).isEqualTo(2);
        assertThat(r1.getDecision()).isEqualTo(ApprovalDecision.REJECTED);
        assertThat(r1.getComment()).isEqualTo("Hours mismatch");
        assertThat(r2.getDecision()).isEqualTo(ApprovalDecision.REJECTED);
        assertThat(r2.getComment()).isEqualTo("Instance rejected");
        assertThat(tsReject.getStatus()).isEqualTo(InstanceStatus.REJECTED);
        verify(outcomeDispatcher, times(1)).dispatchAfterCommit(eq(tsReject.getId()));
    }
}
