package com.infinevo.hrms.exit;

import com.infinevo.core.approval.ApprovalFlowType;
import com.infinevo.core.approval.ApprovalInstance;
import com.infinevo.core.approval.ApprovalInstanceRepository;
import com.infinevo.core.approval.ApprovalOutcomeHandler;
import com.infinevo.core.approval.StepDecision;
import com.infinevo.shared.tenant.TenantContext;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The manager answered a resignation in the approvals inbox (W-103 §3, P3). "Approve" agrees with the last day as it
 * stands; "Reject" records "does not agree" with the comment. Both move the exit to {@code WAITING_HR}, and HR is
 * asked to confirm. An exit that is no longer {@code SUBMITTED} is left alone: the manager agreed on the exit page,
 * HR confirmed over them, the employee withdrew or HR cancelled, each of which closes the instance, so a second
 * dispatch, or the sweep's retry of a closed instance, changes nothing.
 */
@Component
public class ExitApprovalOutcomeHandler implements ApprovalOutcomeHandler {

    private static final Logger log = LoggerFactory.getLogger(ExitApprovalOutcomeHandler.class);

    private final ApprovalInstanceRepository instances;
    private final EmployeeExitRepository exits;
    private final ExitNotifier notifier;

    public ExitApprovalOutcomeHandler(
            ApprovalInstanceRepository instances, EmployeeExitRepository exits, ExitNotifier notifier) {
        this.instances = Objects.requireNonNull(instances, "instances must not be null");
        this.exits = Objects.requireNonNull(exits, "exits must not be null");
        this.notifier = Objects.requireNonNull(notifier, "notifier must not be null");
    }

    @Override
    public ApprovalFlowType flowType() {
        return ApprovalFlowType.EXIT;
    }

    @Override
    @Transactional
    public void onApproved(UUID instanceId, List<StepDecision> decisions) {
        apply(instanceId, decisions, ManagerDecision.AGREED);
    }

    @Override
    @Transactional
    public void onRejected(UUID instanceId, List<StepDecision> decisions) {
        apply(instanceId, decisions, ManagerDecision.DISAGREED);
    }

    private void apply(UUID instanceId, List<StepDecision> decisions, ManagerDecision decision) {
        ApprovalInstance instance = instances.findById(instanceId).orElse(null);
        if (instance == null) {
            return;
        }
        boolean boundHere = false;
        if (!TenantContext.isBound()) {
            TenantContext.set(instance.getTenantId());
            boundHere = true;
        }
        try {
            EmployeeExit exit = exits.findByTenantIdAndId(instance.getTenantId(), instance.getSubjectId())
                    .orElse(null);
            if (exit == null || exit.getStatus() != ExitStatus.SUBMITTED) {
                log.debug("Outcome of instance {} ignored: the exit has moved on", instanceId);
                return;
            }
            StepDecision last = lastDecision(decisions);
            String comment = last == null ? null : trim(last.comment());
            Instant at = instance.getCompletedAt() != null ? instance.getCompletedAt() : Instant.now();
            exit.managerAnswered(decision, comment, at, ExitActor.SYSTEM);
            exits.saveAndFlush(exit);
            notifier.confirmationDue(exit.getTenantId(), exit);
            log.info("Exit {} answered {} by the manager in tenant {}", exit.getId(), decision, exit.getTenantId());
        } finally {
            if (boundHere) {
                TenantContext.clear();
            }
        }
    }

    private static String trim(String comment) {
        if (comment == null || comment.isBlank()) {
            return null;
        }
        String t = comment.trim();
        return t.length() > EmployeeExit.MAX_NOTE ? t.substring(0, EmployeeExit.MAX_NOTE) : t;
    }

    private static StepDecision lastDecision(List<StepDecision> decisions) {
        if (decisions == null) {
            return null;
        }
        for (int i = decisions.size() - 1; i >= 0; i--) {
            StepDecision d = decisions.get(i);
            if (d != null && d.decision() != null) {
                return d;
            }
        }
        return null;
    }
}
