package com.infinevo.payroll.ai;

import com.infinevo.core.ai.AiToolContext;
import com.infinevo.core.ai.home.AiHomeTile;
import com.infinevo.core.ai.home.AiHomeTileProvider;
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
import java.time.YearMonth;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Contributes payroll role tiles with live counts to {@code GET /api/v1/ai/home} (W-114.38).
 */
@Component
public class PayrollHomeTileProvider implements AiHomeTileProvider {

    static final String RUN_READ = "payroll.run.read";
    static final String SETTLEMENT_READ = "payroll.settlement.read";
    static final String SALARY_MANAGE = "payroll.salary.manage";
    static final int CLAIM_PAGE_SIZE = 200;
    static final int MAX_CLAIM_PAGES = 25;

    private final PermissionService permissions;
    private final PayRunRepository payRunRepository;
    private final PayRunCheckService payRunCheckService;
    private final ApprovalService approvalService;
    private final LeaverNoSettlementCheck leaverCheck;
    private final TenantClock tenantClock;

    public PayrollHomeTileProvider(
            PermissionService permissions,
            PayRunRepository payRunRepository,
            PayRunCheckService payRunCheckService,
            ApprovalService approvalService,
            LeaverNoSettlementCheck leaverCheck,
            TenantClock tenantClock) {
        this.permissions = Objects.requireNonNull(permissions, "permissions must not be null");
        this.payRunRepository = Objects.requireNonNull(payRunRepository, "payRunRepository must not be null");
        this.payRunCheckService = Objects.requireNonNull(payRunCheckService, "payRunCheckService must not be null");
        this.approvalService = Objects.requireNonNull(approvalService, "approvalService must not be null");
        this.leaverCheck = Objects.requireNonNull(leaverCheck, "leaverCheck must not be null");
        this.tenantClock = Objects.requireNonNull(tenantClock, "tenantClock must not be null");
    }

    /**
     * Its own read-only transaction: the repository and tenant-clock reads here need one for the
     * tenant binding, and the home view deliberately opens none, so a failure here skips only this
     * provider.
     */
    @Override
    @Transactional(readOnly = true)
    public List<AiHomeTile> tilesFor(AiToolContext context) {
        UUID tenantId = context.tenantId();
        List<AiHomeTile> tiles = new ArrayList<>();

        boolean canReadRun = permissions.holds(RUN_READ);
        boolean canReadSettlement = permissions.holds(SETTLEMENT_READ);
        boolean canManageSalary = permissions.holds(SALARY_MANAGE);

        PayRunChecksResponse runChecks = null;
        YearMonth targetMonth = resolveTargetMonth(tenantId);

        if (canReadRun) {
            Optional<PayRun> targetRun = payRunRepository.findFirstByTenantIdAndPeriodAndRunTypeAndStatusNot(
                    tenantId, targetMonth.toString(), PayRunType.REGULAR, PayRunStatus.CANCELLED);

            String monthLabel = targetMonth.getMonth().getDisplayName(TextStyle.FULL, Locale.ENGLISH);
            String label = "Run " + monthLabel + " payroll";
            if (targetRun.isPresent()) {
                runChecks = payRunCheckService.checks(targetRun.get().getId());
                int count = runChecks.checks().size();
                String hint = count > 0 ? count + " to check" : "Ready";
                tiles.add(new AiHomeTile(
                        "payroll-run",
                        label,
                        count > 0 ? count : null,
                        hint,
                        AiHomeTile.Kind.OPEN_SCREEN,
                        null,
                        "/payroll/runs/" + targetRun.get().getId()));
            } else {
                tiles.add(new AiHomeTile(
                        "payroll-run", label, null, "Ready", AiHomeTile.Kind.OPEN_SCREEN, null, "/payroll/runs"));
            }
        }

        int claimCount = pendingClaimCount();
        if (claimCount > 0) {
            // Already counted by the approvals tile: adds nothing to the badge.
            tiles.add(new AiHomeTile(
                    "payroll-claims-approve",
                    "Claims to approve",
                    claimCount,
                    "Claims waiting for your approval",
                    AiHomeTile.Kind.OPEN_SCREEN,
                    null,
                    "/approvals?flowType=REIMBURSEMENT",
                    0));
        }

        if (canReadSettlement) {
            int leaverCount = resolveLeaverCount(tenantId, targetMonth, runChecks);
            if (leaverCount > 0) {
                // When the run tile is shown, its leaver check already counts towards the badge.
                tiles.add(new AiHomeTile(
                        "payroll-leaver-settlement",
                        "Someone is leaving",
                        leaverCount,
                        "Leavers with no settlement",
                        AiHomeTile.Kind.OPEN_SCREEN,
                        null,
                        "/payroll/settlements/new",
                        runChecks != null ? 0 : leaverCount));
            }
        }

        if (canManageSalary) {
            tiles.add(new AiHomeTile(
                    "payroll-revise-salary",
                    "Revise a salary",
                    null,
                    "How to revise an employee's salary",
                    AiHomeTile.Kind.ASK,
                    "How do I revise an employee's salary?",
                    null));
        }

        if (canReadRun) {
            tiles.add(new AiHomeTile(
                    "payroll-pay-diff",
                    "Why is someone's pay different?",
                    null,
                    "Compare this month's pay run with last month",
                    AiHomeTile.Kind.ASK,
                    "Why is someone's pay different in this month's pay run?",
                    null));
        }

        return List.copyOf(tiles);
    }

    /** Every pending reimbursement step in the caller's inbox, not only the first page. */
    private int pendingClaimCount() {
        int count = 0;
        Page<ApprovalStepResponse> page;
        int pageNo = 0;
        do {
            page = approvalService.getPendingSteps(PageRequest.of(pageNo++, CLAIM_PAGE_SIZE));
            count += (int) page.getContent().stream()
                    .filter(step -> step.flowType() == ApprovalFlowType.REIMBURSEMENT)
                    .count();
        } while (page.hasNext() && pageNo < MAX_CLAIM_PAGES);
        return count;
    }

    private YearMonth resolveTargetMonth(UUID tenantId) {
        return payRunRepository
                .findFirstByTenantIdAndRunTypeAndStatusInOrderByPeriodDesc(
                        tenantId, PayRunType.REGULAR, Set.of(PayRunStatus.PAID))
                .map(run -> run.getPeriod().plusMonths(1))
                .orElseGet(() -> YearMonth.from(tenantClock.today()));
    }

    private int resolveLeaverCount(UUID tenantId, YearMonth targetMonth, PayRunChecksResponse runChecks) {
        if (runChecks != null) {
            return runChecks.checks().stream()
                    .filter(c -> LeaverNoSettlementCheck.CODE.equals(c.code()))
                    .findFirst()
                    .map(PayRunCheck::count)
                    .orElse(0);
        }
        return leaverCheck
                .evaluatePeriod(tenantId, targetMonth)
                .map(PayRunCheck::count)
                .orElse(0);
    }
}
