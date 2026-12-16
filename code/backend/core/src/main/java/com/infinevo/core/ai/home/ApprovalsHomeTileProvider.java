package com.infinevo.core.ai.home;

import com.infinevo.core.ai.AiToolContext;
import com.infinevo.core.approval.ApprovalService;
import java.util.List;
import java.util.Objects;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

/** Contributes "Approve requests" with the caller's live pending inbox count (W-114.37). */
@Component
public class ApprovalsHomeTileProvider implements AiHomeTileProvider {

    static final String TILE_ID = "approvals-pending";
    static final String LABEL = "Approve requests";
    static final String HINT = "Waiting in your approvals inbox";
    static final String ROUTE = "/approvals";

    private final ApprovalService approvalService;

    public ApprovalsHomeTileProvider(ApprovalService approvalService) {
        this.approvalService = Objects.requireNonNull(approvalService, "approvalService must not be null");
    }

    @Override
    public List<AiHomeTile> tilesFor(AiToolContext context) {
        long total = approvalService.getPendingSteps(PageRequest.of(0, 1)).getTotalElements();
        if (total <= 0) {
            return List.of();
        }
        int count = total > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) total;
        return List.of(new AiHomeTile(TILE_ID, LABEL, count, HINT, AiHomeTile.Kind.OPEN_SCREEN, null, ROUTE));
    }
}
