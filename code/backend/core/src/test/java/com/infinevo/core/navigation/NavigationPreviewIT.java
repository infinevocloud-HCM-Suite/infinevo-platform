package com.infinevo.core.navigation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.infinevo.core.authz.AuthzTestSchema;
import com.infinevo.core.guard.PermissionGuardTestApp;
import com.infinevo.shared.test.AbstractIntegrationTest;
import com.infinevo.shared.test.PostgresTestContainerInitializer;
import com.infinevo.shared.test.RedisTestContainerInitializer;
import java.sql.SQLException;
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
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Integration test for {@code GET /api/v1/navigation/preview} (W-126.2): requires {@code core.role.manage},
 * filters the shipped navigation catalogue by the requested action codes, and returns screen labels from
 * {@code help/screens.json} and paths only.
 */
@SpringBootTest(classes = PermissionGuardTestApp.class)
@AutoConfigureMockMvc
@ContextConfiguration(
        initializers = {
            PostgresTestContainerInitializer.class,
            AuthzTestSchema.Initializer.class,
            RedisTestContainerInitializer.class
        })
class NavigationPreviewIT extends AbstractIntegrationTest {

    @Autowired
    private MockMvc mvc;

    private final ObjectMapper json = new ObjectMapper();

    private UUID tenantId;
    private UUID adminSub;
    private UUID employeeSub;

    @BeforeEach
    void setUp() throws SQLException {
        tenantId = AuthzTestSchema.insertTenant("Preview Co " + UUID.randomUUID());

        adminSub = UUID.randomUUID();
        UUID adminAccount = AuthzTestSchema.insertMember(tenantId, adminSub, "admin@preview.test");
        AuthzTestSchema.grant(tenantId, adminAccount, AuthzTestSchema.roleId(tenantId, "tenant-admin"));

        employeeSub = UUID.randomUUID();
        UUID employeeAccount = AuthzTestSchema.insertMember(tenantId, employeeSub, "emp@preview.test");
        AuthzTestSchema.grant(tenantId, employeeAccount, AuthzTestSchema.roleId(tenantId, "employee"));
    }

    @Test
    @DisplayName("GET /api/v1/navigation/preview returns matching screen labels and paths for core.role.manage")
    void previewReturnsMatchingScreensForManager() throws Exception {
        MvcResult result = mvc.perform(as(
                        tenantId,
                        adminSub,
                        get("/api/v1/navigation/preview").param("actions", "core.employee.read,core.role.read")))
                .andExpect(status().isOk())
                .andReturn();

        List<NavigationPreviewItem> items =
                json.readValue(result.getResponse().getContentAsString(), new TypeReference<>() {});
        assertThat(items)
                .containsExactly(
                        new NavigationPreviewItem("Employees", "/employees"),
                        new NavigationPreviewItem("Roles", "/roles"));
    }

    @Test
    @DisplayName("GET /api/v1/navigation/preview returns empty list when actions is empty")
    void previewEmptyActionsReturnsEmptyList() throws Exception {
        MvcResult result = mvc.perform(
                        as(tenantId, adminSub, get("/api/v1/navigation/preview").param("actions", "")))
                .andExpect(status().isOk())
                .andReturn();

        List<NavigationPreviewItem> items =
                json.readValue(result.getResponse().getContentAsString(), new TypeReference<>() {});
        assertThat(items).isEmpty();
    }

    @Test
    @DisplayName("GET /api/v1/navigation/preview returns 403 without core.role.manage")
    void previewForbiddenWithoutRoleManage() throws Exception {
        mvc.perform(as(tenantId, employeeSub, get("/api/v1/navigation/preview").param("actions", "core.employee.read")))
                .andExpect(status().isForbidden());
    }

    private MockHttpServletRequestBuilder as(UUID tenant, UUID sub, MockHttpServletRequestBuilder request) {
        return request.contentType(MediaType.APPLICATION_JSON)
                .with(jwt().jwt(token -> token.subject(sub.toString()).claim("tenant_id", tenant.toString())));
    }
}
