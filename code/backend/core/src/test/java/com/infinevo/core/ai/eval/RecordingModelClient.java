package com.infinevo.core.ai.eval;

import com.infinevo.core.ai.AiModelClient;
import com.infinevo.core.ai.AiModelRequest;
import com.infinevo.core.ai.AiModelResponse;
import com.infinevo.core.ai.AiToolDescriptor;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The model client of the evaluation (W-114.23): passes every call to the client it wraps - the real
 * {@code AzureOpenAiModelClient}, or the scripted stub in {@code AiEvalRunnerIT} - and keeps each request and reply in
 * memory, for {@link AiEvalRunner} to read the turn back. Test code only; registered as the {@code @Primary} model
 * client by {@link AiEvalTestConfig}, so {@code AiChatServiceImpl} sends through it exactly what production sends.
 *
 * <p>Holds only the synthetic data of {@link AiEvalSeed}. {@link #reset()} clears it between cases.
 */
public class RecordingModelClient implements AiModelClient {

    private final AiModelClient delegate;
    private final List<Exchange> exchanges = new ArrayList<>();

    public RecordingModelClient(AiModelClient delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate must not be null");
    }

    /** One call: what was sent and what came back ({@code null} when the call threw). */
    public record Exchange(AiModelRequest request, AiModelResponse response) {}

    @Override
    public AiModelResponse send(AiModelRequest request) {
        AiModelResponse response = null;
        try {
            response = delegate.send(request);
            return response;
        } finally {
            synchronized (this) {
                exchanges.add(new Exchange(request, response));
            }
        }
    }

    /** The client this one wraps. */
    public AiModelClient delegate() {
        return delegate;
    }

    /** Every call since the last {@link #reset()}, oldest first. */
    public synchronized List<Exchange> exchanges() {
        return List.copyOf(exchanges);
    }

    /** How many calls have been kept; a runner marks a turn's start with it. */
    public synchronized int size() {
        return exchanges.size();
    }

    public synchronized void reset() {
        exchanges.clear();
    }

    /**
     * Everything one request sends to the model as text: the system prompt, every message with its tool calls, and
     * every tool's name, description and input schema. {@code AiEvalChecks.noIdentifiers} scans it.
     */
    public static String text(AiModelRequest request) {
        StringBuilder out = new StringBuilder(request.systemPrompt()).append('\n');
        for (AiModelRequest.Message m : request.messages()) {
            out.append(m.role()).append(": ");
            if (m.content() != null) {
                out.append(m.content());
            }
            for (AiModelResponse.ToolCall call : m.toolCalls()) {
                out.append(' ').append(call.name()).append(' ').append(call.argumentsJson());
            }
            out.append('\n');
        }
        for (AiToolDescriptor tool : request.tools()) {
            out.append(tool.name())
                    .append(": ")
                    .append(tool.description())
                    .append(' ')
                    .append(tool.inputSchema())
                    .append('\n');
        }
        return out.toString();
    }
}
