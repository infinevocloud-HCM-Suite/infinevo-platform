package com.infinevo.core.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.infinevo.shared.tenant.TenantContext;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * W-114.25 spec, Tests: {@link AiFeedbackServiceImpl} over in-memory stores, so "only the owner, only an answer" is
 * what the stored rows give back for the caller's tenant and user, not a mock's say-so.
 */
class AiFeedbackServiceImplTest {

    private final UUID tenantId = UUID.randomUUID();
    private final UUID userA = UUID.randomUUID();
    private final UUID userB = UUID.randomUUID();

    private final List<AiSession> sessionStore = new ArrayList<>();
    private final List<AiMessage> messageStore = new ArrayList<>();
    /** message id -> "RATING" or "RATING/REASON", as the one row per message the table keeps. */
    private final Map<UUID, String> ratings = new HashMap<>();

    private AiFeedbackServiceImpl service;

    @BeforeEach
    void setUp() {
        TenantContext.set(tenantId);

        AiSessionRepository sessions = mock(AiSessionRepository.class);
        when(sessions.findByIdAndTenantIdAndUserId(any(), any(), any())).thenAnswer(inv -> sessionStore.stream()
                .filter(s -> s.getId().equals(inv.getArgument(0))
                        && s.getTenantId().equals(inv.getArgument(1))
                        && s.getUserId().equals(inv.getArgument(2)))
                .findFirst());

        AiMessageRepository messages = mock(AiMessageRepository.class);
        when(messages.findByIdAndTenantId(any(), any())).thenAnswer(inv -> messageStore.stream()
                .filter(m ->
                        m.getId().equals(inv.getArgument(0)) && m.getTenantId().equals(inv.getArgument(1)))
                .findFirst());

        AiMessageFeedbackRepository feedback = mock(AiMessageFeedbackRepository.class);
        when(feedback.upsert(any(), any(), any(), any(), any())).thenAnswer(inv -> {
            String reason = inv.getArgument(4);
            ratings.put(inv.getArgument(1), reason == null ? inv.getArgument(3) : inv.getArgument(3) + "/" + reason);
            return 1;
        });
        when(feedback.deleteByTenantIdAndMessageId(any(), any()))
                .thenAnswer(inv -> ratings.remove(inv.<UUID>getArgument(1)) == null ? 0 : 1);

        service = new AiFeedbackServiceImpl(messages, sessions, feedback);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("set, change up to down with a reason, back to up, then remove: one rating per message throughout")
    void set_change_remove() {
        UUID answer = message(session(userA), AiMessageRole.ASSISTANT);
        signIn(userA);

        assertThat(service.set(answer, AiFeedbackRating.UP, null))
                .isEqualTo(new AiMessageResponse.Feedback(AiFeedbackRating.UP, null));
        assertThat(ratings).containsExactly(Map.entry(answer, "UP"));

        assertThat(service.set(answer, AiFeedbackRating.DOWN, AiFeedbackReason.WRONG_FIGURE))
                .isEqualTo(new AiMessageResponse.Feedback(AiFeedbackRating.DOWN, AiFeedbackReason.WRONG_FIGURE));
        assertThat(ratings).containsExactly(Map.entry(answer, "DOWN/WRONG_FIGURE"));

        service.set(answer, AiFeedbackRating.DOWN, null);
        assertThat(ratings).containsExactly(Map.entry(answer, "DOWN"));

        service.set(answer, AiFeedbackRating.UP, null);
        assertThat(ratings).containsExactly(Map.entry(answer, "UP"));

        service.remove(answer);
        assertThat(ratings).isEmpty();
        service.remove(answer); // no rating left: still no error
        assertThat(ratings).isEmpty();
    }

    @Test
    @DisplayName("a reason with UP is refused, and a missing rating; nothing is written")
    void reasonWithUp_refused() {
        UUID answer = message(session(userA), AiMessageRole.ASSISTANT);
        signIn(userA);

        assertThatThrownBy(() -> service.set(answer, AiFeedbackRating.UP, AiFeedbackReason.OTHER))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("reasonCode");
        assertThatThrownBy(() -> service.set(answer, null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("rating");
        assertThat(ratings).isEmpty();
    }

    @Test
    @DisplayName("a USER or TOOL message is not found, for set and for remove")
    void userOrToolMessage_notFound() {
        UUID chat = session(userA);
        UUID question = message(chat, AiMessageRole.USER);
        UUID toolRow = message(chat, AiMessageRole.TOOL);
        signIn(userA);

        assertThatThrownBy(() -> service.set(question, AiFeedbackRating.UP, null))
                .isInstanceOf(AiMessageNotFoundException.class);
        assertThatThrownBy(() -> service.set(toolRow, AiFeedbackRating.DOWN, null))
                .isInstanceOf(AiMessageNotFoundException.class);
        assertThatThrownBy(() -> service.remove(question)).isInstanceOf(AiMessageNotFoundException.class);
        assertThat(ratings).isEmpty();
    }

    @Test
    @DisplayName("another user's answer in the same tenant is not found: not rated, and the owner's rating stays")
    void anotherUsersMessage_notFound() {
        UUID answer = message(session(userA), AiMessageRole.ASSISTANT);
        signIn(userA);
        service.set(answer, AiFeedbackRating.UP, null);

        signIn(userB);
        assertThatThrownBy(() -> service.set(answer, AiFeedbackRating.DOWN, AiFeedbackReason.OTHER))
                .isInstanceOf(AiMessageNotFoundException.class);
        assertThatThrownBy(() -> service.remove(answer)).isInstanceOf(AiMessageNotFoundException.class);
        assertThat(ratings).containsExactly(Map.entry(answer, "UP"));
    }

    @Test
    @DisplayName("an unknown id, and an answer stored under another tenant, are not found")
    void unknownOrOtherTenant_notFound() {
        signIn(userA);
        assertThatThrownBy(() -> service.set(UUID.randomUUID(), AiFeedbackRating.UP, null))
                .isInstanceOf(AiMessageNotFoundException.class);

        UUID answer = message(session(userA), AiMessageRole.ASSISTANT);
        TenantContext.set(UUID.randomUUID());
        assertThatThrownBy(() -> service.set(answer, AiFeedbackRating.UP, null))
                .isInstanceOf(AiMessageNotFoundException.class);
        assertThat(ratings).isEmpty();
    }

    // ---- helpers ----

    private UUID session(UUID userId) {
        AiSession s = new AiSession(tenantId, userId, null, null);
        ReflectionTestUtils.setField(s, "id", UUID.randomUUID());
        sessionStore.add(s);
        return s.getId();
    }

    private UUID message(UUID sessionId, AiMessageRole role) {
        AiMessage m = new AiMessage(tenantId, sessionId, role, "text");
        ReflectionTestUtils.setField(m, "id", UUID.randomUUID());
        messageStore.add(m);
        return m.getId();
    }

    private static void signIn(UUID userId) {
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken(userId.toString(), "n/a", List.of()));
    }
}
