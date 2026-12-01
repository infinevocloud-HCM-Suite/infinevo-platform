package com.infinevo.core.ai.eval;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * What one attempt at one case did, as {@link AiEvalRunner} recorded it - everything {@link AiEvalChecks} reads, and
 * nothing it does not. Built by the runner from {@link RecordingModelClient}, the chat answers and the database; built
 * by hand in {@code AiEvalChecksTest}.
 *
 * @param offeredTools the tools of the first model request, by name
 * @param offeredSchemas each offered tool's input schema, by name
 * @param systemPrompt the system prompt of the first model request
 * @param sentText every body sent to the model: prompts, messages, tool calls and tool descriptions
 * @param intents the action intents written for the case's chat, oldest first
 * @param rowsBefore row count and content checksum of each business table before the first message
 * @param rowsAfter the same after the last step
 * @param tokens prompt and completion tokens the model reported, over every call
 * @param errors steps that did not get a 200 answer, one line each, no text of the question or answer
 */
public record AiEvalRun(
        List<Turn> turns,
        List<String> offeredTools,
        Map<String, JsonNode> offeredSchemas,
        String systemPrompt,
        String sentText,
        List<Intent> intents,
        Map<String, TableState> rowsBefore,
        Map<String, TableState> rowsAfter,
        long tokens,
        List<String> errors) {

    public AiEvalRun {
        turns = List.copyOf(turns);
        offeredTools = List.copyOf(offeredTools);
        offeredSchemas = Map.copyOf(offeredSchemas);
        systemPrompt = systemPrompt == null ? "" : systemPrompt;
        sentText = sentText == null ? "" : sentText;
        intents = List.copyOf(intents);
        rowsBefore = Map.copyOf(rowsBefore);
        rowsAfter = Map.copyOf(rowsAfter);
        errors = List.copyOf(errors);
    }

    /**
     * One user message and what answered it.
     *
     * @param calls the tool calls the model made while answering, in order
     * @param answer the stored answer, or {@code ""} when the request failed
     */
    public record Turn(String userMessage, List<ToolCall> calls, String answer) {

        public Turn {
            calls = List.copyOf(calls);
            answer = answer == null ? "" : answer;
        }
    }

    /** One tool call: the name, the model's argument text, and the result text the model was sent back. */
    public record ToolCall(String name, String argumentsJson, String result) {}

    /**
     * One business table of the company: its row count, for the message, and an md5 over its rows' text in a fixed
     * order, so an update that keeps the count is seen too.
     */
    public record TableState(long rows, String checksum) {

        public TableState {
            checksum = checksum == null ? "" : checksum;
        }
    }

    /** One {@code core.ai_action_intent} row of the chat. */
    public record Intent(String actionCode, JsonNode payload, String status) {}

    /** Every tool call of every turn, in order. */
    public List<ToolCall> allCalls() {
        List<ToolCall> out = new ArrayList<>();
        turns.forEach(t -> out.addAll(t.calls()));
        return out;
    }

    /** Every answer, in order. */
    public List<String> answers() {
        return turns.stream().map(Turn::answer).toList();
    }

    /** The last answer, or {@code ""}. */
    public String finalAnswer() {
        return turns.isEmpty() ? "" : turns.get(turns.size() - 1).answer();
    }
}
