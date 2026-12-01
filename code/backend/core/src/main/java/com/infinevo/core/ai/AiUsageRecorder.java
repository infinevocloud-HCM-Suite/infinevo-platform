package com.infinevo.core.ai;

import static net.logstash.logback.argument.StructuredArguments.kv;

import com.infinevo.shared.logging.MdcLoggingContext;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Metrics;
import io.micrometer.core.instrument.Timer;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Records one AI chat request (W-114.24): adds its tokens to the month's {@code core.ai_usage} row, writes one
 * {@code ai_request} log line and counts the metrics.
 *
 * <p>Called once per request from {@link AiChatServiceImpl}, in a {@code finally}, so a failed request is recorded with
 * the tokens it used. A failure in here is logged and never reaches the user's request. The log line and the metrics
 * hold ids, counts and tool names only - never the question, a tool's arguments or result, or the answer. The month is
 * the calendar month in UTC, as {@link AiAccessGateImpl} counts it.
 */
@Service
public class AiUsageRecorder {

    /** The logger of the {@code ai_request} and {@code ai_cap_80} lines; the alert rule matches its messages. */
    public static final String LOGGER = "com.infinevo.core.ai.usage";

    static final String REQUESTS = "infinevo.ai.requests";
    static final String TOKENS = "infinevo.ai.tokens";
    static final String TOOL_CALLS = "infinevo.ai.tool.calls";
    static final String DURATION = "infinevo.ai.request.duration";
    static final String ROUNDS = "infinevo.ai.rounds";

    private static final Logger usage = LoggerFactory.getLogger(LOGGER);
    private static final Logger log = LoggerFactory.getLogger(AiUsageRecorder.class);

    private final AiUsageRepository repository;
    private final MeterRegistry meters;
    private final String deployment;
    private final Clock clock;

    @Autowired
    public AiUsageRecorder(
            AiUsageRepository repository,
            ObjectProvider<MeterRegistry> meters,
            @Value("${infinevo.ai.deployment:}") String deployment) {
        this(repository, meters.getIfAvailable(() -> Metrics.globalRegistry), deployment, Clock.systemUTC());
    }

    AiUsageRecorder(AiUsageRepository repository, MeterRegistry meters, String deployment, Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.meters = Objects.requireNonNull(meters, "meters must not be null");
        this.deployment = deployment == null || deployment.isBlank() ? "stub" : deployment.strip();
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    /** Records the request. Never throws. */
    public void record(AiRequestOutcome outcome) {
        if (outcome == null) {
            return;
        }
        try {
            addTokens(outcome);
        } catch (RuntimeException e) {
            // The class only: the request count was already taken by consume(); the answer still goes back.
            log.warn(
                    "AI usage: the request's tokens were not added: {}",
                    e.getClass().getName());
        }
        try {
            writeLine(outcome);
        } catch (RuntimeException e) {
            log.warn(
                    "AI usage: the request line was not written: {}",
                    e.getClass().getName());
        }
        try {
            count(outcome);
        } catch (RuntimeException e) {
            log.warn(
                    "AI usage: the request metrics were not counted: {}",
                    e.getClass().getName());
        }
    }

    private void addTokens(AiRequestOutcome o) {
        if (o.tenantId() == null || (o.inputTokens() == 0 && o.outputTokens() == 0 && o.cachedInputTokens() == 0)) {
            return;
        }
        LocalDate month = YearMonth.from(clock.instant().atZone(ZoneOffset.UTC)).atDay(1);
        repository.addTokens(o.tenantId(), month, o.inputTokens(), o.outputTokens(), o.cachedInputTokens());
    }

    /**
     * Writes a usage line with no user id on it. Outside local runs the JSON encoder copies the request's
     * {@code userId} from the logging context onto every line, and the usage lines must carry none (W-114.24,
     * the field table: "No user id"). The id is taken off for this one line and put back.
     */
    static void withoutUserId(Runnable line) {
        String userId = MDC.get(MdcLoggingContext.USER_ID_KEY);
        if (userId == null) {
            line.run();
            return;
        }
        MDC.remove(MdcLoggingContext.USER_ID_KEY);
        try {
            line.run();
        } finally {
            MDC.put(MdcLoggingContext.USER_ID_KEY, userId);
        }
    }

    private void writeLine(AiRequestOutcome o) {
        withoutUserId(() -> usage.info(
                "ai_request",
                kv("tenantId", o.tenantId()),
                kv("sessionId", o.sessionId()),
                kv("outcome", o.outcome().name()),
                kv("finishReason", o.finishReason()),
                kv("rounds", o.rounds()),
                kv("tools", o.tools()),
                kv("inputTokens", o.inputTokens()),
                kv("outputTokens", o.outputTokens()),
                kv("cachedInputTokens", o.cachedInputTokens()),
                kv("durationMs", o.durationMs()),
                kv("filterStop", o.filterStop()),
                kv("errorKind", o.errorKind()),
                kv("deployment", deployment)));
    }

    private void count(AiRequestOutcome o) {
        String outcome = o.outcome().name();
        Counter.builder(REQUESTS).tag("outcome", outcome).register(meters).increment();
        tokens("input", o.inputTokens());
        tokens("output", o.outputTokens());
        tokens("cached_input", o.cachedInputTokens());
        for (int i = 0; i < o.tools().size(); i++) {
            boolean ok = i < o.toolResults().size()
                    && Boolean.TRUE.equals(o.toolResults().get(i));
            Counter.builder(TOOL_CALLS)
                    .tag("tool", o.tools().get(i))
                    .tag("ok", String.valueOf(ok))
                    .register(meters)
                    .increment();
        }
        Timer.builder(DURATION)
                .tag("outcome", outcome)
                .register(meters)
                .record(Duration.ofMillis(Math.max(0, o.durationMs())));
        if (o.rounds() > 0) {
            DistributionSummary.builder(ROUNDS).register(meters).record(o.rounds());
        }
    }

    private void tokens(String kind, long amount) {
        Counter counter = Counter.builder(TOKENS).tag("kind", kind).register(meters);
        if (amount > 0) {
            counter.increment(amount);
        }
    }
}
