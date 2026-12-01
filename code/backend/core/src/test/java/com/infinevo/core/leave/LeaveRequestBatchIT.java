package com.infinevo.core.leave;

import static com.infinevo.core.leave.LeaveTestSchema.TENANT_A;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.infinevo.core.approval.ApprovalDefinitionRequest;
import com.infinevo.core.approval.ApprovalDefinitionService;
import com.infinevo.core.approval.ApprovalFlowType;
import com.infinevo.core.approval.ApprovalInstanceRepository;
import com.infinevo.core.approval.ApprovalStepDefinition;
import com.infinevo.core.approval.ApproverKind;
import com.infinevo.core.approval.CommentScope;
import com.infinevo.core.approval.StepOrdering;
import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.core.employee.EmploymentStatus;
import com.infinevo.shared.tenant.TenantContext;
import com.infinevo.shared.test.AbstractIntegrationTest;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * W-119 §8 — {@code LeaveRequestBatchIT}: verifies atomic multi-row leave creation, full rollback on
 * row failure, and leave-year-scoped cumulative balance checking on real PostgreSQL with RLS.
 */
@SpringBootTest(classes = LeaveTestApp.class)
@ContextConfiguration(initializers = com.infinevo.shared.test.PostgresTestContainerInitializer.class)
class LeaveRequestBatchIT extends AbstractIntegrationTest {

    @Autowired
    private LeaveRequestService leaveRequestService;

    @Autowired
    private LeaveRequestRepository leaveRequestRepository;

    @Autowired
    private LeaveTypeService leaveTypeService;

    @Autowired
    private LeavePolicyRepository leavePolicyRepository;

    @Autowired
    private LeaveAllocationRepository leaveAllocationRepository;

    @Autowired
    private ApprovalDefinitionService definitionService;

    @Autowired
    private ApprovalInstanceRepository approvalInstanceRepository;

    @Autowired
    private PlatformTransactionManager txManager;

    private TransactionTemplate tx;

    @MockitoBean
    private EmployeeService employeeService;

    private UUID requesterId;
    private UUID managerId;
    private UUID leaveTypeId;
    private LeavePolicy policy;

    @BeforeAll
    static void applySchema() throws Exception {
        LeaveTestSchema.apply();
    }

    @AfterAll
    static void cleanUp() throws SQLException {
        LeaveTestSchema.clearAll();
    }

    @BeforeEach
    void seed() throws Exception {
        tx = new TransactionTemplate(txManager);
        TenantContext.clear();
        LeaveTestSchema.seedTenants();
        LeaveTestSchema.clearAll();

        requesterId = LeaveTestSchema.insertEmployee(TENANT_A, "EMP-BATCH-1", "Requester", "req-batch@a.test");
        managerId = LeaveTestSchema.insertEmployee(TENANT_A, "EMP-BATCH-M1", "Manager", "mgr-batch@a.test");

        TenantContext.set(TENANT_A);

        definitionService.saveDefinition(
                TENANT_A,
                ApprovalFlowType.LEAVE,
                new ApprovalDefinitionRequest(
                        StepOrdering.SEQUENTIAL,
                        CommentScope.PER_STEP,
                        LocalDate.of(2024, 1, 1),
                        List.of(new ApprovalStepDefinition(
                                ApproverKind.NAMED_EMPLOYEE, managerId.toString(), 3, false))));

        LeaveTypeResponse tA = leaveTypeService.createLeaveType(
                TENANT_A,
                new LeaveTypeRequest("Casual Leave", "CL", true, LeaveUnit.DAYS, true, LocalDate.of(2024, 1, 1), null));
        leaveTypeId = tA.id();

        policy = new LeavePolicy();
        policy.setTenantId(TENANT_A);
        policy.setLeaveTypeId(leaveTypeId);
        policy.setAnnualDays(new BigDecimal("2.00"));
        policy.setEffectiveFrom(LocalDate.of(2024, 1, 1));
        policy.setExceedBalanceMode(ExceedBalanceMode.YEAR_END_LIMIT);
        policy.setExceedBalanceLimitDays(BigDecimal.ZERO);
        policy = leavePolicyRepository.save(policy);

        Mockito.when(employeeService.currentEmployee())
                .thenReturn(Optional.of(new EmployeeResponse(
                        requesterId,
                        TENANT_A,
                        "EMP-BATCH-1",
                        "Requester",
                        null,
                        "R",
                        "req-batch@a.test",
                        LocalDate.of(2024, 1, 1),
                        null,
                        EmploymentStatus.ACTIVE,
                        null,
                        null,
                        false,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null)));
    }

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    @Test
    void multiRowSubmitPersistsSeparateRequestsAndApprovals() {
        seedAllocation(2026, new BigDecimal("5.00"));
        LocalDate mon = LocalDate.of(2026, 12, 7);
        LocalDate fri = LocalDate.of(2026, 12, 11);

        List<LeaveRequestResponse> saved = leaveRequestService.createBatch(
                TENANT_A,
                requesterId,
                new LeaveBatchApplyRequest(
                        List.of(
                                new LeaveApplyRequest(
                                        leaveTypeId, mon, mon.plusDays(1), false, null, "Row 1", List.of(), true),
                                new LeaveApplyRequest(leaveTypeId, fri, fri, false, null, "Row 2", List.of(), true)),
                        true));

        assertThat(saved).hasSize(2);
        assertThat(saved).allMatch(r -> r.status() == LeaveRequestStatus.PENDING && r.approvalInstanceId() != null);
        tx.executeWithoutResult(s -> {
            assertThat(leaveRequestRepository.findByTenantIdAndEmployeeId(TENANT_A, requesterId))
                    .hasSize(2);
            assertThat(approvalInstanceRepository.findAll()).hasSize(2);
        });
    }

    @Test
    void failureOnSecondRowRollsBackFirstRowCompletely() {
        seedAllocation(2026, new BigDecimal("2.00"));
        LocalDate mon = LocalDate.of(2026, 12, 7);
        LocalDate thu = LocalDate.of(2026, 12, 10);

        assertThatThrownBy(() -> leaveRequestService.createBatch(
                        TENANT_A,
                        requesterId,
                        new LeaveBatchApplyRequest(
                                List.of(
                                        new LeaveApplyRequest(
                                                leaveTypeId,
                                                mon,
                                                mon.plusDays(1),
                                                false,
                                                null,
                                                "2 days",
                                                List.of(),
                                                true),
                                        new LeaveApplyRequest(
                                                leaveTypeId, thu, thu, false, null, "Exceeds", List.of(), true)),
                                true)))
                .isInstanceOf(LeaveBatchValidationException.class)
                .satisfies(ex -> assertThat(((LeaveBatchValidationException) ex).getFieldErrors())
                        .containsOnlyKeys("rows[1]"));

        tx.executeWithoutResult(s -> {
            assertThat(leaveRequestRepository.findByTenantIdAndEmployeeId(TENANT_A, requesterId))
                    .isEmpty();
            assertThat(approvalInstanceRepository.findAll()).isEmpty();
        });
    }

    @Test
    void decemberAndJanuaryRowsCheckedAgainstTheirOwnLeaveYear() {
        seedAllocation(2026, new BigDecimal("2.00"));
        seedAllocation(2027, new BigDecimal("2.00"));

        LocalDate dec = LocalDate.of(2026, 12, 28);
        LocalDate jan = LocalDate.of(2027, 1, 4);

        List<LeaveRequestResponse> saved = leaveRequestService.createBatch(
                TENANT_A,
                requesterId,
                new LeaveBatchApplyRequest(
                        List.of(
                                new LeaveApplyRequest(
                                        leaveTypeId, dec, dec.plusDays(1), false, null, "Dec 2026", List.of(), true),
                                new LeaveApplyRequest(
                                        leaveTypeId, jan, jan.plusDays(1), false, null, "Jan 2027", List.of(), true)),
                        true));

        assertThat(saved).hasSize(2);
        tx.executeWithoutResult(
                s -> assertThat(leaveRequestRepository.findByTenantIdAndEmployeeId(TENANT_A, requesterId))
                        .hasSize(2));
    }

    private void seedAllocation(int year, BigDecimal days) {
        leaveAllocationRepository.save(new LeaveAllocation(
                TENANT_A,
                requesterId,
                leaveTypeId,
                String.valueOf(year),
                LocalDate.of(year, 1, 1),
                LocalDate.of(year, 12, 31),
                days,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                null,
                BigDecimal.ONE,
                policy.getId()));
    }
}
