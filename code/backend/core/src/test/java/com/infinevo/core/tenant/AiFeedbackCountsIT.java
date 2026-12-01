package com.infinevo.core.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.infinevo.core.authz.AuthzTestSchema;
import com.infinevo.core.guard.PermissionGuardTestApp;
import com.infinevo.shared.test.AbstractIntegrationTest;
import com.infinevo.shared.test.PostgresTestContainerInitializer;
import com.infinevo.shared.test.RedisTestContainerInitializer;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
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
 * W-114.25 spec, Tests: {@code GET /api/v1/tenants/{id}/ai-feedback} - the counts match the rows, only the platform
 * tenant may call it, and the answer holds numbers only. Built like {@link TenantListIT}.
 */
@SpringBootTest(classes = PermissionGuardTestApp.class)
@AutoConfigureMockMvc
@ContextConfiguration(
        initializers = {
            PostgresTestContainerInitializer.class,
            AuthzTestSchema.Initializer.class,
            RedisTestContainerInitializer.class
        })
class AiFeedbackCountsIT extends AbstractIntegrationTest {

    private static final UUID PLATFORM_TENANT = UUID.fromString("00000000-0000-0000-0000-000000000001");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper json;

    private UUID staffSub;
    private UUID acme;
    private UUID other;

    @BeforeEach
    void setUp() throws SQLException {
        staffSub = UUID.randomUUID();
        UUID staffAccount =
                AuthzTestSchema.insertMember(PLATFORM_TENANT, staffSub, "staff-" + staffSub + "@infinevo.test");
        AuthzTestSchema.grant(PLATFORM_TENANT, staffAccount, AuthzTestSchema.roleId(PLATFORM_TENANT, "platform-admin"));
        acme = AuthzTestSchema.insertTenant("Feedback Acme " + UUID.randomUUID());
        other = AuthzTestSchema.insertTenant("Feedback Other " + UUID.randomUUID());
    }

    @Test
    @DisplayName("the counts match the rows of that customer only, split by reason; the answer holds numbers only")
    void counts_matchRows_numbersOnly() throws Exception {
        UUID user = UUID.randomUUID();
        rate(acme, user, "UP", null);
        rate(acme, user, "UP", null);
        rate(acme, user, "UP", null);
        rate(acme, user, "DOWN", "WRONG_FIGURE");
        rate(acme, user, "DOWN", "WRONG_FIGURE");
        rate(acme, user, "DOWN", "DID_NOT_ANSWER");
        rate(acme, user, "DOWN", null);
        rate(other, UUID.randomUUID(), "UP", null);
        rate(other, UUID.randomUUID(), "DOWN", "OTHER");

        String body = mvc.perform(as(PLATFORM_TENANT, staffSub, get("/api/v1/tenants/{id}/ai-feedback", acme)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.up").value(3))
                .andExpect(jsonPath("$.down").value(4))
                .andExpect(jsonPath("$.downByReason.WRONG_FIGURE").value(2))
                .andExpect(jsonPath("$.downByReason.DID_NOT_ANSWER").value(1))
                .andExpect(jsonPath("$.downByReason.OTHER").value(0))
                .andExpect(jsonPath("$.downByReason.NONE").value(1))
                .andReturn()
                .getResponse()
                .getContentAsString();

        JsonNode root = json.readTree(body);
        assertThat(fieldNames(root)).containsExactlyInAnyOrder("up", "down", "downByReason");
        assertThat(fieldNames(root.path("downByReason")))
                .containsExactlyInAnyOrder("WRONG_FIGURE", "DID_NOT_ANSWER", "OTHER", "NONE");
        assertThat(root.path("up").isIntegralNumber()).isTrue();
        assertThat(root.path("down").isIntegralNumber()).isTrue();
        root.path("downByReason").forEach(n -> assertThat(n.isIntegralNumber()).isTrue());
        assertThat(body).doesNotContain(user.toString()).doesNotContain("An answer");
    }

    @Test
    @DisplayName("a customer nobody rated: all zeros; an unknown tenant: 404")
    void noRatings_zeros_unknownTenant_notFound() throws Exception {
        mvc.perform(as(PLATFORM_TENANT, staffSub, get("/api/v1/tenants/{id}/ai-feedback", acme)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.up").value(0))
                .andExpect(jsonPath("$.down").value(0))
                .andExpect(jsonPath("$.downByReason.NONE").value(0));

        mvc.perform(as(PLATFORM_TENANT, staffSub, get("/api/v1/tenants/{id}/ai-feedback", UUID.randomUUID())))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TENANT_NOT_FOUND"));
    }

    @Test
    @DisplayName("a customer tenant calling the endpoint gets 403: its admin, and a user given core.tenant.provision")
    void customerTenant_forbidden() throws Exception {
        UUID adminSub = UUID.randomUUID();
        UUID adminAccount = AuthzTestSchema.insertMember(acme, adminSub, "admin-" + adminSub + "@acme.test");
        AuthzTestSchema.grant(acme, adminAccount, AuthzTestSchema.roleId(acme, "tenant-admin"));
        UUID provisionerSub = UUID.randomUUID();
        UUID provisionerAccount =
                AuthzTestSchema.insertMember(acme, provisionerSub, "prov-" + provisionerSub + "@acme.test");
        UUID provisionerRole =
                AuthzTestSchema.insertRole(acme, "custom-provisioner", "Provisioner", "core.tenant.provision");
        AuthzTestSchema.grant(acme, provisionerAccount, provisionerRole);
        rate(acme, adminSub, "DOWN", "OTHER");

        for (UUID target : List.of(acme, other)) {
            mvc.perform(as(acme, adminSub, get("/api/v1/tenants/{id}/ai-feedback", target)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.up").doesNotExist());
            mvc.perform(as(acme, provisionerSub, get("/api/v1/tenants/{id}/ai-feedback", target)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.up").doesNotExist());
        }
    }

    @Test
    @DisplayName("app_user may run the counts function; nobody else was granted it")
    void function_grantedToAppUserOnly() throws SQLException {
        try (Connection conn = AuthzTestSchema.migrationConnection();
                PreparedStatement ps = conn.prepareStatement(
                        "SELECT has_function_privilege('app_user', 'core.ai_feedback_counts(uuid)', 'EXECUTE'),"
                                + " has_function_privilege('public', 'core.ai_feedback_counts(uuid)', 'EXECUTE')");
                ResultSet rs = ps.executeQuery()) {
            rs.next();
            assertThat(rs.getBoolean(1)).isTrue();
            assertThat(rs.getBoolean(2)).isFalse();
        }
    }

    // ---- helpers ----

    /** One chat with one rated answer, written as the schema owner. */
    private static void rate(UUID tenantId, UUID userId, String rating, String reason) throws SQLException {
        try (Connection conn = AuthzTestSchema.migrationConnection()) {
            UUID session = insert(
                    conn,
                    "INSERT INTO core.ai_session (tenant_id, user_id) VALUES (?, ?) RETURNING id",
                    tenantId,
                    userId);
            UUID message = insert(
                    conn,
                    "INSERT INTO core.ai_message (tenant_id, session_id, role, content) VALUES (?, ?, 'ASSISTANT',"
                            + " 'An answer') RETURNING id",
                    tenantId,
                    session);
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO core.ai_message_feedback (tenant_id, message_id, user_id, rating, reason_code)"
                            + " VALUES (?, ?, ?, ?, ?)")) {
                ps.setObject(1, tenantId);
                ps.setObject(2, message);
                ps.setObject(3, userId);
                ps.setString(4, rating);
                ps.setString(5, reason);
                ps.executeUpdate();
            }
        }
    }

    private static UUID insert(Connection conn, String sql, Object... values) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) {
                ps.setObject(i + 1, values[i]);
            }
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getObject(1, UUID.class);
            }
        }
    }

    private static List<String> fieldNames(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private static MockHttpServletRequestBuilder as(UUID tenantId, UUID sub, MockHttpServletRequestBuilder request) {
        return request.contentType(MediaType.APPLICATION_JSON)
                .with(jwt().jwt(token -> token.subject(sub.toString()).claim("tenant_id", tenantId.toString())));
    }
}
