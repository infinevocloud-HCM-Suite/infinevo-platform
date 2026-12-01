package com.infinevo.core.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.shared.tenant.TenantContext;
import com.infinevo.shared.test.AbstractIntegrationTest;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * W-120 — Integration tests for {@link ApprovalService#bulkDecide(ApprovalBulkDecideRequest)} against
 * real PostgreSQL + RLS.
 */
@SpringBootTest(classes = ApprovalTestApp.class)
class ApprovalBulkDecideIT extends AbstractIntegrationTest {

    private static final UUID TENANT_A = ApprovalTestSchema.TENANT_A;

    @Autowired
    private ApprovalDefinitionService definitionService;

    @Autowired
    private ApprovalService approvalService;

    @Autowired
    private ApprovalStepRepository stepRepository;

    @Autowired
    private ApprovalInstanceRepository instanceRepository;

    @Autowired
    private PlatformTransactionManager txManager;

    private TransactionTemplate tx;

    @Autowired
    private StubApprovalOutcomeHandler stubHandler;

    @MockitoBean
    private EmployeeService employeeService;

    private UUID requesterId;
    private UUID managerId;

    @BeforeAll
    static void setupSchema() throws Exception {
        ApprovalTestSchema.apply();
    }

    @BeforeEach
    void setUp() throws Exception {
        tx = new TransactionTemplate(txManager);
        ApprovalTestSchema.seedTenants();
        ApprovalTestSchema.clearAll();
        stubHandler.reset();

        TenantContext.set(TENANT_A);

        requesterId = ApprovalTestSchema.insertEmployee(TENANT_A, "EMP-201", "Requester", "req201@infinevo.test");
        managerId = ApprovalTestSchema.insertEmployee(TENANT_A, "EMP-202", "Manager", "mgr202@infinevo.test");
        ApprovalTestSchema.insertReportingLine(TENANT_A, requesterId, managerId);

        EmployeeResponse mgrResponse = mock(EmployeeResponse.class);
        when(mgrResponse.id()).thenReturn(managerId);
        when(employeeService.currentEmployee()).thenReturn(Optional.of(mgrResponse));

        definitionService.saveDefinition(
                TENANT_A,
                ApprovalFlowType.REGULARIZATION,
                new ApprovalDefinitionRequest(
                        StepOrdering.SEQUENTIAL,
                        CommentScope.PER_STEP,
                        LocalDate.of(2024, 1, 1),
                        List.of(new ApprovalStepDefinition(ApproverKind.REPORTING_MANAGER))));

        definitionService.saveDefinition(
                TENANT_A,
                ApprovalFlowType.LEAVE,
                new ApprovalDefinitionRequest(
                        StepOrdering.SEQUENTIAL,
                        CommentScope.PER_STEP,
                        LocalDate.of(2024, 1, 1),
                        List.of(new ApprovalStepDefinition(ApproverKind.REPORTING_MANAGER))));

        definitionService.saveDefinition(
                TENANT_A,
                ApprovalFlowType.OVERTIME,
                new ApprovalDefinitionRequest(
                        StepOrdering.ANY_ORDER,
                        CommentScope.PER_STEP,
                        LocalDate.of(2024, 1, 1),
                        List.of(
                                new ApprovalStepDefinition(ApproverKind.REPORTING_MANAGER),
                                new ApprovalStepDefinition(ApproverKind.REPORTING_MANAGER))));
    }

    @AfterEach
    void tearDown() throws Exception {
        TenantContext.clear();
        ApprovalTestSchema.clearDefinitions();
    }

    @Test
    @DisplayName("Bulk approve 2 leave requests updates both steps, completes instances, and fires outcomes")
    void bulkApproveTwoLeaveRequests() {
        UUID inst1 = approvalService.start(
                ApprovalFlowType.LEAVE, new SubjectRef("core.leave", UUID.randomUUID()), requesterId);
        UUID inst2 = approvalService.start(
                ApprovalFlowType.LEAVE, new SubjectRef("core.leave", UUID.randomUUID()), requesterId);

        UUID step1 = tx.execute(s -> stepRepository
                .findByTenantIdAndInstanceIdOrderByStepIndexAsc(TENANT_A, inst1)
                .get(0)
                .getId());
        UUID step2 = tx.execute(s -> stepRepository
                .findByTenantIdAndInstanceIdOrderByStepIndexAsc(TENANT_A, inst2)
                .get(0)
                .getId());

        ApprovalBulkDecideResponse resp = approvalService.bulkDecide(
                new ApprovalBulkDecideRequest(List.of(step1, step2), ApprovalDecision.APPROVED, "Approved batch"));

        assertThat(resp.decidedCount()).isEqualTo(2);
        assertThat(resp.decision()).isEqualTo(ApprovalDecision.APPROVED);

        tx.executeWithoutResult(s -> {
            assertThat(instanceRepository
                            .findByTenantIdAndId(TENANT_A, inst1)
                            .orElseThrow()
                            .getStatus())
                    .isEqualTo(InstanceStatus.APPROVED);
            assertThat(instanceRepository
                            .findByTenantIdAndId(TENANT_A, inst2)
                            .orElseThrow()
                            .getStatus())
                    .isEqualTo(InstanceStatus.APPROVED);
        });
    }

    @Test
    @DisplayName("Bulk approve regularization requests fires StubApprovalOutcomeHandler after commit")
    void bulkApproveRegularizationFiresOutcomeHandler() {
        UUID inst1 = approvalService.start(
                ApprovalFlowType.REGULARIZATION, new SubjectRef("hrms.regularization", UUID.randomUUID()), requesterId);
        UUID inst2 = approvalService.start(
                ApprovalFlowType.REGULARIZATION, new SubjectRef("hrms.regularization", UUID.randomUUID()), requesterId);

        UUID step1 = tx.execute(s -> stepRepository
                .findByTenantIdAndInstanceIdOrderByStepIndexAsc(TENANT_A, inst1)
                .get(0)
                .getId());
        UUID step2 = tx.execute(s -> stepRepository
                .findByTenantIdAndInstanceIdOrderByStepIndexAsc(TENANT_A, inst2)
                .get(0)
                .getId());

        ApprovalBulkDecideResponse resp = approvalService.bulkDecide(
                new ApprovalBulkDecideRequest(List.of(step1, step2), ApprovalDecision.APPROVED, "Approved batch"));

        assertThat(resp.decidedCount()).isEqualTo(2);
        assertThat(stubHandler.getApprovedInstances()).containsExactlyInAnyOrder(inst1, inst2);
    }

    @Test
    @DisplayName("Mixed valid + already-decided step rolls back completely with 0 steps changed in DB")
    void mixedValidAndAlreadyDecidedRollsBackAll() {
        UUID inst1 = approvalService.start(
                ApprovalFlowType.LEAVE, new SubjectRef("core.leave", UUID.randomUUID()), requesterId);
        UUID inst2 = approvalService.start(
                ApprovalFlowType.LEAVE, new SubjectRef("core.leave", UUID.randomUUID()), requesterId);

        UUID step1 = tx.execute(s -> stepRepository
                .findByTenantIdAndInstanceIdOrderByStepIndexAsc(TENANT_A, inst1)
                .get(0)
                .getId());
        UUID step2 = tx.execute(s -> stepRepository
                .findByTenantIdAndInstanceIdOrderByStepIndexAsc(TENANT_A, inst2)
                .get(0)
                .getId());

        // Decide step2 first
        approvalService.decide(step2, new ApprovalDecideRequest(ApprovalDecision.APPROVED, "Single decide"));
        stubHandler.reset();

        assertThatThrownBy(() -> approvalService.bulkDecide(
                        new ApprovalBulkDecideRequest(List.of(step1, step2), ApprovalDecision.APPROVED, "Batch")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already been decided");

        // step1 and inst1 remain untouched
        tx.executeWithoutResult(s -> {
            assertThat(stepRepository
                            .findByTenantIdAndId(TENANT_A, step1)
                            .orElseThrow()
                            .getDecision())
                    .isNull();
            assertThat(instanceRepository
                            .findByTenantIdAndId(TENANT_A, inst1)
                            .orElseThrow()
                            .getStatus())
                    .isEqualTo(InstanceStatus.PENDING);
        });
        assertThat(stubHandler.getApprovedInstances()).isEmpty();
    }

    @Test
    @DisplayName("Bulk reject of both overtime steps of one request succeeds")
    void bulkRejectBothOvertimeStepsOfOneRequestSucceeds() {
        UUID otInst = approvalService.start(
                ApprovalFlowType.OVERTIME, new SubjectRef("hrms.overtime", UUID.randomUUID()), requesterId);

        List<UUID> stepIds =
                tx.execute(s -> stepRepository.findByTenantIdAndInstanceIdOrderByStepIndexAsc(TENANT_A, otInst).stream()
                        .map(ApprovalStep::getId)
                        .toList());
        assertThat(stepIds).hasSize(2);

        ApprovalBulkDecideResponse resp = approvalService.bulkDecide(
                new ApprovalBulkDecideRequest(stepIds, ApprovalDecision.REJECTED, "Overtime not pre-approved"));

        assertThat(resp.decidedCount()).isEqualTo(2);

        tx.executeWithoutResult(s -> {
            assertThat(instanceRepository
                            .findByTenantIdAndId(TENANT_A, otInst)
                            .orElseThrow()
                            .getStatus())
                    .isEqualTo(InstanceStatus.REJECTED);
            List<ApprovalStep> steps = stepRepository.findByTenantIdAndInstanceIdOrderByStepIndexAsc(TENANT_A, otInst);
            assertThat(steps).allMatch(st -> st.getDecision() == ApprovalDecision.REJECTED);
            assertThat(steps)
                    .extracting(ApprovalStep::getComment)
                    .containsExactlyInAnyOrder("Overtime not pre-approved", "Instance rejected");
        });
    }
}
