package com.infinevo.core.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.infinevo.core.authz.AuthzTestSchema;
import com.infinevo.core.guard.PermissionGuardTestApp;
import com.infinevo.shared.tenant.TenantContext;
import com.infinevo.shared.test.AbstractIntegrationTest;
import com.infinevo.shared.test.PostgresTestContainerInitializer;
import com.infinevo.shared.test.RedisTestContainerInitializer;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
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

/**
 * W-114.24 spec, Tests: two chat messages with scripted token counts add up on the month's {@code core.ai_usage} row
 * (V231), through the shipped filter chain and PostgreSQL with row-level security; tenant B's row is untouched;
 * {@code core.get_tenant_overview} returns the three totals; a customer tenant cannot read or add to another's totals.
 */
@SpringBootTest(classes = PermissionGuardTestApp.class)
@AutoConfigureMockMvc
@ContextConfiguration(
        initializers = {
            PostgresTestContainerInitializer.class,
            AuthzTestSchema.Initializer.class,
            RedisTestContainerInitializer.class
        })
class AiUsageTokensIT extends AbstractIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private AiModelClient modelClient;

    @Autowired
    private AiUsageRepository repository;

    private StubAiModelClient stub;
    private UUID tenantA;
    private UUID tenantB;
    private UUID subA;
    private UUID subB;
    private UUID sessionA;
    private UUID sessionB;

    @BeforeEach
    void setUp() throws SQLException {
        stub = (StubAiModelClient) modelClient;
        stub.reset();
        tenantA = AuthzTestSchema.insertTenant("AiTokens A " + UUID.randomUUID());
        tenantB = AuthzTestSchema.insertTenant("AiTokens B " + UUID.randomUUID());
        subscription(tenantA);
        subscription(tenantB);
        subA = member(tenantA);
        subB = member(tenantB);
        sessionA = AiChatRows.session(tenantA, subA);
        sessionB = AiChatRows.session(tenantB, subB);
    }

    @Test
    @DisplayName(
            "1,200 in / 150 out, then 800 in / 50 out with 512 cached: the row holds 2,000 / 200 / 512 and 2 requests")
    void twoRequestsAddUp() throws Exception {
        stub.script(new AiModelResponse(AiModelResponse.Kind.TEXT, "One.", List.of(), 1200, 150, 0, "stop"));
        ask(tenantA, subA, sessionA, "First");
        stub.script(new AiModelResponse(AiModelResponse.Kind.TEXT, "Two.", List.of(), 800, 50, 512, "stop"));
        ask(tenantA, subA, sessionA, "Second");

        assertThat(row(tenantA)).containsExactly(2L, 2000L, 200L, 512L);
    }

    @Test
    @DisplayName("tenant A's tokens leave tenant B's row untouched; each tenant's own message counts on its own row")
    void tenantBUntouched() throws Exception {
        stub.script(new AiModelResponse(AiModelResponse.Kind.TEXT, "A.", List.of(), 1000, 100, 0, "stop"));
        ask(tenantA, subA, sessionA, "Mine");
        stub.script(new AiModelResponse(AiModelResponse.Kind.TEXT, "B.", List.of(), 7, 3, 0, "stop"));
        ask(tenantB, subB, sessionB, "Theirs");

        assertThat(row(tenantA)).containsExactly(1L, 1000L, 100L, 0L);
        assertThat(row(tenantB)).containsExactly(1L, 7L, 3L, 0L);
    }

    @Test
    @DisplayName("core.get_tenant_overview and core.list_tenants return this month's three totals")
    void overviewReturnsTotals() throws Exception {
        stub.script(new AiModelResponse(AiModelResponse.Kind.TEXT, "A.", List.of(), 1234, 56, 78, "stop"));
        ask(tenantA, subA, sessionA, "Mine");

        try (Connection conn = AuthzTestSchema.appConnection();
                PreparedStatement ps = conn.prepareStatement("SELECT ai_usage_this_month, ai_input_tokens_this_month,"
                        + " ai_output_tokens_this_month, ai_cached_input_tokens_this_month"
                        + " FROM core.get_tenant_overview(?)")) {
            ps.setObject(1, tenantA);
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt(1)).isEqualTo(1);
                assertThat(rs.getLong(2)).isEqualTo(1234);
                assertThat(rs.getLong(3)).isEqualTo(56);
                assertThat(rs.getLong(4)).isEqualTo(78);
            }
        }
        try (Connection conn = AuthzTestSchema.appConnection();
                PreparedStatement ps = conn.prepareStatement(
                        "SELECT ai_input_tokens_this_month" + " FROM core.list_tenants() WHERE tenant_id = ?")) {
            ps.setObject(1, tenantB);
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getLong(1)).as("no row this month reads as 0").isZero();
            }
        }
    }

    @Test
    @DisplayName("bound to tenant B, app_user neither reads tenant A's totals nor adds to them")
    void customerCannotReadOrAddToAnother() throws Exception {
        stub.script(new AiModelResponse(AiModelResponse.Kind.TEXT, "A.", List.of(), 500, 50, 0, "stop"));
        ask(tenantA, subA, sessionA, "Mine");

        try (Connection conn = AuthzTestSchema.appConnection()) {
            conn.setAutoCommit(false);
            try (PreparedStatement bind =
                    conn.prepareStatement("SELECT set_config('app.current_tenant_id', ?, true)")) {
                bind.setString(1, tenantB.toString());
                bind.execute();
            }
            try (PreparedStatement ps =
                    conn.prepareStatement("SELECT count(*) FROM core.ai_usage WHERE tenant_id = ?")) {
                ps.setObject(1, tenantA);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    assertThat(rs.getLong(1)).isZero();
                }
            }
            conn.rollback();
        }

        TenantContext.set(tenantB);
        try {
            assertThat(repository.addTokens(tenantA, month(), 999, 999, 0)).isZero();
        } finally {
            TenantContext.clear();
        }
        assertThat(row(tenantA)).containsExactly(1L, 500L, 50L, 0L);
    }

    // ---- helpers ----

    private void ask(UUID tenantId, UUID sub, UUID session, String content) throws Exception {
        mvc.perform(post("/api/v1/ai/sessions/{id}/messages", session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("content", content)))
                        .with(jwt().jwt(token ->
                                token.subject(sub.toString()).claim("tenant_id", tenantId.toString()))))
                .andExpect(status().isOk());
    }

    private static LocalDate month() {
        return YearMonth.now(ZoneOffset.UTC).atDay(1);
    }

    /** This month's request count and the three token totals, read as the schema owner. */
    private static List<Long> row(UUID tenantId) throws SQLException {
        try (Connection conn = AuthzTestSchema.migrationConnection();
                PreparedStatement ps =
                        conn.prepareStatement("SELECT request_count, input_tokens, output_tokens, cached_input_tokens"
                                + " FROM core.ai_usage WHERE tenant_id = ? AND usage_month = ?")) {
            ps.setObject(1, tenantId);
            ps.setObject(2, month());
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).as("a usage row for %s", tenantId).isTrue();
                return List.of(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4));
            }
        }
    }

    private static UUID member(UUID tenantId) throws SQLException {
        UUID role = AuthzTestSchema.insertRole(
                tenantId, "ai-tok-" + UUID.randomUUID().toString().substring(0, 8), "AI user", "core.ai.use");
        UUID sub = UUID.randomUUID();
        UUID account = AuthzTestSchema.insertMember(tenantId, sub, "aitok-" + sub + "@aitok.test");
        AuthzTestSchema.grant(tenantId, account, role);
        return sub;
    }

    private static void subscription(UUID tenantId) throws SQLException {
        try (Connection conn = AuthzTestSchema.migrationConnection();
                PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO core.subscription (id, tenant_id, status, started_on, ai_enabled,"
                                + " ai_monthly_request_cap) VALUES (?, ?, 'ACTIVE', CURRENT_DATE, true, 100)")) {
            ps.setObject(1, UUID.randomUUID());
            ps.setObject(2, tenantId);
            ps.executeUpdate();
        }
    }
}
