package com.infinevo.core.leave;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.infinevo.core.approval.ApprovalFlowType;
import com.infinevo.core.approval.ApprovalInstanceRepository;
import com.infinevo.core.approval.ApprovalService;
import com.infinevo.core.employee.EmployeeRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link LeaveRequestService#createBatch} (W-119).
 */
class LeaveRequestBatchTest {

    private LeaveRequestRepository leaveRequestRepository;
    private LeaveRequestDocumentRepository leaveRequestDocumentRepository;
    private LeaveTypeRepository leaveTypeRepository;
    private LeavePolicyRepository leavePolicyRepository;
    private LeaveEligibilityService leaveEligibilityService;
    private LeaveBalanceService leaveBalanceService;
    private WorkingDayCalculator workingDayCalculator;
    private ApprovalService approvalService;
    private LeaveRequestServiceImpl service;

    private final UUID tenantId = UUID.randomUUID();
    private final UUID employeeId = UUID.randomUUID();
    private final UUID casualTypeId = UUID.randomUUID();
    private final UUID sickTypeId = UUID.randomUUID();
    private final LocalDate baseDate = LocalDate.now().plusDays(10);

    @BeforeEach
    void setUp() {
        leaveRequestRepository = mock(LeaveRequestRepository.class);
        leaveRequestDocumentRepository = mock(LeaveRequestDocumentRepository.class);
        leaveTypeRepository = mock(LeaveTypeRepository.class);
        leavePolicyRepository = mock(LeavePolicyRepository.class);
        leaveEligibilityService = mock(LeaveEligibilityService.class);
        leaveBalanceService = mock(LeaveBalanceService.class);
        workingDayCalculator = mock(WorkingDayCalculator.class);
        approvalService = mock(ApprovalService.class);

        service = new LeaveRequestServiceImpl(
                leaveRequestRepository,
                leaveRequestDocumentRepository,
                leaveTypeRepository,
                leavePolicyRepository,
                leaveEligibilityService,
                leaveBalanceService,
                workingDayCalculator,
                approvalService,
                mock(ApprovalInstanceRepository.class),
                mock(EmployeeRepository.class),
                mock(LeaveConsumptionService.class));

        LeaveType casual = new LeaveType(
                tenantId,
                "CL",
                "Casual Leave",
                true,
                LeaveUnit.DAYS,
                false,
                LocalDate.now().minusYears(1),
                null,
                true);
        setId(casual, casualTypeId);
        LeaveType sick = new LeaveType(
                tenantId,
                "SL",
                "Sick Leave",
                true,
                LeaveUnit.DAYS,
                false,
                LocalDate.now().minusYears(1),
                null,
                true);
        setId(sick, sickTypeId);

        when(leaveTypeRepository.findByTenantIdAndId(tenantId, casualTypeId)).thenReturn(Optional.of(casual));
        when(leaveTypeRepository.findByTenantIdAndId(tenantId, sickTypeId)).thenReturn(Optional.of(sick));
        when(leaveTypeRepository.findByTenantIdAndIdIn(eq(tenantId), any())).thenReturn(List.of(casual, sick));
        when(leaveEligibilityService.isEligible(eq(tenantId), eq(employeeId), any(), any()))
                .thenReturn(true);
        when(leaveRequestRepository.findOverlapping(any(), any(), any(), any(), any(), any()))
                .thenReturn(List.of());
        when(leaveRequestRepository.findByTenantIdAndEmployeeIdAndLeaveTypeIdAndStatus(any(), any(), any(), any()))
                .thenReturn(List.of());
        when(workingDayCalculator.calculateWorkingDays(any(), any(), anyBoolean(), any(), any()))
                .thenAnswer(inv -> {
                    LocalDate f = inv.getArgument(0);
                    LocalDate t = inv.getArgument(1);
                    return BigDecimal.valueOf(t.toEpochDay() - f.toEpochDay() + 1)
                            .setScale(2);
                });
        when(leaveRequestRepository.save(any(LeaveRequest.class))).thenAnswer(inv -> {
            LeaveRequest r = inv.getArgument(0);
            if (r.getId() == null) {
                setId(r, UUID.randomUUID());
            }
            return r;
        });
        when(approvalService.start(eq(ApprovalFlowType.LEAVE), any(), eq(employeeId)))
                .thenAnswer(inv -> UUID.randomUUID());
    }

    @Test
    void createsSeparateLeaveRequestsAndStartsApprovalPerSubmittedRow() {
        List<LeaveApplyRequest> rows = List.of(
                new LeaveApplyRequest(
                        casualTypeId, baseDate, baseDate.plusDays(1), false, null, "Trip", List.of(), true),
                new LeaveApplyRequest(
                        sickTypeId, baseDate.plusDays(2), baseDate.plusDays(2), false, null, "Doctor", List.of(), true),
                new LeaveApplyRequest(
                        casualTypeId,
                        baseDate.plusDays(5),
                        baseDate.plusDays(5),
                        false,
                        null,
                        "Errand",
                        List.of(),
                        true));

        List<LeaveRequestResponse> responses =
                service.createBatch(tenantId, employeeId, new LeaveBatchApplyRequest(rows, true));

        assertThat(responses).hasSize(3);
        assertThat(responses).allMatch(r -> r.status() == LeaveRequestStatus.PENDING);
        verify(approvalService, times(3)).start(eq(ApprovalFlowType.LEAVE), any(), eq(employeeId));
    }

    @Test
    void draftBatchSavesDraftsWithoutApprovalOrBalanceRejection() {
        LeavePolicy strictPolicy = policyWithLimit(BigDecimal.ZERO);
        when(leavePolicyRepository
                        .findFirstByTenantIdAndLeaveTypeIdAndEffectiveFromLessThanEqualOrderByEffectiveFromDescCreatedAtDesc(
                                eq(tenantId), eq(casualTypeId), any()))
                .thenReturn(Optional.of(strictPolicy));
        when(leaveBalanceService.getBalance(eq(tenantId), eq(employeeId), eq(casualTypeId), any()))
                .thenReturn(Optional.of(balance(BigDecimal.ZERO)));

        List<LeaveApplyRequest> rows = List.of(
                new LeaveApplyRequest(
                        casualTypeId, baseDate, baseDate.plusDays(1), false, null, "Draft 1", List.of(), false),
                new LeaveApplyRequest(
                        casualTypeId,
                        baseDate.plusDays(3),
                        baseDate.plusDays(3),
                        false,
                        null,
                        "Draft 2",
                        List.of(),
                        false));

        List<LeaveRequestResponse> responses =
                service.createBatch(tenantId, employeeId, new LeaveBatchApplyRequest(rows, false));

        assertThat(responses).hasSize(2);
        assertThat(responses).allMatch(r -> r.status() == LeaveRequestStatus.DRAFT);
        verifyNoInteractions(approvalService);
    }

    @Test
    void cumulativeBalanceExhaustionAcrossSameTypeRowsRejectsWholeBatch() {
        LeavePolicy strictPolicy = policyWithLimit(BigDecimal.ZERO);
        when(leavePolicyRepository
                        .findFirstByTenantIdAndLeaveTypeIdAndEffectiveFromLessThanEqualOrderByEffectiveFromDescCreatedAtDesc(
                                eq(tenantId), eq(casualTypeId), any()))
                .thenReturn(Optional.of(strictPolicy));
        when(leaveBalanceService.getBalance(eq(tenantId), eq(employeeId), eq(casualTypeId), any()))
                .thenReturn(Optional.of(balance(new BigDecimal("2.50"))));

        List<LeaveApplyRequest> rows = List.of(
                new LeaveApplyRequest(
                        casualTypeId, baseDate, baseDate.plusDays(1), false, null, "2 days CL", List.of(), true),
                new LeaveApplyRequest(
                        sickTypeId,
                        baseDate.plusDays(2),
                        baseDate.plusDays(2),
                        false,
                        null,
                        "1 day SL",
                        List.of(),
                        true),
                new LeaveApplyRequest(
                        casualTypeId,
                        baseDate.plusDays(5),
                        baseDate.plusDays(5),
                        false,
                        null,
                        "1 day CL",
                        List.of(),
                        true));

        assertThatThrownBy(() -> service.createBatch(tenantId, employeeId, new LeaveBatchApplyRequest(rows, true)))
                .isInstanceOf(LeaveBatchValidationException.class)
                .satisfies(ex -> {
                    LeaveBatchValidationException bve = (LeaveBatchValidationException) ex;
                    assertThat(bve.getFieldErrors()).containsOnlyKeys("rows[2]");
                    assertThat(bve.getFieldErrors().get("rows[2]")).contains("negative balance limit");
                });

        verify(leaveRequestRepository, never()).save(any());
        verifyNoInteractions(approvalService);
    }

    @Test
    void intraBatchDateOverlapRejectsSecondRowAndSavesNothing() {
        List<LeaveApplyRequest> rows = List.of(
                new LeaveApplyRequest(
                        casualTypeId, baseDate, baseDate.plusDays(2), false, null, "Row 1", List.of(), true),
                new LeaveApplyRequest(
                        sickTypeId, baseDate.plusDays(1), baseDate.plusDays(3), false, null, "Row 2", List.of(), true));

        assertThatThrownBy(() -> service.createBatch(tenantId, employeeId, new LeaveBatchApplyRequest(rows, true)))
                .isInstanceOf(LeaveBatchValidationException.class)
                .satisfies(ex -> {
                    LeaveBatchValidationException bve = (LeaveBatchValidationException) ex;
                    assertThat(bve.getFieldErrors()).containsOnlyKeys("rows[1]");
                    assertThat(bve.getFieldErrors().get("rows[1]")).contains("Overlaps with Row 1");
                });

        verify(leaveRequestRepository, never()).save(any());
        verifyNoInteractions(approvalService);
    }

    @Test
    void collectsAllFailingRowsInSingleResponse() {
        List<LeaveApplyRequest> rows = List.of(
                new LeaveApplyRequest(
                        casualTypeId, baseDate.plusDays(2), baseDate, false, null, "Bad dates", List.of(), true),
                new LeaveApplyRequest(
                        sickTypeId, baseDate.plusDays(3), baseDate.plusDays(3), false, null, "Valid", List.of(), true),
                new LeaveApplyRequest(
                        casualTypeId,
                        baseDate.plusDays(6),
                        baseDate.plusDays(5),
                        false,
                        null,
                        "Also bad",
                        List.of(),
                        true));

        assertThatThrownBy(() -> service.createBatch(tenantId, employeeId, new LeaveBatchApplyRequest(rows, true)))
                .isInstanceOf(LeaveBatchValidationException.class)
                .satisfies(ex -> {
                    LeaveBatchValidationException bve = (LeaveBatchValidationException) ex;
                    assertThat(bve.getFieldErrors()).containsOnlyKeys("rows[0]", "rows[2]");
                });

        verify(leaveRequestRepository, never()).save(any());
    }

    @Test
    void rejectsEmptyOrOversizedBatch() {
        assertThatThrownBy(() -> service.createBatch(tenantId, employeeId, new LeaveBatchApplyRequest(List.of(), true)))
                .isInstanceOf(IllegalArgumentException.class);

        List<LeaveApplyRequest> tooMany = IntStream.range(0, LeaveRequestServiceImpl.MAX_BATCH_SIZE + 1)
                .mapToObj(i -> new LeaveApplyRequest(
                        casualTypeId,
                        baseDate.plusDays(i),
                        baseDate.plusDays(i),
                        false,
                        null,
                        "Day " + i,
                        List.of(),
                        true))
                .toList();
        assertThatThrownBy(() -> service.createBatch(tenantId, employeeId, new LeaveBatchApplyRequest(tooMany, true)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void doesNotCombineBalanceAcrossDifferentLeaveYears() {
        LeavePolicy strictPolicy = policyWithLimit(BigDecimal.ZERO);
        when(leavePolicyRepository
                        .findFirstByTenantIdAndLeaveTypeIdAndEffectiveFromLessThanEqualOrderByEffectiveFromDescCreatedAtDesc(
                                eq(tenantId), eq(casualTypeId), any()))
                .thenReturn(Optional.of(strictPolicy));

        LocalDate dec2026 = LocalDate.of(2026, 12, 28);
        LocalDate jan2027 = LocalDate.of(2027, 1, 4);
        when(leaveBalanceService.getBalance(tenantId, employeeId, casualTypeId, dec2026))
                .thenReturn(Optional.of(balance("2026", new BigDecimal("2.00"))));
        when(leaveBalanceService.getBalance(tenantId, employeeId, casualTypeId, jan2027))
                .thenReturn(Optional.of(balance("2027", new BigDecimal("2.00"))));

        List<LeaveApplyRequest> rows = List.of(
                new LeaveApplyRequest(
                        casualTypeId, dec2026, dec2026.plusDays(1), false, null, "Dec leave", List.of(), true),
                new LeaveApplyRequest(
                        casualTypeId, jan2027, jan2027.plusDays(1), false, null, "Jan leave", List.of(), true));

        List<LeaveRequestResponse> responses =
                service.createBatch(tenantId, employeeId, new LeaveBatchApplyRequest(rows, true));

        assertThat(responses).hasSize(2);
        verify(approvalService, times(2)).start(eq(ApprovalFlowType.LEAVE), any(), eq(employeeId));
    }

    @Test
    void intraBatchOverlapIsRefusedForDraftToo() {
        List<LeaveApplyRequest> rows = List.of(
                new LeaveApplyRequest(
                        casualTypeId, baseDate, baseDate.plusDays(1), false, null, "Draft 1", List.of(), false),
                new LeaveApplyRequest(
                        sickTypeId,
                        baseDate.plusDays(1),
                        baseDate.plusDays(2),
                        false,
                        null,
                        "Draft 2",
                        List.of(),
                        false));

        assertThatThrownBy(() -> service.createBatch(tenantId, employeeId, new LeaveBatchApplyRequest(rows, false)))
                .isInstanceOf(LeaveBatchValidationException.class)
                .satisfies(ex -> {
                    LeaveBatchValidationException bve = (LeaveBatchValidationException) ex;
                    assertThat(bve.getFieldErrors()).containsOnlyKeys("rows[1]");
                });

        verify(leaveRequestRepository, never()).save(any());
    }

    private static LeavePolicy policyWithLimit(BigDecimal limitDays) {
        LeavePolicy policy = new LeavePolicy();
        policy.setExceedBalanceMode(ExceedBalanceMode.YEAR_END_LIMIT);
        policy.setExceedBalanceLimitDays(limitDays);
        return policy;
    }

    private static LeaveBalanceResponse balance(BigDecimal remaining) {
        return balance("DAYS", remaining);
    }

    private static LeaveBalanceResponse balance(String leaveYear, BigDecimal remaining) {
        return new LeaveBalanceResponse(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "CL",
                "Casual Leave",
                leaveYear,
                remaining,
                BigDecimal.ZERO,
                remaining,
                BigDecimal.ZERO,
                remaining,
                LocalDate.now().minusMonths(6),
                LocalDate.now().plusMonths(6),
                false);
    }

    private static void setId(Object target, UUID id) {
        try {
            var field = target.getClass().getDeclaredField("id");
            field.setAccessible(true);
            field.set(target, id);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }
}
