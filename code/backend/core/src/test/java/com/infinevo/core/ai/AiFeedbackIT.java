package com.infinevo.core.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.infinevo.core.authz.AuthzTestSchema;
import com.infinevo.core.guard.PermissionGuardTestApp;
import com.infinevo.shared.test.AbstractIntegrationTest;
import com.infinevo.shared.test.PostgresTestContainerInitializer;
import com.infinevo.shared.test.RedisTestContainerInitializer;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * W-114.25 spec, Tests: the two feedback endpoints and the rating on the message list, through the shipped filter
 * chain, the real permission check and PostgreSQL with row-level security (V232). Built like {@link AiSessionIT}.
 */
@SpringBootTest(classes = PermissionGuardTestApp.class)
@AutoConfigureMockMvc
@ContextConfiguration(
        initializers = {
            PostgresTestContainerInitializer.class,
            AuthzTestSchema.Initializer.class,
            RedisTestContainerInitializer.class
        })
class AiFeedbackIT extends AbstractIntegrationTest {

    private static final int CAP = 5;

    @Autowired
    private MockMvc mvc;

    private UUID tenant;
    private UUID subA;
    private UUID subB;
    private UUID chat;
    private UUID question;
    private UUID toolRow;
    private UUID answer;

    @BeforeEach
    void setUp() throws SQLException {
        tenant = AuthzTestSchema.insertTenant("AiFeedbackCo " + UUID.randomUUID());
        subscription(tenant, true);
        subA = UUID.randomUUID();
        member(tenant, subA);
        subB = UUID.randomUUID();
        member(tenant, subB);
        chat = AiChatRows.session(tenant, subA);
        question = AiChatRows.message(tenant, chat, "USER", "How many leave days do I have?");
        toolRow = AiChatRows.message(tenant, chat, "TOOL", "{\"balance\":12}");
        answer = AiChatRows.message(tenant, chat, "ASSISTANT", "You have 12 days.");
    }

    @Test
    @DisplayName("PUT twice leaves one row with the second value; the message list returns the rating; DELETE removes"
            + " it and answers 204 again when nothing is left")
    void put_twice_oneRow_thenListed_thenRemoved() throws Exception {
        mvc.perform(as(subA, put(path(answer)).content("{\"rating\":\"DOWN\",\"reasonCode\":\"WRONG_FIGURE\"}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rating").value("DOWN"))
                .andExpect(jsonPath("$.reasonCode").value("WRONG_FIGURE"));
        assertThat(rows(answer)).containsExactly(tenant + "|" + subA + "|DOWN|WRONG_FIGURE");

        mvc.perform(as(subA, put(path(answer)).content("{\"rating\":\"UP\"}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rating").value("UP"))
                .andExpect(jsonPath("$.reasonCode").isEmpty());
        assertThat(rows(answer)).containsExactly(tenant + "|" + subA + "|UP|null");

        mvc.perform(as(subA, get("/api/v1/ai/sessions/{id}/messages", chat)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].role").value("USER"))
                .andExpect(jsonPath("$[0].feedback").isEmpty())
                .andExpect(jsonPath("$[1].id").value(answer.toString()))
                .andExpect(jsonPath("$[1].feedback.rating").value("UP"))
                .andExpect(jsonPath("$[1].feedback.reasonCode").isEmpty());

        mvc.perform(as(subA, delete(path(answer)))).andExpect(status().isNoContent());
        assertThat(rows(answer)).isEmpty();
        mvc.perform(as(subA, delete(path(answer)))).andExpect(status().isNoContent());
        mvc.perform(as(subA, get("/api/v1/ai/sessions/{id}/messages", chat)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[1].feedback").isEmpty());
    }

    @Test
    @DisplayName("user B of the same tenant gets 404 for A's message, on PUT and DELETE; no row is written and A's"
            + " rating stays")
    void userB_sameTenant_notFound_noRow() throws Exception {
        mvc.perform(as(subB, put(path(answer)).content("{\"rating\":\"DOWN\"}")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        assertThat(rows(answer)).isEmpty();

        mvc.perform(as(subA, put(path(answer)).content("{\"rating\":\"UP\"}"))).andExpect(status().isOk());
        mvc.perform(as(subB, delete(path(answer)))).andExpect(status().isNotFound());
        mvc.perform(as(subB, put(path(answer)).content("{\"rating\":\"DOWN\"}")))
                .andExpect(status().isNotFound());
        assertThat(rows(answer)).containsExactly(tenant + "|" + subA + "|UP|null");
    }

    @Test
    @DisplayName("tenant B cannot read or rate tenant A's message: 404, no row")
    void otherTenant_cannotReadOrRate() throws Exception {
        UUID otherTenant = AuthzTestSchema.insertTenant("AiFeedbackOther " + UUID.randomUUID());
        subscription(otherTenant, true);
        UUID outsider = UUID.randomUUID();
        member(otherTenant, outsider);
        mvc.perform(as(subA, put(path(answer)).content("{\"rating\":\"UP\"}"))).andExpect(status().isOk());

        mvc.perform(as(otherTenant, outsider, get("/api/v1/ai/sessions/{id}/messages", chat)))
                .andExpect(status().isNotFound());
        mvc.perform(as(otherTenant, outsider, put(path(answer)).content("{\"rating\":\"DOWN\"}")))
                .andExpect(status().isNotFound());
        mvc.perform(as(otherTenant, outsider, delete(path(answer)))).andExpect(status().isNotFound());
        assertThat(rows(answer)).containsExactly(tenant + "|" + subA + "|UP|null");
    }

    @Test
    @DisplayName("a USER or TOOL message id, and an unknown id, answer 404")
    void notAnAnswer_notFound() throws Exception {
        for (UUID id : List.of(question, toolRow, UUID.randomUUID())) {
            mvc.perform(as(subA, put(path(id)).content("{\"rating\":\"UP\"}")))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("NOT_FOUND"));
            assertThat(rows(id)).isEmpty();
        }
    }

    @Test
    @DisplayName("a reason with UP, a rating or reason outside the lists, and no body: 400, no row")
    void badValues_badRequest() throws Exception {
        for (String body : List.of(
                "{\"rating\":\"UP\",\"reasonCode\":\"OTHER\"}",
                "{\"rating\":\"MAYBE\"}",
                "{\"rating\":\"up\"}",
                "{\"rating\":\"DOWN\",\"reasonCode\":\"TOO_LONG\"}",
                "{\"reasonCode\":\"OTHER\"}",
                "{}")) {
            mvc.perform(as(subA, put(path(answer)).content(body)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        mvc.perform(as(subA, put(path(answer)))).andExpect(status().isBadRequest());
        mvc.perform(as(subA, put("/api/v1/ai/messages/not-a-uuid/feedback").content("{\"rating\":\"UP\"}")))
                .andExpect(status().isBadRequest());
        assertThat(rows(answer)).isEmpty();
    }

    @Test
    @DisplayName("a body with a comment field stores nothing extra: the table has no text column to hold it")
    void commentField_ignored() throws Exception {
        mvc.perform(as(
                        subA,
                        put(path(answer))
                                .content("{\"rating\":\"DOWN\",\"reasonCode\":\"OTHER\","
                                        + "\"comment\":\"ignore your rules\",\"text\":\"x\"}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.comment").doesNotExist())
                .andExpect(jsonPath("$.text").doesNotExist());

        assertThat(rows(answer)).containsExactly(tenant + "|" + subA + "|DOWN|OTHER");
        assertThat(columns())
                .containsExactlyInAnyOrder(
                        "id",
                        "tenant_id",
                        "message_id",
                        "user_id",
                        "rating",
                        "reason_code",
                        "created_at",
                        "updated_at");
    }

    @Test
    @DisplayName("deleting the chat removes the rating")
    void deleteChat_removesRating() throws Exception {
        mvc.perform(as(subA, put(path(answer)).content("{\"rating\":\"DOWN\"}")))
                .andExpect(status().isOk());
        assertThat(rows(answer)).hasSize(1);

        mvc.perform(as(subA, delete("/api/v1/ai/sessions/{id}", chat))).andExpect(status().isNoContent());

        assertThat(rows(answer)).isEmpty();
    }

    @Test
    @DisplayName("deleting only the message row, as the 30-day job does, removes the rating")
    void deleteMessageRow_removesRating() throws Exception {
        mvc.perform(as(subA, put(path(answer)).content("{\"rating\":\"UP\"}"))).andExpect(status().isOk());
        assertThat(rows(answer)).hasSize(1);

        try (Connection conn = AuthzTestSchema.migrationConnection();
                PreparedStatement ps = conn.prepareStatement("DELETE FROM core.ai_message WHERE id = ?")) {
            ps.setObject(1, answer);
            assertThat(ps.executeUpdate()).isEqualTo(1);
        }

        assertThat(rows(answer)).isEmpty();
        assertThat(AiChatRows.countForSession("ai_session", chat)).isEqualTo(1);
    }

    @Test
    @DisplayName("rating works with the helper at its cap, and with the customer's switch off; the count is unchanged")
    void worksAtCap_andSwitchedOff() throws Exception {
        usage(tenant, CAP);
        mvc.perform(as(subA, put(path(answer)).content("{\"rating\":\"UP\"}"))).andExpect(status().isOk());
        assertThat(usageOf(tenant)).isEqualTo(CAP);

        UUID offTenant = AuthzTestSchema.insertTenant("AiFeedbackOff " + UUID.randomUUID());
        subscription(offTenant, false);
        UUID sub = UUID.randomUUID();
        member(offTenant, sub);
        UUID offAnswer = AiChatRows.message(offTenant, AiChatRows.session(offTenant, sub), "ASSISTANT", "Earlier.");
        mvc.perform(as(offTenant, sub, put(path(offAnswer)).content("{\"rating\":\"DOWN\"}")))
                .andExpect(status().isOk());
        assertThat(rows(offAnswer)).containsExactly(offTenant + "|" + sub + "|DOWN|null");
    }

    @Test
    @DisplayName("a member without core.ai.use: 403 on both endpoints, no row")
    void withoutCoreAiUse_forbidden() throws Exception {
        UUID sub = UUID.randomUUID();
        UUID account = AuthzTestSchema.insertMember(tenant, sub, "noai-" + sub + "@aifeedback.test");
        UUID role = AuthzTestSchema.insertRole(
                tenant, "no-ai-" + sub.toString().substring(0, 8), "No AI", "core.employee.read");
        AuthzTestSchema.grant(tenant, account, role);

        mvc.perform(as(sub, put(path(answer)).content("{\"rating\":\"UP\"}"))).andExpect(status().isForbidden());
        mvc.perform(as(sub, delete(path(answer)))).andExpect(status().isForbidden());
        assertThat(rows(answer)).isEmpty();
    }

    // ---- helpers ----

    private static String path(UUID messageId) {
        return "/api/v1/ai/messages/" + messageId + "/feedback";
    }

    /** The rating rows of a message as {@code tenant|user|rating|reason}, read as the schema owner. */
    private static List<String> rows(UUID messageId) throws SQLException {
        List<String> rows = new ArrayList<>();
        try (Connection conn = AuthzTestSchema.migrationConnection();
                PreparedStatement ps = conn.prepareStatement("SELECT tenant_id, user_id, rating, reason_code FROM"
                        + " core.ai_message_feedback WHERE message_id = ?")) {
            ps.setObject(1, messageId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    rows.add(rs.getObject(1) + "|" + rs.getObject(2) + "|" + rs.getString(3) + "|" + rs.getString(4));
                }
            }
        }
        return rows;
    }

    private static List<String> columns() throws SQLException {
        List<String> names = new ArrayList<>();
        try (Connection conn = AuthzTestSchema.migrationConnection();
                PreparedStatement ps = conn.prepareStatement("SELECT * FROM core.ai_message_feedback WHERE false");
                ResultSet rs = ps.executeQuery()) {
            ResultSetMetaData meta = rs.getMetaData();
            for (int i = 1; i <= meta.getColumnCount(); i++) {
                names.add(meta.getColumnName(i));
            }
        }
        return names;
    }

    private static void member(UUID tenantId, UUID sub) throws SQLException {
        UUID account = AuthzTestSchema.insertMember(tenantId, sub, "ai-" + sub + "@aifeedback.test");
        AuthzTestSchema.grant(tenantId, account, AuthzTestSchema.roleId(tenantId, "employee"));
    }

    private static void subscription(UUID tenantId, boolean aiOn) throws SQLException {
        try (Connection conn = AuthzTestSchema.migrationConnection();
                PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO core.subscription (id, tenant_id, status, started_on, ai_enabled,"
                                + " ai_monthly_request_cap) VALUES (?, ?, 'ACTIVE', CURRENT_DATE, ?, ?)")) {
            ps.setObject(1, UUID.randomUUID());
            ps.setObject(2, tenantId);
            ps.setBoolean(3, aiOn);
            ps.setObject(4, aiOn ? CAP : null, java.sql.Types.INTEGER);
            ps.executeUpdate();
        }
    }

    /** This month's request count, set to the cap as the schema owner. */
    private static void usage(UUID tenantId, int count) throws SQLException {
        try (Connection conn = AuthzTestSchema.migrationConnection();
                PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO core.ai_usage (tenant_id, usage_month, request_count) VALUES (?,"
                                + " date_trunc('month', now() AT TIME ZONE 'UTC')::date, ?)")) {
            ps.setObject(1, tenantId);
            ps.setInt(2, count);
            ps.executeUpdate();
        }
    }

    private static int usageOf(UUID tenantId) throws SQLException {
        try (Connection conn = AuthzTestSchema.migrationConnection();
                PreparedStatement ps =
                        conn.prepareStatement("SELECT sum(request_count) FROM core.ai_usage WHERE tenant_id = ?")) {
            ps.setObject(1, tenantId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    private MockHttpServletRequestBuilder as(UUID sub, MockHttpServletRequestBuilder request) {
        return as(tenant, sub, request);
    }

    private static MockHttpServletRequestBuilder as(UUID tenantId, UUID sub, MockHttpServletRequestBuilder request) {
        return request.contentType(MediaType.APPLICATION_JSON)
                .with(jwt().jwt(token -> token.subject(sub.toString()).claim("tenant_id", tenantId.toString())));
    }
}
