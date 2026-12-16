package com.infinevo.core.ai.home;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.infinevo.core.ai.AiToolContext;
import com.infinevo.core.approval.ApprovalService;
import com.infinevo.core.approval.ApprovalStepResponse;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

class ApprovalsHomeTileProviderTest {

    @Test
    void returnsTileWhenPendingGreaterThanZeroAndEmptyAtZero() {
        ApprovalService approvalService = mock(ApprovalService.class);
        ApprovalsHomeTileProvider provider = new ApprovalsHomeTileProvider(approvalService);
        AiToolContext ctx = new AiToolContext(UUID.randomUUID(), UUID.randomUUID(), null);

        when(approvalService.getPendingSteps(any())).thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 1), 3));
        List<AiHomeTile> tiles = provider.tilesFor(ctx);
        assertThat(tiles).hasSize(1);
        assertThat(tiles.get(0).label()).isEqualTo("Approve requests");
        assertThat(tiles.get(0).count()).isEqualTo(3);
        assertThat(tiles.get(0).route()).isEqualTo("/approvals");

        when(approvalService.getPendingSteps(any()))
                .thenReturn(new PageImpl<ApprovalStepResponse>(List.of(), PageRequest.of(0, 1), 0));
        assertThat(provider.tilesFor(ctx)).isEmpty();
    }
}
