package com.infinevo.hrms.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.infinevo.core.ai.AiActionField;
import com.infinevo.core.ai.AiToolContext;
import com.infinevo.core.ai.action.AiActionDescription;
import com.infinevo.core.ai.action.AiActionExecutor;
import com.infinevo.hrms.performance.PerformanceConflictException;
import com.infinevo.hrms.performance.PerformanceNotFoundException;
import com.infinevo.hrms.performance.PerformanceReviewResponse;
import com.infinevo.hrms.performance.PerformanceValidationException;
import com.infinevo.hrms.performance.SelfReviewRequest;
import com.infinevo.hrms.performance.SelfReviewSubmitter;
import com.infinevo.shared.entitlement.PlatformModule;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Submits the self-review the AI helper proposed to the signed-in employee (W-106.1 §12). Confirm calls
 * {@link SelfReviewSubmitter#submitSelfReview}, what {@code PATCH /api/v1/performance/reviews/{id}/self-submit} calls,
 * so every check of the screen runs again: someone else's review, a passed deadline, a closed cycle or a review
 * already submitted ends {@code FAILED} with the reason.
 *
 * <p>It takes {@link SelfReviewSubmitter} only, so it cannot rate, assign a manager, or change a cycle
 * ({@code NoPerformanceRatingActionTest}).
 */
@Component
public class SelfReviewSubmitExecutor implements AiActionExecutor {

    public static final String ACTION_CODE = "hrms.performance.self_review";
    static final String UPDATE_OWN = "hrms.performance.update_own";

    static final String REVIEW = "reviewId";
    static final String CYCLE = "cycle";
    static final String RATING = "rating";
    static final String COMMENTS = "comments";

    static final String AFTER = "Your self-review goes to your manager, who rates the review. It cannot be changed"
            + " once sent. You see the manager's rating on My portal, Reviews once it is given.";

    private static final List<String> LABELS =
            List.of("Needs improvement", "Partially meets", "Meets", "Exceeds", "Outstanding");

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final SelfReviewSubmitter submitter;

    public SelfReviewSubmitExecutor(SelfReviewSubmitter submitter) {
        this.submitter = Objects.requireNonNull(submitter, "submitter must not be null");
    }

    @Override
    public String actionCode() {
        return ACTION_CODE;
    }

    @Override
    public String requiredAction() {
        return UPDATE_OWN;
    }

    @Override
    public PlatformModule requiredModule() {
        return PlatformModule.HRMS;
    }

    @Override
    public AiActionDescription describe(AiToolContext ctx, JsonNode payload) {
        int rating = payload.path(RATING).asInt();
        String cycle = payload.path(CYCLE).asText("");
        List<AiActionField> fields = new ArrayList<>();
        fields.add(new AiActionField("Review cycle", cycle));
        fields.add(new AiActionField("Your rating", rating + " - " + ratingLabel(rating)));
        if (payload.hasNonNull(COMMENTS)) {
            fields.add(new AiActionField("Your comments", payload.path(COMMENTS).asText()));
        }
        fields.add(new AiActionField("What happens", AFTER));
        return new AiActionDescription("Submit your self-review for " + cycle, fields);
    }

    @Override
    public JsonNode execute(AiToolContext ctx, JsonNode payload) {
        PerformanceReviewResponse saved;
        try {
            saved = submitter.submitSelfReview(
                    UUID.fromString(payload.path(REVIEW).asText()),
                    new SelfReviewRequest(
                            payload.path(RATING).asInt(),
                            payload.hasNonNull(COMMENTS)
                                    ? payload.path(COMMENTS).asText()
                                    : null));
        } catch (PerformanceValidationException | PerformanceConflictException | PerformanceNotFoundException e) {
            throw new IllegalStateException(e.getMessage());
        }
        ObjectNode result = NODES.objectNode();
        result.put("reviewId", saved.id().toString());
        result.put("status", saved.status().name());
        return result;
    }

    /** The words of a rating on the fixed scale: 4 is "Exceeds". */
    static String ratingLabel(int rating) {
        return rating >= 1 && rating <= LABELS.size() ? LABELS.get(rating - 1) : String.valueOf(rating);
    }

    static ObjectNode payload(UUID reviewId, String cycleName, int rating, String comments) {
        ObjectNode p = NODES.objectNode();
        p.put(REVIEW, reviewId.toString());
        p.put(CYCLE, cycleName == null ? "" : cycleName);
        p.put(RATING, rating);
        if (comments != null) {
            p.put(COMMENTS, comments);
        }
        return p;
    }
}
