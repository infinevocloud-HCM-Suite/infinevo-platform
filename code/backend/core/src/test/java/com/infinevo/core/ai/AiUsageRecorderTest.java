package com.infinevo.core.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** W-114.24 spec, Tests: {@link AiUsageRecorder} - the month's tokens, the metrics, and never a failure upward. */
class AiUsageRecorderTest {

    private final UUID tenantId = UUID.randomUUID();
    private final UUID sessionId = UUID.randomUUID();
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-30T23:59:00Z"), ZoneOffset.UTC);

    private AiUsageRepository repository;
    private SimpleMeterRegistry meters;
    private AiUsageRecorder recorder;

    @BeforeEach
    void setUp() {
        repository = mock(AiUsageRepository.class);
        meters = new SimpleMeterRegistry();
        recorder = new AiUsageRecorder(repository, meters, "gpt-4.1-mini", clock);
    }

    @Test
    @DisplayName("the tokens go to the month's row, the month in UTC")
    void tokensAdded() {
        recorder.record(outcome(AiRequestOutcome.Outcome.ANSWERED, 1200, 150, 100));

        verify(repository).addTokens(tenantId, LocalDate.of(2026, 11, 1), 1200, 150, 100);
    }

    @Test
    @DisplayName("a request with no tokens writes nothing to the table")
    void zeroTokensNoWrite() {
        recorder.record(outcome(AiRequestOutcome.Outcome.CAP_REACHED, 0, 0, 0));

        verify(repository, never())
                .addTokens(eq(tenantId), eq(LocalDate.of(2026, 11, 1)), anyLong(), anyLong(), anyLong());
    }

    @Test
    @DisplayName("the metrics: requests by outcome, tokens by kind, tool calls by tool and ok, the timer and rounds")
    void metricsCounted() {
        recorder.record(new AiRequestOutcome(
                tenantId,
                sessionId,
                AiRequestOutcome.Outcome.ANSWERED,
                "stop",
                2,
                List.of("core.my_leave_balances", "(not offered)"),
                List.of(true, false),
                1200,
                150,
                100,
                850,
                "none",
                null));
        recorder.record(outcome(AiRequestOutcome.Outcome.MODEL_ERROR, 300, 0, 0));

        assertThat(meters.get(AiUsageRecorder.REQUESTS)
                        .tag("outcome", "ANSWERED")
                        .counter()
                        .count())
                .isEqualTo(1.0);
        assertThat(meters.get(AiUsageRecorder.REQUESTS)
                        .tag("outcome", "MODEL_ERROR")
                        .counter()
                        .count())
                .isEqualTo(1.0);
        assertThat(meters.get(AiUsageRecorder.TOKENS)
                        .tag("kind", "input")
                        .counter()
                        .count())
                .isEqualTo(1500.0);
        assertThat(meters.get(AiUsageRecorder.TOKENS)
                        .tag("kind", "output")
                        .counter()
                        .count())
                .isEqualTo(150.0);
        assertThat(meters.get(AiUsageRecorder.TOKENS)
                        .tag("kind", "cached_input")
                        .counter()
                        .count())
                .isEqualTo(100.0);
        assertThat(meters.get(AiUsageRecorder.TOOL_CALLS)
                        .tag("tool", "core.my_leave_balances")
                        .tag("ok", "true")
                        .counter()
                        .count())
                .isEqualTo(1.0);
        assertThat(meters.get(AiUsageRecorder.TOOL_CALLS)
                        .tag("tool", "(not offered)")
                        .tag("ok", "false")
                        .counter()
                        .count())
                .isEqualTo(1.0);
        assertThat(meters.get(AiUsageRecorder.DURATION)
                        .tag("outcome", "ANSWERED")
                        .timer()
                        .count())
                .isEqualTo(1);
        assertThat(meters.get(AiUsageRecorder.ROUNDS).summary().totalAmount()).isEqualTo(3.0);
    }

    @Test
    @DisplayName("a database failure while adding tokens does not reach the caller, and the metrics still count")
    void repositoryFailureSwallowed() {
        when(repository.addTokens(tenantId, LocalDate.of(2026, 11, 1), 10, 1, 0))
                .thenThrow(new IllegalStateException("connection lost"));

        assertThatCode(() -> recorder.record(outcome(AiRequestOutcome.Outcome.ANSWERED, 10, 1, 0)))
                .doesNotThrowAnyException();
        assertThat(meters.get(AiUsageRecorder.REQUESTS)
                        .tag("outcome", "ANSWERED")
                        .counter()
                        .count())
                .isEqualTo(1.0);
    }

    @Test
    @DisplayName("nothing to record is not an error")
    void nullOutcome() {
        assertThatCode(() -> recorder.record(null)).doesNotThrowAnyException();
    }

    private AiRequestOutcome outcome(AiRequestOutcome.Outcome kind, long input, long output, long cached) {
        return new AiRequestOutcome(
                tenantId, sessionId, kind, null, 1, List.of(), List.of(), input, output, cached, 10, "none", null);
    }
}
