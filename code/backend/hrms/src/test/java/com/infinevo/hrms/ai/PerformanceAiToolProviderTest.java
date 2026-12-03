package com.infinevo.hrms.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.infinevo.core.ai.AiIntentStatus;
import com.infinevo.core.ai.AiProposedAction;
import com.infinevo.core.ai.AiTool;
import com.infinevo.core.ai.AiToolContext;
import com.infinevo.core.ai.AiToolResult;
import com.infinevo.core.ai.action.AiActionDescription;
import com.infinevo.core.ai.action.AiActionProposals;
import com.infinevo.hrms.performance.CycleSummaryResponse;
import com.infinevo.hrms.performance.PerformanceConflictException;
import com.infinevo.hrms.performance.PerformanceCycleResponse;
import com.infinevo.hrms.performance.PerformanceCycleStatus;
import com.infinevo.hrms.performance.PerformanceReader;
import com.infinevo.hrms.performance.PerformanceReviewResponse;
import com.infinevo.hrms.performance.PerformanceReviewStatus;
import com.infinevo.hrms.performance.SelfReviewRequest;
import com.infinevo.hrms.performance.SelfReviewSubmitter;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** W-106.1 §12: the four performance tools and the self-review executor. */
class PerformanceAiToolProviderTest {

    private static final Pattern UUID_TEXT =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    private final ObjectMapper json = new ObjectMapper();
    private final AiToolContext ctx = new AiToolContext(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    private final UUID cycleId = UUID.randomUUID();
    private final UUID reviewId = UUID.randomUUID();

    private PerformanceReader reader;
    private SelfReviewSubmitter submitter;
    private AiActionProposals proposals;
    private SelfReviewSubmitExecutor executor;
    private List<JsonNode> proposed;
    private AiTool cycles;
    private AiTool own;
    private AiTool team;
    private AiTool selfReview;

    @BeforeEach
    void setUp() {
        reader = mock(PerformanceReader.class);
        submitter = mock(SelfReviewSubmitter.class);
        proposals = mock(AiActionProposals.class);
        executor = new SelfReviewSubmitExecutor(submitter);
        proposed = new ArrayList<>();
        when(proposals.propose(any(), any(), any())).thenAnswer(inv -> {
            JsonNode payload = inv.getArgument(2);
            proposed.add(payload);
            AiActionDescription d = executor.describe(ctx, payload);
            return new AiProposedAction(
                    UUID.randomUUID(),
                    inv.getArgument(1),
                    d.summary(),
                    d.fields(),
                    AiIntentStatus.PROPOSED,
                    Instant.now());
        });
        List<AiTool> tools = new PerformanceAiToolProvider(reader, proposals).tools();
        cycles = tools.get(0);
        own = tools.get(1);
        team = tools.get(2);
        selfReview = tools.get(3);
    }

    @Test
    @DisplayName("Four tools, each behind its action; the descriptions carry the steps of the screens")
    void toolsAndActions() {
        assertThat(cycles.name()).isEqualTo("hrms.performance_cycle_status");
        assertThat(cycles.requiredAction()).isEqualTo("hrms.performance.manage");
        assertThat(cycles.description()).contains("Activate", "Close cycle", "Edit deadlines");
        assertThat(own.requiredAction()).isEqualTo("hrms.performance.read_own");
        assertThat(team.requiredAction()).isEqualTo("hrms.performance.review_team");
        assertThat(selfReview.requiredAction()).isEqualTo("hrms.performance.update_own");
        assertThat(selfReview.description()).contains("Confirm", "never choose a rating");
        assertThat(executor.requiredAction()).isEqualTo("hrms.performance.update_own");
    }

    @Test
    @DisplayName("Cycle status: progress in words and numbers, no ids; with no cycle it says so with the steps")
    void cycleStatus() {
        when(reader.listCycles()).thenReturn(List.of());
        assertThat(text(cycles.execute(ctx, null))).contains("No review cycle has been created yet");

        when(reader.listCycles()).thenReturn(List.of(cycle(PerformanceCycleStatus.ACTIVE)));
        when(reader.getCycleSummary(cycleId))
                .thenReturn(new CycleSummaryResponse(
                        cycleId,
                        "FY 2026",
                        PerformanceCycleStatus.ACTIVE,
                        LocalDate.of(2026, 11, 20),
                        LocalDate.of(2026, 11, 30),
                        10,
                        4,
                        3,
                        3,
                        2,
                        40,
                        new BigDecimal("3.75")));
        AiToolResult result = cycles.execute(ctx, json.createObjectNode().put("cycle", "fy"));
        String out = text(result);
        assertThat(out).contains("\"rated\":4", "\"withoutManager\":2", "3.75", "Active");
        assertThat(UUID_TEXT.matcher(out).find()).isFalse();
    }

    @Test
    @DisplayName("My reviews: no manager rating before it is given; the next step in words")
    void ownReviews() {
        when(reader.getMyReviews())
                .thenReturn(List.of(review(PerformanceReviewStatus.PENDING_SELF_REVIEW, true, null)));
        String out = text(own.execute(ctx, null));
        assertThat(out)
                .contains("Waiting for the self-review", "Write your self-review")
                .doesNotContain("managerRating");
        assertThat(UUID_TEXT.matcher(out).find()).isFalse();
    }

    @Test
    @DisplayName("Propose self-review: refuses without a rating or outside 1-5, and proposes a card the user confirms")
    void proposeSelfReview() {
        when(reader.getMyReviews())
                .thenReturn(List.of(review(PerformanceReviewStatus.PENDING_SELF_REVIEW, true, null)));
        assertThat(selfReview.execute(ctx, json.createObjectNode()).error()).contains("rating is required");
        assertThat(selfReview
                        .execute(ctx, json.createObjectNode().put("rating", 6))
                        .error())
                .contains("1 to 5");
        verify(proposals, never()).propose(any(), any(), any());

        AiToolResult ok =
                selfReview.execute(ctx, json.createObjectNode().put("rating", 4).put("comments", "Shipped"));
        assertThat(text(ok)).contains("4 - Exceeds", "Confirm");
        verify(proposals).propose(eq(ctx), eq(SelfReviewSubmitExecutor.ACTION_CODE), any());
        assertThat(proposed.get(0).get("reviewId").asText()).isEqualTo(reviewId.toString());
    }

    @Test
    @DisplayName("Propose self-review: nothing open is said plainly")
    void nothingToSelfReview() {
        when(reader.getMyReviews())
                .thenReturn(List.of(review(PerformanceReviewStatus.PENDING_MANAGER_REVIEW, false, null)));
        assertThat(selfReview
                        .execute(ctx, json.createObjectNode().put("rating", 3))
                        .error())
                .isEqualTo(PerformanceAiToolProvider.NOTHING_TO_SELF_REVIEW);
    }

    @Test
    @DisplayName("Confirm submits through the narrow interface; a refusal becomes the failure reason")
    void executorSubmits() {
        JsonNode payload = SelfReviewSubmitExecutor.payload(reviewId, "FY 2026", 4, "Shipped");
        when(submitter.submitSelfReview(eq(reviewId), any()))
                .thenReturn(review(PerformanceReviewStatus.PENDING_MANAGER_REVIEW, false, null));
        assertThat(executor.execute(ctx, payload).get("status").asText()).isEqualTo("PENDING_MANAGER_REVIEW");
        verify(submitter).submitSelfReview(reviewId, new SelfReviewRequest(4, "Shipped"));

        when(submitter.submitSelfReview(eq(reviewId), any()))
                .thenThrow(new PerformanceConflictException("The self-review deadline has passed"));
        assertThatThrownBy(() -> executor.execute(ctx, payload))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The self-review deadline has passed");
    }

    private PerformanceCycleResponse cycle(PerformanceCycleStatus status) {
        return new PerformanceCycleResponse(
                cycleId,
                "FY 2026",
                LocalDate.of(2026, 4, 1),
                LocalDate.of(2027, 3, 31),
                LocalDate.of(2026, 11, 20),
                LocalDate.of(2026, 11, 30),
                status,
                Instant.now(),
                null,
                Instant.now(),
                Instant.now());
    }

    private PerformanceReviewResponse review(PerformanceReviewStatus status, boolean canSelfReview, Integer rating) {
        return new PerformanceReviewResponse(
                reviewId,
                cycleId,
                "FY 2026",
                PerformanceCycleStatus.ACTIVE,
                LocalDate.of(2026, 11, 20),
                LocalDate.of(2026, 11, 30),
                ctx.employeeId(),
                "Asha Rao",
                "E-001",
                UUID.randomUUID(),
                "Ravi Kumar",
                null,
                null,
                null,
                rating,
                null,
                null,
                status,
                canSelfReview,
                false);
    }

    private static String text(AiToolResult result) {
        assertThat(result.error()).as("tool error").isNull();
        return result.data().toString();
    }
}
