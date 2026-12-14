package com.infinevo.core.ai.action;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.infinevo.core.ai.AiModelClient;
import com.infinevo.core.ai.AiModelResponse;
import com.infinevo.core.ai.StubAiModelClient;
import com.infinevo.core.authz.AuthzTestSchema;
import com.infinevo.core.guard.PermissionGuardTestApp;
import com.infinevo.core.invitation.KeycloakProvisioningService;
import com.infinevo.shared.authz.PermissionCache;
import com.infinevo.shared.tenant.TenantContext;
import com.infinevo.shared.test.AbstractIntegrationTest;
import com.infinevo.shared.test.PostgresTestContainerInitializer;
import com.infinevo.shared.test.RedisTestContainerInitializer;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * W-126.6 spec section 9 ({@code RoleAiActionIT}): the role tools through the chat, and Confirm through the shipped
 * endpoint, against the real {@code RoleServiceImpl} and PostgreSQL with row-level security. The model is the scripted
 * {@link StubAiModelClient}.
 */
@SpringBootTest(classes = PermissionGuardTestApp.class)
@AutoConfigureMockMvc
@ContextConfiguration(
        initializers = {
            PostgresTestContainerInitializer.class,
            AuthzTestSchema.Initializer.class,
            RedisTestContainerInitializer.class
        })
class RoleAiActionIT extends AbstractIntegrationTest {

    private static final Pattern UUID_TEXT =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private AiModelClient modelClient;

    @Autowired
    private PermissionCache permissionCache;

    @MockBean
    private KeycloakProvisioningService keycloak;

    private StubAiModelClient stub;
    private UUID tenant;
    private UUID subAdmin;
    private UUID subHr;
    private UUID subReader;
    private UUID hrRole;
    private String suffix;

    @BeforeEach
    void setUp() throws Exception {
        stub = (StubAiModelClient) modelClient;
        stub.reset();
        TenantContext.clear();
        suffix = UUID.randomUUID().toString().substring(0, 6);
        tenant = AuthzTestSchema.insertTenant("AiRolesCo " + suffix);
        execute(
                "INSERT INTO core.subscription (id, tenant_id, status, started_on, ai_enabled, ai_monthly_request_cap)"
                        + " VALUES (?, ?, 'ACTIVE', CURRENT_DATE, true, 1000)",
                UUID.randomUUID(),
                tenant);
        // W-126.3's action (V314) is not in the shared test schema; add it and grant it to this tenant's officer.
        execute("INSERT INTO reference.action (code, name, module, description) VALUES ('payroll.run.view_amounts',"
                + " 'View pay run amounts', 'payroll', 'See pay run amounts') ON CONFLICT (code) DO NOTHING");
        execute(
                "INSERT INTO core.role_action (tenant_id, role_id, action_code) VALUES (?, ?, 'payroll.run.view_amounts')"
                        + " ON CONFLICT DO NOTHING",
                tenant,
                AuthzTestSchema.roleId(tenant, "payroll-officer"));

        UUID aiRole = AuthzTestSchema.insertRole(
                tenant,
                "ai-roles-" + suffix,
                "AI roles " + suffix,
                "core.ai.use",
                "core.role.read",
                "core.role.manage");
        subAdmin = UUID.randomUUID();
        UUID admin = member(subAdmin);
        AuthzTestSchema.grant(tenant, admin, AuthzTestSchema.roleId(tenant, "tenant-admin"));
        AuthzTestSchema.grant(tenant, admin, aiRole);

        hrRole = AuthzTestSchema.insertRole(
                tenant,
                "ai-hr-" + suffix,
                "Hr desk " + suffix,
                "core.ai.use",
                "core.role.read",
                "core.role.manage",
                "core.employee.read",
                "payroll.salary.manage");
        subHr = UUID.randomUUID();
        AuthzTestSchema.grant(tenant, member(subHr), hrRole);

        UUID readerRole = AuthzTestSchema.insertRole(tenant, "ai-staff-" + suffix, "Staff " + suffix, "core.ai.use");
        subReader = UUID.randomUUID();
        AuthzTestSchema.grant(tenant, member(subReader), readerRole);
    }

    @AfterEach
    void unbind() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("list_roles: not offered without core.role.read; with it, names and holder counts, no UUID")
    void listRoles() throws Exception {
        say(subReader, AiModelResponse.toolCall("call_1", "core.list_roles", "{}"));
        assertThat(stub.requests().get(0).tools()).noneMatch(t -> t.name().equals("core.list_roles"));
        assertThat(lastText()).contains("not available").doesNotContain("Payroll officer");

        stub.reset();
        say(subAdmin, AiModelResponse.toolCall("call_1", "core.list_roles", "{}"));
        String out = lastText();
        assertThat(out)
                .contains("Payroll officer")
                .contains("View pay run amounts")
                .contains("\"holders\":1");
        assertThat(UUID_TEXT.matcher(out).find()).as(out).isFalse();
    }

    @Test
    @DisplayName("copy Payroll officer without View pay run amounts: officer's actions less that one; source unchanged")
    void copyWithoutAmounts() throws Exception {
        UUID officer = AuthzTestSchema.roleId(tenant, "payroll-officer");
        Set<String> before = AuthzTestSchema.actionsOfRole(officer);
        assertThat(before).contains("payroll.run.view_amounts");
        String name = "Junior payroll " + suffix;

        UUID intent = propose(
                subAdmin,
                "core.propose_role_create",
                Map.of("name", name, "copyFrom", "Payroll officer", "remove", List.of("View pay run amounts")));
        assertThat(count("SELECT count(*) FROM core.role WHERE tenant_id = ? AND name = ?", name))
                .isZero();

        JsonNode done = body(confirm(subAdmin, intent).andExpect(status().isOk()));
        assertThat(done.path("status").asText()).isEqualTo("CONFIRMED");
        UUID created = AuthzTestSchema.roleId(tenant, "junior-payroll-" + suffix.toLowerCase());
        Set<String> expected = new java.util.HashSet<>(before);
        expected.remove("payroll.run.view_amounts");
        assertThat(AuthzTestSchema.actionsOfRole(created)).isEqualTo(expected);
        assertThat(AuthzTestSchema.actionsOfRole(officer)).isEqualTo(before);
    }

    @Test
    @DisplayName("a permission the caller lacks is refused at propose; forced past propose it ends FAILED at Confirm")
    void notHeld() throws Exception {
        String name = "Pay desk " + suffix;
        // Held now: proposed.
        UUID intent =
                propose(subHr, "core.propose_role_create", Map.of("name", name, "add", List.of("Manage salaries")));

        // Taken away before Confirm: the service's ActionNotHeldException ends it FAILED, naming it.
        execute(
                "DELETE FROM core.role_action WHERE tenant_id = ? AND role_id = ? AND action_code = 'payroll.salary.manage'",
                tenant,
                hrRole);
        permissionCache.bumpVersion(tenant);
        confirm(subHr, intent)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AI_ACTION_FAILED"))
                .andExpect(
                        jsonPath("$.message").value(org.hamcrest.Matchers.containsString("Manage employee salaries")));
        assertThat(count("SELECT count(*) FROM core.role WHERE tenant_id = ? AND name = ?", name))
                .isZero();

        // Not held at propose: refused, listing it; nothing proposed.
        stub.reset();
        JsonNode answer = say(
                subHr,
                AiModelResponse.toolCall(
                        "call_1",
                        "core.propose_role_create",
                        json.writeValueAsString(Map.of("name", name, "add", List.of("Manage salaries")))));
        assertNoProposal(answer);
        assertThat(lastText()).contains("You do not hold").contains("Manage employee salaries");
    }

    @Test
    @DisplayName("update or archive of tenant-admin is refused: This role is locked.")
    void locked() throws Exception {
        JsonNode answer = say(
                subAdmin,
                AiModelResponse.toolCall(
                        "call_1",
                        "core.propose_role_update",
                        json.writeValueAsString(Map.of("role", "tenant-admin", "add", List.of("View roles")))));
        assertNoProposal(answer);
        assertThat(lastText()).contains("This role is locked.");

        stub.reset();
        answer = say(
                subAdmin,
                AiModelResponse.toolCall(
                        "call_1",
                        "core.propose_role_archive",
                        json.writeValueAsString(Map.of("role", "tenant-admin"))));
        assertNoProposal(answer);
        assertThat(lastText()).contains("This role is locked.");
    }

    @Test
    @DisplayName("archive a role two people hold: the card says so; after Confirm it is archived and both keep it")
    void archiveHeld() throws Exception {
        String name = "Interns " + suffix;
        UUID interns = AuthzTestSchema.insertRole(tenant, "interns-" + suffix, name, "core.ai.use");
        AuthzTestSchema.grant(tenant, member(UUID.randomUUID()), interns);
        AuthzTestSchema.grant(tenant, member(UUID.randomUUID()), interns);

        JsonNode answer = say(
                subAdmin,
                AiModelResponse.toolCall(
                        "call_1", "core.propose_role_archive", json.writeValueAsString(Map.of("role", name))));
        assertThat(answer.path("proposedAction").toString()).contains("Archived, 2 people keep it");
        UUID intent =
                UUID.fromString(answer.path("proposedAction").path("intentId").asText());

        body(confirm(subAdmin, intent).andExpect(status().isOk()));
        assertThat(count(
                        "SELECT count(*) FROM core.role WHERE tenant_id = ? AND name = ? AND archived_at IS NOT NULL",
                        name))
                .isEqualTo(1);
        assertThat(count(
                        "SELECT count(*) FROM core.user_role ur JOIN core.role r ON r.id = ur.role_id"
                                + " WHERE ur.tenant_id = ? AND r.name = ?",
                        name))
                .isEqualTo(2);
    }

    @Test
    @DisplayName("a role archived between propose and Confirm ends FAILED: no longer there")
    void archivedMeanwhile() throws Exception {
        String name = "Temps " + suffix;
        UUID temps = AuthzTestSchema.insertRole(tenant, "temps-" + suffix, name, "core.ai.use");
        UUID intent = propose(subAdmin, "core.propose_role_update", Map.of("role", name, "add", List.of("View roles")));
        execute("UPDATE core.role SET archived_at = now() WHERE id = ?", temps);

        confirm(subAdmin, intent)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AI_ACTION_FAILED"))
                .andExpect(jsonPath("$.message").value("The role " + name + " is no longer there."));
        assertThat(AuthzTestSchema.actionsOfRole(temps)).containsExactly("core.ai.use");
    }

    @Test
    @DisplayName("a permission name matching two actions returns both, and nothing is proposed")
    void ambiguous() throws Exception {
        JsonNode answer = say(
                subAdmin,
                AiModelResponse.toolCall(
                        "call_1",
                        "core.propose_role_create",
                        json.writeValueAsString(Map.of("name", "Odd " + suffix, "add", List.of("Manage salary")))));
        assertNoProposal(answer);
        assertThat(lastText()).contains("Manage salary structures").contains("Manage salary deductions");
    }

    // ---- helpers ----

    private static void assertNoProposal(JsonNode answer) {
        assertThat(answer.path("proposedAction").isMissingNode()
                        || answer.path("proposedAction").isNull())
                .as(answer.toString())
                .isTrue();
    }

    /** What the tool answered: the last message of the model's second request. */
    private String lastText() {
        var messages = stub.requests().get(1).messages();
        return String.valueOf(messages.get(messages.size() - 1).content());
    }

    private JsonNode say(UUID sub, AiModelResponse call) throws Exception {
        stub.script(call, AiModelResponse.text("Press Confirm."));
        UUID session = session(tenant, sub);
        return body(mvc.perform(as(
                        sub,
                        post("/api/v1/ai/sessions/{id}/messages", session)
                                .content(json.writeValueAsString(Map.of("content", "Do this")))))
                .andExpect(status().isOk()));
    }

    private UUID propose(UUID sub, String tool, Map<String, Object> input) throws Exception {
        stub.reset();
        JsonNode answer = say(sub, AiModelResponse.toolCall("call_1", tool, json.writeValueAsString(input)));
        assertThat(answer.path("proposedAction").path("intentId").asText())
                .as(answer + " / " + stub.requests())
                .isNotBlank();
        return UUID.fromString(answer.path("proposedAction").path("intentId").asText());
    }

    private ResultActions confirm(UUID sub, UUID intent) throws Exception {
        return mvc.perform(as(sub, post("/api/v1/ai/actions/{id}/confirm", intent)));
    }

    private JsonNode body(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private MockHttpServletRequestBuilder as(UUID sub, MockHttpServletRequestBuilder request) {
        return request.contentType(MediaType.APPLICATION_JSON)
                .with(jwt().jwt(token -> token.subject(sub.toString()).claim("tenant_id", tenant.toString())));
    }

    private long count(String sql, String value) throws SQLException {
        try (Connection conn = AuthzTestSchema.migrationConnection();
                PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setObject(1, tenant);
            ps.setString(2, value);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private UUID member(UUID sub) throws SQLException {
        return AuthzTestSchema.insertMember(tenant, sub, "airoles-" + sub + "@airoles.test");
    }

    private static UUID session(UUID tenantId, UUID userId) throws SQLException {
        try (Connection conn = AuthzTestSchema.migrationConnection();
                PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO core.ai_session (tenant_id, user_id) VALUES (?, ?) RETURNING id")) {
            ps.setObject(1, tenantId);
            ps.setObject(2, userId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getObject(1, UUID.class);
            }
        }
    }

    private static void execute(String sql, Object... values) throws SQLException {
        try (Connection conn = AuthzTestSchema.migrationConnection();
                PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) {
                ps.setObject(i + 1, values[i]);
            }
            ps.executeUpdate();
        }
    }
}
