package com.infinevo.hrms.ai;

import static com.infinevo.core.ai.AiToolInputs.rejectUnknown;
import static com.infinevo.core.ai.AiToolInputs.schema;
import static com.infinevo.core.ai.AiToolInputs.text;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.infinevo.core.ai.AiActionField;
import com.infinevo.core.ai.AiProposedAction;
import com.infinevo.core.ai.AiTool;
import com.infinevo.core.ai.AiToolContext;
import com.infinevo.core.ai.AiToolInputs.BadInput;
import com.infinevo.core.ai.AiToolProvider;
import com.infinevo.core.ai.AiToolResult;
import com.infinevo.core.ai.AiToolResults;
import com.infinevo.core.ai.action.AiActionProposals;
import com.infinevo.hrms.performance.CycleSummaryResponse;
import com.infinevo.hrms.performance.PerformanceCycleResponse;
import com.infinevo.hrms.performance.PerformanceCycleStatus;
import com.infinevo.hrms.performance.PerformanceReader;
import com.infinevo.hrms.performance.PerformanceReviewResponse;
import com.infinevo.hrms.performance.PerformanceReviewStatus;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

/**
 * The AI helper's part of performance reviews (W-106.1 §12): four tools.
 *
 * <ul>
 *   <li>{@code hrms.performance_cycle_status} - the review cycles' progress, for HR ({@code hrms.performance.manage}).
 *   <li>{@code hrms.my_reviews} - the signed-in employee's own reviews ({@code hrms.performance.read_own}).
 *   <li>{@code hrms.team_reviews} - the reviews a manager is to rate ({@code hrms.performance.review_team}).
 *   <li>{@code hrms.propose_self_review} - proposes the employee's own self-review; Confirm submits it
 *       ({@link SelfReviewSubmitExecutor}).
 * </ul>
 *
 * <p>The helper never rates anyone, assigns a manager, activates or closes a cycle, or changes a deadline: there is no
 * such tool and no such executor. Each tool's description carries the steps of the screens; no answer carries an id.
 */
@Component
public class PerformanceAiToolProvider implements AiToolProvider {

    static final String TOOL_CYCLES = "hrms.performance_cycle_status";
    static final String TOOL_OWN = "hrms.my_reviews";
    static final String TOOL_TEAM = "hrms.team_reviews";
    static final String TOOL_SELF_REVIEW = "hrms.propose_self_review";

    static final String MANAGE = "hrms.performance.manage";
    static final String REVIEW_TEAM = "hrms.performance.review_team";
    static final String READ_OWN = "hrms.performance.read_own";
    static final String UPDATE_OWN = SelfReviewSubmitExecutor.UPDATE_OWN;

    static final String CYCLES_PATH = "/hrms/performance-cycles";
    static final String TEAM_PATH = "/hrms/performance-reviews";
    static final String OWN_PATH = "/me/reviews";

    /** Most cycles one answer lists, newest first. */
    static final int MAX_CYCLES = 5;

    static final String NO_CYCLE = "No review cycle has been created yet.";
    static final String NO_SUCH_CYCLE = "No review cycle has that name.";
    static final String NO_OWN = "You have no performance review yet. HR starts a review cycle.";
    static final String NO_TEAM = "No review is assigned to you to rate.";
    static final String NOTHING_TO_SELF_REVIEW = "You have no review waiting for your self-review.";
    static final String WHICH_CYCLE = "More than one review waits for your self-review. Ask which cycle: ";
    static final String SERVICE_FAILED = "The HRMS service could not answer just now. Try again later.";
    static final String NOT_ALLOWED = "Not available: the signed-in user is not allowed to see this";

    /** The steps of the screens, so the model answers "how do I" without guessing. */
    static final String HOW_TO = "How it is done on the screens: HR creates a cycle on HRMS, Performance cycles (name,"
            + " period, self-review deadline, manager review deadline), then presses Activate: every active employee"
            + " gets a review, with their reporting manager as the rater, or none. Each employee writes a self-review"
            + " with a rating from 1 to 5 on My portal, Reviews, by the self-review deadline. Then the manager rates on"
            + " HRMS, Team reviews, by the manager review deadline; HR rates reviews with no manager from the cycle's"
            + " Progress drawer, or assigns a manager there. Nobody rates their own review, and a rating cannot be"
            + " changed. HR can move either deadline with Edit deadlines, and closes the cycle with Close cycle;"
            + " nothing in a closed cycle can change. The scale: 1 Needs improvement, 2 Partially meets, 3 Meets,"
            + " 4 Exceeds, 5 Outstanding.";

    private static final Logger log = LoggerFactory.getLogger(PerformanceAiToolProvider.class);
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final PerformanceReader reader;
    private final AiActionProposals proposals;
    private final List<AiTool> tools;

    public PerformanceAiToolProvider(PerformanceReader reader, AiActionProposals proposals) {
        this.reader = Objects.requireNonNull(reader, "reader must not be null");
        this.proposals = Objects.requireNonNull(proposals, "proposals must not be null");
        this.tools = List.of(new Cycles(), new Own(), new Team(), new ProposeSelfReview());
    }

    @Override
    public List<AiTool> tools() {
        return tools;
    }

    // ── hrms.performance_cycle_status

    private final class Cycles implements AiTool {

        private final ObjectNode inputSchema = schema(Map.of(
                "cycle",
                NODES.objectNode()
                        .put("type", "string")
                        .put("maxLength", 150)
                        .put("description", "Part of the cycle's name. Leave out for the latest cycles.")));

        @Override
        public String name() {
            return TOOL_CYCLES;
        }

        @Override
        public String description() {
            return "The performance review cycles and their progress, newest first: stage, period, deadlines, how"
                    + " many reviews are rated, how many wait for the self-review or for the manager, how many have"
                    + " no manager, and the average rating. For 'how is the appraisal going' and 'how do I run a"
                    + " review cycle'. " + HOW_TO;
        }

        @Override
        public JsonNode inputSchema() {
            return inputSchema.deepCopy();
        }

        @Override
        public String requiredAction() {
            return MANAGE;
        }

        @Override
        public AiToolResult execute(AiToolContext ctx, JsonNode input) {
            return guarded(TOOL_CYCLES, () -> {
                JsonNode args = object(input, inputSchema);
                String wanted = text(args, "cycle");
                List<PerformanceCycleResponse> all = reader.listCycles();
                ObjectNode out = NODES.objectNode();
                out.put("screenPath", CYCLES_PATH);
                if (all.isEmpty()) {
                    out.put("message", NO_CYCLE);
                    out.put("howTo", HOW_TO);
                    return out;
                }
                List<PerformanceCycleResponse> chosen = wanted == null
                        ? all
                        : all.stream()
                                .filter(c -> c.name()
                                        .toLowerCase(Locale.ROOT)
                                        .contains(wanted.strip().toLowerCase(Locale.ROOT)))
                                .toList();
                if (chosen.isEmpty()) {
                    out.put("message", NO_SUCH_CYCLE);
                    return out;
                }
                ArrayNode list = out.putArray("cycles");
                for (PerformanceCycleResponse c :
                        chosen.stream().limit(MAX_CYCLES).toList()) {
                    ObjectNode row = list.addObject();
                    row.put("name", c.name());
                    row.put("stage", cycleWords(c.status()));
                    row.put("period", c.periodStart() + " to " + c.periodEnd());
                    row.put("selfReviewDeadline", String.valueOf(c.selfReviewDeadline()));
                    row.put("managerReviewDeadline", String.valueOf(c.managerReviewDeadline()));
                    if (c.status() != PerformanceCycleStatus.DRAFT) {
                        CycleSummaryResponse s = reader.getCycleSummary(c.id());
                        row.put("reviews", s.totalReviews());
                        row.put("rated", s.completedReviews());
                        row.put("waitingForSelfReview", s.pendingSelfReviews());
                        row.put("waitingForManager", s.pendingManagerReviews());
                        row.put("withoutManager", s.unassignedReviews());
                        if (s.averageRating() != null) {
                            row.put("averageRating", s.averageRating().toPlainString());
                        }
                    } else {
                        row.put("next", "Press Activate to give every active employee a review.");
                    }
                }
                if (chosen.size() > MAX_CYCLES) {
                    out.put("more", (chosen.size() - MAX_CYCLES) + " older cycles are on the screen.");
                }
                return AiToolResults.withoutIds(out);
            });
        }
    }

    // ── hrms.my_reviews

    private final class Own implements AiTool {

        private final ObjectNode inputSchema = schema(Map.of());

        @Override
        public String name() {
            return TOOL_OWN;
        }

        @Override
        public String description() {
            return "The signed-in person's own performance reviews: cycle, stage, deadlines, their self-rating, and"
                    + " the manager's rating and comments once rated. For 'what is my appraisal rating' and 'how do I"
                    + " write my self-review'. Takes no input.";
        }

        @Override
        public JsonNode inputSchema() {
            return inputSchema.deepCopy();
        }

        @Override
        public String requiredAction() {
            return READ_OWN;
        }

        @Override
        public boolean needsEmployee() {
            return true;
        }

        @Override
        public AiToolResult execute(AiToolContext ctx, JsonNode input) {
            return guarded(TOOL_OWN, () -> {
                object(input, inputSchema);
                List<PerformanceReviewResponse> mine = reader.getMyReviews();
                ObjectNode out = NODES.objectNode();
                out.put("screenPath", OWN_PATH);
                if (mine.isEmpty()) {
                    out.put("message", NO_OWN);
                    return out;
                }
                ArrayNode list = out.putArray("reviews");
                for (PerformanceReviewResponse r : mine) {
                    ObjectNode row = describe(list.addObject(), r);
                    if (r.managerRating() != null) {
                        row.put("managerRating", ratingWords(r.managerRating()));
                        put(row, "managerComments", r.managerComments());
                    }
                    row.put("next", ownNext(r));
                }
                return AiToolResults.withoutIds(out);
            });
        }
    }

    // ── hrms.team_reviews

    private final class Team implements AiTool {

        private final ObjectNode inputSchema = schema(Map.of());

        @Override
        public String name() {
            return TOOL_TEAM;
        }

        @Override
        public String description() {
            return "The reviews assigned to the signed-in manager to rate: employee, cycle, stage and the manager"
                    + " review deadline, and which are ready to rate now. Rating is done on HRMS, Team reviews; the"
                    + " helper never rates. Takes no input.";
        }

        @Override
        public JsonNode inputSchema() {
            return inputSchema.deepCopy();
        }

        @Override
        public String requiredAction() {
            return REVIEW_TEAM;
        }

        @Override
        public boolean needsEmployee() {
            return true;
        }

        @Override
        public AiToolResult execute(AiToolContext ctx, JsonNode input) {
            return guarded(TOOL_TEAM, () -> {
                object(input, inputSchema);
                List<PerformanceReviewResponse> team = reader.getTeamReviews();
                ObjectNode out = NODES.objectNode();
                out.put("screenPath", TEAM_PATH);
                if (team.isEmpty()) {
                    out.put("message", NO_TEAM);
                    return out;
                }
                ArrayNode list = out.putArray("reviews");
                for (PerformanceReviewResponse r : team) {
                    ObjectNode row = describe(list.addObject(), r);
                    put(row, "employee", r.employeeName());
                    put(row, "employeeNumber", r.employeeNumber());
                    row.put("readyToRate", r.canRate());
                }
                return AiToolResults.withoutIds(out);
            });
        }
    }

    // ── hrms.propose_self_review

    private final class ProposeSelfReview implements AiTool {

        private final ObjectNode inputSchema;

        ProposeSelfReview() {
            Map<String, ObjectNode> props = new LinkedHashMap<>();
            props.put(
                    "rating",
                    NODES.objectNode()
                            .put("type", "integer")
                            .put("minimum", 1)
                            .put("maximum", 5)
                            .put(
                                    "description",
                                    "The employee's own rating: 1 Needs improvement, 2 Partially meets, 3 Meets, 4"
                                            + " Exceeds, 5 Outstanding."));
            props.put(
                    "comments",
                    NODES.objectNode()
                            .put("type", "string")
                            .put("maxLength", 4000)
                            .put("description", "The employee's own words on their work in the period."));
            props.put(
                    "cycle",
                    NODES.objectNode()
                            .put("type", "string")
                            .put("maxLength", 150)
                            .put("description", "Part of the cycle's name; needed only when two reviews are open."));
            this.inputSchema = schema(props, "rating");
        }

        @Override
        public String name() {
            return TOOL_SELF_REVIEW;
        }

        @Override
        public String description() {
            return "Proposes the signed-in employee's own self-review. Nothing is sent: the user sees a card with the"
                    + " rating and comments and must press Confirm. Ask for the rating (1 to 5) and the comments, in"
                    + " the user's own words, if not given; never choose a rating for them. Once sent it goes to the"
                    + " manager and cannot be changed.";
        }

        @Override
        public JsonNode inputSchema() {
            return inputSchema.deepCopy();
        }

        @Override
        public String requiredAction() {
            return UPDATE_OWN;
        }

        @Override
        public boolean needsEmployee() {
            return true;
        }

        @Override
        public AiToolResult execute(AiToolContext ctx, JsonNode input) {
            try {
                JsonNode args = object(input, inputSchema);
                JsonNode ratingNode = args.get("rating");
                if (ratingNode == null || ratingNode.isNull()) {
                    throw new BadInput("rating is required. Ask the user for their own rating from 1 to 5.");
                }
                if (!ratingNode.canConvertToInt()
                        || !ratingNode.isIntegralNumber()
                        || ratingNode.asInt() < 1
                        || ratingNode.asInt() > 5) {
                    throw new BadInput("rating must be a whole number from 1 to 5");
                }
                String comments = text(args, "comments");
                if (comments != null && comments.length() > 4000) {
                    throw new BadInput("comments must be at most 4000 characters");
                }
                String cycle = text(args, "cycle");
                List<PerformanceReviewResponse> open = reader.getMyReviews().stream()
                        .filter(PerformanceReviewResponse::canSelfReview)
                        .filter(r -> cycle == null
                                || (r.cycleName() != null
                                        && r.cycleName()
                                                .toLowerCase(Locale.ROOT)
                                                .contains(cycle.strip().toLowerCase(Locale.ROOT))))
                        .toList();
                if (open.isEmpty()) {
                    throw new BadInput(NOTHING_TO_SELF_REVIEW);
                }
                if (open.size() > 1) {
                    throw new BadInput(WHICH_CYCLE
                            + String.join(
                                    ", ",
                                    open.stream()
                                            .map(PerformanceReviewResponse::cycleName)
                                            .toList())
                            + ".");
                }
                PerformanceReviewResponse review = open.get(0);
                AiProposedAction card = proposals.propose(
                        ctx,
                        SelfReviewSubmitExecutor.ACTION_CODE,
                        SelfReviewSubmitExecutor.payload(
                                review.id(), review.cycleName(), ratingNode.asInt(), comments));
                return AiToolResult.success(answer(card));
            } catch (BadInput e) {
                return AiToolResult.failure(e.getMessage());
            } catch (AccessDeniedException e) {
                return AiToolResult.failure(NOT_ALLOWED);
            } catch (IllegalArgumentException | IllegalStateException e) {
                return AiToolResult.failure(
                        e.getMessage() != null && e.getMessage().contains("already proposed")
                                ? "One step at a time. Ask the user about the next one."
                                : e.getMessage());
            } catch (RuntimeException e) {
                log.warn("AI tool {} failed: {}", TOOL_SELF_REVIEW, e.toString());
                return AiToolResult.failure(SERVICE_FAILED);
            }
        }
    }

    // ── shared

    private static ObjectNode describe(ObjectNode row, PerformanceReviewResponse r) {
        put(row, "cycle", r.cycleName());
        row.put("stage", reviewWords(r.status(), r.cycleStatus()));
        put(
                row,
                "selfReviewDeadline",
                r.selfReviewDeadline() == null ? null : r.selfReviewDeadline().toString());
        put(
                row,
                "managerReviewDeadline",
                r.managerReviewDeadline() == null
                        ? null
                        : r.managerReviewDeadline().toString());
        put(row, "manager", r.managerName() == null ? "No manager assigned; HR rates it" : r.managerName());
        if (r.selfRating() != null) {
            row.put("selfRating", ratingWords(r.selfRating()));
        }
        return row;
    }

    static String ownNext(PerformanceReviewResponse r) {
        if (r.cycleStatus() == PerformanceCycleStatus.CLOSED && r.status() != PerformanceReviewStatus.COMPLETED) {
            return "The cycle is closed. Nothing more can be added.";
        }
        return switch (r.status()) {
            case PENDING_SELF_REVIEW ->
                r.canSelfReview()
                        ? "Write your self-review on My portal, Reviews, by " + r.selfReviewDeadline() + "."
                        : "The self-review deadline has passed. Ask HR to move it.";
            case PENDING_MANAGER_REVIEW -> "Your manager rates it next.";
            case COMPLETED -> "Rated. Nothing more to do.";
        };
    }

    static String cycleWords(PerformanceCycleStatus status) {
        return switch (status) {
            case DRAFT -> "Draft, not started";
            case ACTIVE -> "Active";
            case CLOSED -> "Closed";
        };
    }

    static String reviewWords(PerformanceReviewStatus status, PerformanceCycleStatus cycle) {
        String words =
                switch (status) {
                    case PENDING_SELF_REVIEW -> "Waiting for the self-review";
                    case PENDING_MANAGER_REVIEW -> "Waiting for the manager's rating";
                    case COMPLETED -> "Rated";
                };
        return cycle == PerformanceCycleStatus.CLOSED && status != PerformanceReviewStatus.COMPLETED
                ? words + " (cycle closed)"
                : words;
    }

    static String ratingWords(int rating) {
        return rating + " - " + SelfReviewSubmitExecutor.ratingLabel(rating);
    }

    /** What the model reads: the card, and that the user must confirm. No ids. */
    private static JsonNode answer(AiProposedAction card) {
        ObjectNode out = NODES.objectNode();
        out.put("status", card.status().name());
        out.put("summary", card.summary());
        ArrayNode fields = out.putArray("fields");
        for (AiActionField field : card.fields()) {
            fields.addObject().put("label", field.label()).put("value", field.value());
        }
        out.put("note", "Nothing has been sent yet. The user must press Confirm on the card.");
        return out;
    }

    private interface Work {
        JsonNode run();
    }

    private static AiToolResult guarded(String tool, Work work) {
        try {
            JsonNode data = work.run();
            return AiToolResult.success(data == null ? NODES.nullNode() : data);
        } catch (BadInput e) {
            return AiToolResult.failure(e.getMessage());
        } catch (AccessDeniedException e) {
            return AiToolResult.failure(NOT_ALLOWED);
        } catch (RuntimeException e) {
            log.warn("AI tool {} failed: {}", tool, e.toString());
            return AiToolResult.failure(SERVICE_FAILED);
        }
    }

    private static JsonNode object(JsonNode input, ObjectNode inputSchema) {
        JsonNode args = input == null || input.isNull() ? NODES.objectNode() : input;
        if (!args.isObject()) {
            throw new BadInput("input must be a JSON object");
        }
        rejectUnknown(args, inputSchema.path("properties"));
        return args;
    }

    private static void put(ObjectNode out, String name, String value) {
        if (value != null && !value.isBlank()) {
            out.put(name, value);
        }
    }
}
