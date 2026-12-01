package com.infinevo.core.ai;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * What one AI chat request did, for the one {@code ai_request} log line, the metrics and the month's token totals
 * (W-114.24, spec "What is recorded for each request"). Holds counts and names only - never the question, a tool's
 * arguments or result, or the answer.
 *
 * @param sessionId the chat; {@code null} never, as a request with no chat is refused before it is counted
 * @param finishReason the last model reply's {@code finish_reason}, {@code null} when no model reply came back
 * @param rounds model calls made, 0 for a request refused before the model
 * @param tools the tools called, in order, as offered names; a name the model made up is {@code (not offered)}
 * @param toolResults for each entry of {@code tools}, whether it ran and answered data
 * @param filterStop {@code none}, {@code question} or {@code answer}
 * @param errorKind for a failure, the HTTP status Azure answered or {@code timeout}; {@code null} otherwise
 */
public record AiRequestOutcome(
        UUID tenantId,
        UUID sessionId,
        Outcome outcome,
        String finishReason,
        int rounds,
        List<String> tools,
        List<Boolean> toolResults,
        long inputTokens,
        long outputTokens,
        long cachedInputTokens,
        long durationMs,
        String filterStop,
        String errorKind) {

    public AiRequestOutcome {
        Objects.requireNonNull(outcome, "outcome must not be null");
        tools = tools == null ? List.of() : List.copyOf(tools);
        toolResults = toolResults == null ? List.of() : List.copyOf(toolResults);
        filterStop = filterStop == null ? "none" : filterStop;
    }

    /** How a request ended. */
    public enum Outcome {
        ANSWERED,
        FILTERED,
        ROUND_LIMIT,
        MODEL_ERROR,
        TIMEOUT,
        CAP_REACHED,
        RATE_LIMITED,
        DISABLED
    }
}
