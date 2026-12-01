package com.infinevo.core.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.core.tenant.TenantClock;
import com.infinevo.shared.authz.PermissionService;
import com.infinevo.shared.entitlement.EntitlementService;
import com.infinevo.shared.entitlement.PlatformModule;
import com.infinevo.shared.tenant.TenantContext;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionOperations;

/**
 * W-114.24 spec, Tests: the {@code ai_request} line holds every field of the table, and a request whose question,
 * tool result and answer each hold a marker word leaves that word in no log line at any level.
 */
class AiUsageLogLineTest {

    private static final String IN_QUESTION = "QMARKER7731";
    private static final String IN_TOOL = "TMARKER4419";
    private static final String IN_ANSWER = "AMARKER9902";

    private final UUID tenantId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final List<AiMessage> stored = new ArrayList<>();

    private ListAppender<ILoggingEvent> appender;
    private Logger root;
    private Level rootLevel;
    private StubAiModelClient model;
    private AiChatServiceImpl service;
    private AiSession session;

    @BeforeEach
    void setUp() {
        root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        rootLevel = root.getLevel();
        root.setLevel(Level.TRACE);
        appender = new ListAppender<>();
        appender.start();
        root.addAppender(appender);

        TenantContext.set(tenantId);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(userId.toString(), null, List.of()));

        session = new AiSession(tenantId, userId, null, null);
        ReflectionTestUtils.setField(session, "id", UUID.randomUUID());
        AiSessionRepository sessions = mock(AiSessionRepository.class);
        when(sessions.findByIdAndTenantIdAndUserId(session.getId(), tenantId, userId))
                .thenReturn(Optional.of(session));
        when(sessions.save(any(AiSession.class))).thenAnswer(inv -> inv.getArgument(0));
        AiMessageRepository messages = mock(AiMessageRepository.class);
        when(messages.save(any(AiMessage.class))).thenAnswer(inv -> {
            AiMessage m = inv.getArgument(0);
            ReflectionTestUtils.setField(m, "id", UUID.randomUUID());
            stored.add(m);
            return m;
        });
        when(messages.findByTenantIdAndSessionIdAndRoleInOrderByCreatedAtDesc(any(), any(), any(), any()))
                .thenReturn(List.of());

        AiAccessGate gate = mock(AiAccessGate.class);
        when(gate.consume()).thenReturn(1);
        EmployeeService employees = mock(EmployeeService.class);
        when(employees.currentEmployee()).thenReturn(Optional.empty());
        TenantClock tenantClock = mock(TenantClock.class);
        when(tenantClock.today()).thenReturn(LocalDate.of(2026, 11, 30));
        PermissionService permissions = mock(PermissionService.class);
        when(permissions.holds(anyString())).thenReturn(true);
        EntitlementService entitlements = mock(EntitlementService.class);
        when(entitlements.holds(any(PlatformModule.class))).thenReturn(true);
        AiToolRegistry registry = new AiToolRegistry(permissions, entitlements, List.of(() -> List.of(new NoteTool())));

        model = new StubAiModelClient().recording();
        AiUsageRecorder recorder = new AiUsageRecorder(
                mock(AiUsageRepository.class), new SimpleMeterRegistry(), "gpt-4.1-mini", Clock.systemUTC());
        service = new AiChatServiceImpl(
                sessions,
                messages,
                null,
                gate,
                mock(AiRateLimiter.class),
                registry,
                model,
                new AiMaskingFilter(),
                new AiSystemPrompt(),
                employees,
                tenantClock,
                recorder,
                TransactionOperations.withoutTransaction(),
                Clock.systemUTC());
    }

    @AfterEach
    void tearDown() {
        root.detachAppender(appender);
        root.setLevel(rootLevel);
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("one ai_request line with every field; no marker word from question, tool or answer in any line")
    void lineHasFieldsAndNoText() {
        model.script(
                new AiModelResponse(
                        AiModelResponse.Kind.TOOL_CALLS,
                        null,
                        List.of(new AiModelResponse.ToolCall("c1", "core.note", "{\"q\":\"" + IN_QUESTION + "\"}")),
                        1200,
                        20,
                        0,
                        "tool_calls"),
                new AiModelResponse(AiModelResponse.Kind.TEXT, "Here: " + IN_ANSWER, List.of(), 1300, 130, 64, "stop"));

        service.send(session.getId(), "Look up " + IN_QUESTION, null);

        // The markers did go through the chat, so their absence from the log means something.
        assertThat(stored).extracting(AiMessage::getContent).anyMatch(c -> c.contains(IN_QUESTION));
        assertThat(stored).extracting(AiMessage::getContent).anyMatch(c -> c.contains(IN_TOOL));
        assertThat(stored).extracting(AiMessage::getContent).anyMatch(c -> c.contains(IN_ANSWER));

        List<ILoggingEvent> lines = appender.list.stream()
                .filter(e -> "ai_request".equals(e.getMessage()))
                .toList();
        assertThat(lines).hasSize(1);
        ILoggingEvent line = lines.get(0);
        assertThat(line.getLoggerName()).isEqualTo(AiUsageRecorder.LOGGER);
        assertThat(line.getLevel()).isEqualTo(Level.INFO);
        Map<String, String> fields = Arrays.stream(line.getArgumentArray())
                .map(Object::toString)
                .collect(Collectors.toMap(f -> f.substring(0, f.indexOf('=')), f -> f.substring(f.indexOf('=') + 1)));
        assertThat(fields)
                .containsOnlyKeys(
                        "tenantId",
                        "sessionId",
                        "outcome",
                        "finishReason",
                        "rounds",
                        "tools",
                        "inputTokens",
                        "outputTokens",
                        "cachedInputTokens",
                        "durationMs",
                        "filterStop",
                        "errorKind",
                        "deployment");
        assertThat(fields)
                .containsEntry("outcome", "ANSWERED")
                .containsEntry("finishReason", "stop")
                .containsEntry("rounds", "2")
                .containsEntry("tools", "[core.note]")
                .containsEntry("inputTokens", "2500")
                .containsEntry("outputTokens", "150")
                .containsEntry("cachedInputTokens", "64")
                .containsEntry("filterStop", "none")
                .containsEntry("deployment", "gpt-4.1-mini")
                .containsEntry("tenantId", tenantId.toString())
                .containsEntry("sessionId", session.getId().toString());

        for (ILoggingEvent event : appender.list) {
            String everything = event.getFormattedMessage()
                    + " "
                    + Arrays.toString(event.getArgumentArray())
                    + " "
                    + (event.getThrowableProxy() == null
                            ? ""
                            : event.getThrowableProxy().getMessage());
            assertThat(everything)
                    .as("log line from %s", event.getLoggerName())
                    .doesNotContain(IN_QUESTION)
                    .doesNotContain(IN_TOOL)
                    .doesNotContain(IN_ANSWER);
        }
    }

    @Test
    @DisplayName("a failed request logs no marker either: the model error line names a status, not the question")
    void failureHasNoText() {
        model.scriptStep(request -> {
            throw new AiModelException("The model answered HTTP 500", "500");
        });

        try {
            service.send(session.getId(), "Look up " + IN_QUESTION, null);
        } catch (AiModelException expected) {
            // the request fails; only the log is checked
        }

        assertThat(appender.list).anyMatch(e -> "ai_request".equals(e.getMessage()));
        for (ILoggingEvent event : appender.list) {
            assertThat(event.getFormattedMessage() + Arrays.toString(event.getArgumentArray()))
                    .doesNotContain(IN_QUESTION);
        }
    }

    /** A tool whose result holds a marker word. */
    private static final class NoteTool implements AiTool {
        @Override
        public String name() {
            return "core.note";
        }

        @Override
        public String description() {
            return "A note";
        }

        @Override
        public JsonNode inputSchema() {
            return JsonNodeFactory.instance.objectNode().put("type", "object");
        }

        @Override
        public String requiredAction() {
            return "core.leave.read_own";
        }

        @Override
        public AiToolResult execute(AiToolContext ctx, JsonNode input) {
            return AiToolResult.success(JsonNodeFactory.instance.objectNode().put("note", IN_TOOL));
        }
    }
}
