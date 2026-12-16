package com.infinevo.payroll.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.infinevo.core.ai.AiToolContext;
import com.infinevo.core.ai.home.AiHomeTile;
import com.infinevo.core.approval.ApprovalFlowType;
import com.infinevo.core.approval.ApprovalService;
import com.infinevo.core.approval.ApprovalStepResponse;
import com.infinevo.core.tenant.TenantClock;
import com.infinevo.payroll.payrun.PayRun;
import com.infinevo.payroll.payrun.PayRunRepository;
import com.infinevo.payroll.payrun.PayRunStatus;
import com.infinevo.payroll.payrun.PayRunType;
import com.infinevo.payroll.payrun.check.LeaverNoSettlementCheck;
import com.infinevo.payroll.payrun.check.PayRunCheck;
import com.infinevo.payroll.payrun.check.PayRunCheckService;
import com.infinevo.payroll.payrun.check.PayRunChecksResponse;
import com.infinevo.shared.authz.PermissionService;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

class PayrollHomeTileProviderTest {

    private static final UUID TENANT_ID = UUID.randomUUID();
    private static final LocalDate DEC_DATE = LocalDate.of(2026, 12, 10);

    private PermissionService permissions;
    private PayRunRepository payRunRepository;
    private PayRunCheckService payRunCheckService;
    private ApprovalService approvalService;
    private LeaverNoSettlementCheck leaverCheck;
    private TenantClock tenantClock;
    private PayrollHomeTileProvider provider;
    private AiToolContext ctx;

    @BeforeEach
    void setUp() {
        permissions = mock(PermissionService.class);
        payRunRepository = mock(PayRunRepository.class);
        payRunCheckService = mock(PayRunCheckService.class);
        approvalService = mock(ApprovalService.class);
        leaverCheck = mock(LeaverNoSettlementCheck.class);
        tenantClock = mock(TenantClock.class);
        when(tenantClock.today()).thenReturn(DEC_DATE);
        when(approvalService.getPendingSteps(any())).thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 100), 0));
        when(leaverCheck.evaluatePeriod(any(), any())).thenReturn(Optional.empty());

        provider = new PayrollHomeTileProvider(
                permissions, payRunRepository, payRunCheckService, approvalService, leaverCheck, tenantClock);
        ctx = new AiToolContext(TENANT_ID, UUID.randomUUID(), null);
    }

    @Test
    void employeeWithNoPermissionsOrPendingClaimsGetsNoTiles() {
        when(permissions.holds(any())).thenReturn(false);

        assertThat(provider.tilesFor(ctx)).isEmpty();
    }

    @Test
    void payrollOfficerSeesRunChecksClaimCountLeaverCountAndAskTiles() {
        when(permissions.holds(PayrollHomeTileProvider.RUN_READ)).thenReturn(true);
        when(permissions.holds(PayrollHomeTileProvider.SETTLEMENT_READ)).thenReturn(true);
        when(permissions.holds(PayrollHomeTileProvider.SALARY_MANAGE)).thenReturn(true);

        PayRun octPaid = mock(PayRun.class);
        when(octPaid.getPeriod()).thenReturn(YearMonth.of(2026, 10));
        when(payRunRepository.findFirstByTenantIdAndRunTypeAndStatusInOrderByPeriodDesc(
                        TENANT_ID, PayRunType.REGULAR, Set.of(PayRunStatus.PAID)))
                .thenReturn(Optional.of(octPaid));

        UUID novRunId = UUID.randomUUID();
        PayRun novRun = mock(PayRun.class);
        when(novRun.getId()).thenReturn(novRunId);
        when(payRunRepository.findFirstByTenantIdAndPeriodAndRunTypeAndStatusNot(
                        TENANT_ID, "2026-11", PayRunType.REGULAR, PayRunStatus.CANCELLED))
                .thenReturn(Optional.of(novRun));

        when(payRunCheckService.checks(novRunId))
                .thenReturn(new PayRunChecksResponse(
                        novRunId,
                        "2026-11",
                        List.of(
                                new PayRunCheck("CLAIM_WAITING", "BEFORE_COMPUTE", 1, null, List.of(), "/approvals"),
                                new PayRunCheck(
                                        LeaverNoSettlementCheck.CODE,
                                        "BEFORE_COMPUTE",
                                        2,
                                        null,
                                        List.of(),
                                        "/payroll/settlements/new"))));

        ApprovalStepResponse claimStep = mock(ApprovalStepResponse.class);
        when(claimStep.flowType()).thenReturn(ApprovalFlowType.REIMBURSEMENT);
        when(approvalService.getPendingSteps(any()))
                .thenReturn(new PageImpl<>(List.of(claimStep), PageRequest.of(0, 100), 1));

        List<AiHomeTile> tiles = provider.tilesFor(ctx);
        assertThat(tiles).hasSize(5);
        assertThat(tiles.get(0).label()).isEqualTo("Run November payroll");
        assertThat(tiles.get(0).count()).isEqualTo(2);
        assertThat(tiles.get(0).hint()).isEqualTo("2 to check");
        assertThat(tiles.get(0).route()).isEqualTo("/payroll/runs/" + novRunId);
        assertThat(tiles.get(1).label()).isEqualTo("Claims to approve");
        assertThat(tiles.get(1).count()).isEqualTo(1);
        assertThat(tiles.get(2).label()).isEqualTo("Someone is leaving");
        assertThat(tiles.get(2).count()).isEqualTo(2);
        assertThat(tiles.get(3).label()).isEqualTo("Revise a salary");
        assertThat(tiles.get(4).label()).isEqualTo("Why is someone's pay different?");
    }

    @org.junit.jupiter.api.Test
    void tilesForOpensItsOwnReadOnlyTransaction() throws NoSuchMethodException {
        // The home view opens none; the repository reads here need one for the tenant binding.
        org.springframework.transaction.annotation.Transactional tx = PayrollHomeTileProvider.class
                .getMethod("tilesFor", com.infinevo.core.ai.AiToolContext.class)
                .getAnnotation(org.springframework.transaction.annotation.Transactional.class);
        org.assertj.core.api.Assertions.assertThat(tx).isNotNull();
        org.assertj.core.api.Assertions.assertThat(tx.readOnly()).isTrue();
    }
}
