package com.infinevo.core.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.infinevo.core.authz.RoleService;
import com.infinevo.core.template.TemplateApplyResponse;
import com.infinevo.shared.authz.RequiresAction;
import com.infinevo.shared.entitlement.PlatformModule;
import java.lang.reflect.Method;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class TenantControllerTest {

    private MockMvc mvc;
    private TenantService tenantService;
    private TenantQueryService tenantQueryService;
    private TenantProfileService tenantProfileService;
    private TenantAdminService tenantAdminService;
    private ObjectMapper objectMapper;

    private static final UUID TENANT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID INVITATION_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @BeforeEach
    void setUp() {
        tenantService = mock(TenantService.class);
        tenantQueryService = mock(TenantQueryService.class);
        tenantProfileService = mock(TenantProfileService.class);
        tenantAdminService = mock(TenantAdminService.class);

        TenantController controller =
                new TenantController(tenantService, tenantQueryService, tenantProfileService, tenantAdminService);

        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());

        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setMessageConverters(new MappingJackson2HttpMessageConverter(objectMapper))
                .build();
    }

    @Test
    @DisplayName("GET /api/v1/tenants returns 200 with list of tenants")
    void listTenants_returns200WithList() throws Exception {
        TenantOverview overview = new TenantOverview(
                TENANT_ID,
                "Acme Corp",
                "IN",
                "Asia/Kolkata",
                "active",
                List.of("PAYROLL"),
                Instant.parse("2026-01-01T00:00:00Z"),
                LocalDate.of(2026, 12, 31),
                10L,
                new TenantOverview.AdminInvitation("admin@acme.test", TenantOverview.AdminInvitationStatus.PENDING),
                12L,
                50,
                "GROWTH",
                "PRIORITY",
                true,
                500,
                12);

        when(tenantQueryService.list()).thenReturn(List.of(overview));

        mvc.perform(get("/api/v1/tenants").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].tenant_id").value(TENANT_ID.toString()))
                .andExpect(jsonPath("$[0].name").value("Acme Corp"))
                .andExpect(jsonPath("$[0].country_code").value("IN"))
                .andExpect(jsonPath("$[0].timezone").value("Asia/Kolkata"))
                .andExpect(jsonPath("$[0].status").value("active"))
                .andExpect(jsonPath("$[0].modules[0]").value("PAYROLL"))
                .andExpect(jsonPath("$[0].user_count").value(10))
                .andExpect(jsonPath("$[0].admin_invitation.email").value("admin@acme.test"))
                .andExpect(jsonPath("$[0].admin_invitation.status").value("PENDING"))
                .andExpect(jsonPath("$[0].employee_count").value(12))
                .andExpect(jsonPath("$[0].employee_limit").value(50))
                .andExpect(jsonPath("$[0].plan").value("GROWTH"))
                .andExpect(jsonPath("$[0].support_plan").value("PRIORITY"))
                .andExpect(jsonPath("$[0].ai_enabled").value(true))
                .andExpect(jsonPath("$[0].ai_monthly_request_cap").value(500))
                .andExpect(jsonPath("$[0].ai_usage_this_month").value(12));

        verify(tenantQueryService).list();
    }

    @Test
    @DisplayName("GET /api/v1/tenants/{id} returns 200 with tenant overview")
    void getTenant_returns200WithOverview() throws Exception {
        TenantOverview overview = new TenantOverview(
                TENANT_ID,
                "Acme Corp",
                "IN",
                "Asia/Kolkata",
                "active",
                List.of("PAYROLL"),
                Instant.parse("2026-01-01T00:00:00Z"),
                LocalDate.of(2026, 12, 31),
                10L,
                new TenantOverview.AdminInvitation("admin@acme.test", TenantOverview.AdminInvitationStatus.PENDING),
                7L,
                null,
                null,
                null,
                false,
                null,
                0);

        when(tenantQueryService.getOverview(TENANT_ID)).thenReturn(overview);

        mvc.perform(get("/api/v1/tenants/{id}", TENANT_ID).accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenant_id").value(TENANT_ID.toString()))
                .andExpect(jsonPath("$.name").value("Acme Corp"))
                .andExpect(jsonPath("$.user_count").value(10))
                .andExpect(jsonPath("$.employee_count").value(7))
                .andExpect(jsonPath("$.employee_limit").value(org.hamcrest.Matchers.nullValue()));

        verify(tenantQueryService).getOverview(TENANT_ID);
    }

    @Test
    @DisplayName("GET /api/v1/tenants/{id} returns 404 when tenant is not found")
    void getTenant_whenNotFound_returns404() throws Exception {
        when(tenantQueryService.getOverview(TENANT_ID)).thenThrow(new TenantNotFoundException(TENANT_ID));

        mvc.perform(get("/api/v1/tenants/{id}", TENANT_ID).accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TENANT_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Tenant not found: " + TENANT_ID));
    }

    @Test
    @DisplayName("POST /api/v1/tenants returns 201 with created tenant")
    void createTenant_returns201() throws Exception {
        TenantRequest request = new TenantRequest(
                "New Tenant", "IN", "Asia/Kolkata", (short) 4, Set.of(PlatformModule.PAYROLL), "Admin@Acme.test");
        TenantResponse response = new TenantResponse(
                TENANT_ID,
                TENANT_ID,
                "New Tenant",
                "IN",
                "Asia/Kolkata",
                (short) 4,
                Set.of(PlatformModule.PAYROLL),
                INVITATION_ID);

        when(tenantService.provisionTenant(any(TenantRequest.class), any())).thenReturn(response);

        mvc.perform(post("/api/v1/tenants")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/v1/tenants/" + TENANT_ID))
                .andExpect(jsonPath("$.tenantId").value(TENANT_ID.toString()))
                .andExpect(jsonPath("$.name").value("New Tenant"))
                .andExpect(jsonPath("$.adminInvitationId").value(INVITATION_ID.toString()));

        // D-42: the body's admin_email reaches the service under its snake_case name.
        ArgumentCaptor<TenantRequest> sent = ArgumentCaptor.forClass(TenantRequest.class);
        verify(tenantService).provisionTenant(sent.capture(), any());
        assertThat(sent.getValue().adminEmail()).isEqualTo("Admin@Acme.test");
    }

    @Test
    @DisplayName("W-73.2: GET /api/v1/tenants/summary returns the dashboard figures, not a tenant lookup")
    void summary_returns200() throws Exception {
        Map<String, Long> byStatus = new LinkedHashMap<>();
        byStatus.put("ACTIVE", 3L);
        byStatus.put("SUSPENDED", 1L);
        TenantSummaryResponse summary = new TenantSummaryResponse(
                4,
                byStatus,
                2,
                List.of(new TenantSummaryResponse.RecentTenant(
                        TENANT_ID, "Acme Corp", Instant.parse("2026-10-01T00:00:00Z"), "ACTIVE")),
                List.of(new TenantSummaryResponse.WaitingTenant(
                        TENANT_ID, "Acme Corp", "admin@acme.test", "EXPIRED", Instant.parse("2026-10-02T00:00:00Z"))));
        when(tenantQueryService.summary()).thenReturn(summary);

        mvc.perform(get("/api/v1/tenants/summary").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(4))
                .andExpect(jsonPath("$.byStatus.ACTIVE").value(3))
                .andExpect(jsonPath("$.byStatus.SUSPENDED").value(1))
                .andExpect(jsonPath("$.createdLast30Days").value(2))
                .andExpect(jsonPath("$.recent[0].id").value(TENANT_ID.toString()))
                .andExpect(jsonPath("$.recent[0].name").value("Acme Corp"))
                .andExpect(jsonPath("$.waitingForAdmin[0].adminEmail").value("admin@acme.test"))
                .andExpect(jsonPath("$.waitingForAdmin[0].invitationStatus").value("EXPIRED"));
    }

    @Test
    @DisplayName("W-73.2: POST /{id}/admin-invitation/resend answers 204")
    void resendAdminInvitation_returns204() throws Exception {
        mvc.perform(post("/api/v1/tenants/" + TENANT_ID + "/admin-invitation/resend"))
                .andExpect(status().isNoContent());

        verify(tenantService).resendAdminInvitation(eq(TENANT_ID), any());
    }

    @Test
    @DisplayName("W-73.2: resend with no waiting invitation answers 409 CONFLICT; an unknown tenant 404")
    void resendAdminInvitation_notWaiting409_unknown404() throws Exception {
        doThrow(new AdminInvitationNotWaitingException(TENANT_ID))
                .when(tenantService)
                .resendAdminInvitation(eq(TENANT_ID), any());
        mvc.perform(post("/api/v1/tenants/" + TENANT_ID + "/admin-invitation/resend"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));

        UUID raced = UUID.randomUUID();
        doThrow(new IllegalStateException("An active pending invitation already exists for a@b.test"))
                .when(tenantService)
                .resendAdminInvitation(eq(raced), any());
        mvc.perform(post("/api/v1/tenants/" + raced + "/admin-invitation/resend"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));

        UUID unknown = UUID.randomUUID();
        doThrow(new TenantNotFoundException(unknown)).when(tenantService).resendAdminInvitation(eq(unknown), any());
        mvc.perform(post("/api/v1/tenants/" + unknown + "/admin-invitation/resend"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TENANT_NOT_FOUND"));
    }

    @Test
    @DisplayName("W-73.9: apply-template answers what was applied and skipped; an unknown tenant 404")
    void applyTemplate_returns200_unknown404() throws Exception {
        when(tenantService.applyCountryTemplate(TENANT_ID))
                .thenReturn(new TemplateApplyResponse("IN", List.of("holidays"), List.of("leave_types")));
        mvc.perform(post("/api/v1/tenants/" + TENANT_ID + "/apply-template"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.countryCode").value("IN"))
                .andExpect(jsonPath("$.applied[0]").value("holidays"))
                .andExpect(jsonPath("$.skipped[0]").value("leave_types"));

        UUID unknown = UUID.randomUUID();
        when(tenantService.applyCountryTemplate(unknown)).thenThrow(new TenantNotFoundException(unknown));
        mvc.perform(post("/api/v1/tenants/" + unknown + "/apply-template")).andExpect(status().isNotFound());
    }

    // ── W-128: the company's users and changing its tenant admin

    @Test
    @DisplayName("W-128: both endpoints need core.tenant.provision (the guard answers 403 without it)")
    void adminEndpoints_requireProvision() throws Exception {
        Method list = TenantController.class.getMethod("listUsers", UUID.class);
        Method change = TenantController.class.getMethod("changeAdmin", UUID.class, TenantAdminChangeRequest.class);
        assertThat(list.getAnnotation(RequiresAction.class).value()).isEqualTo("core.tenant.provision");
        assertThat(change.getAnnotation(RequiresAction.class).value()).isEqualTo("core.tenant.provision");
    }

    @Test
    @DisplayName("W-128: GET /{id}/users answers the users in snake_case")
    void listUsers_returns200() throws Exception {
        UUID user = UUID.randomUUID();
        when(tenantAdminService.listUsers(TENANT_ID))
                .thenReturn(List.of(new TenantUserResponse(user, "a@acme.test", "Asha", "Rao", "ACTIVE", true)));

        mvc.perform(get("/api/v1/tenants/{id}/users", TENANT_ID).accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].user_account_id").value(user.toString()))
                .andExpect(jsonPath("$[0].email").value("a@acme.test"))
                .andExpect(jsonPath("$[0].first_name").value("Asha"))
                .andExpect(jsonPath("$[0].last_name").value("Rao"))
                .andExpect(jsonPath("$[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$[0].tenant_admin").value(true));
    }

    @Test
    @DisplayName("W-128: POST /{id}/admins passes the snake_case body and answers the users")
    void changeAdmin_returns200() throws Exception {
        UUID user = UUID.randomUUID();
        UUID old = UUID.randomUUID();
        when(tenantAdminService.changeAdmin(eq(TENANT_ID), any(), any()))
                .thenReturn(List.of(new TenantUserResponse(user, "a@acme.test", null, null, "ACTIVE", true)));

        mvc.perform(post("/api/v1/tenants/{id}/admins", TENANT_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"user_account_id\":\"" + user + "\",\"remove_user_account_id\":\"" + old + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].tenant_admin").value(true));

        ArgumentCaptor<TenantAdminChangeRequest> sent = ArgumentCaptor.forClass(TenantAdminChangeRequest.class);
        verify(tenantAdminService).changeAdmin(eq(TENANT_ID), sent.capture(), any());
        assertThat(sent.getValue().userAccountId()).isEqualTo(user);
        assertThat(sent.getValue().removeUserAccountId()).isEqualTo(old);
        assertThat(sent.getValue().email()).isNull();
    }

    @Test
    @DisplayName("W-128: POST /{id}/admins maps not found 404, admin rules and conflicts 409, a bad body 400")
    void changeAdmin_errorMapping() throws Exception {
        String body = "{\"email\":\"x@acme.test\"}";

        when(tenantAdminService.changeAdmin(eq(TENANT_ID), any(), any()))
                .thenThrow(new RoleService.NotFoundException("No user in this tenant"));
        mvc.perform(post("/api/v1/tenants/{id}/admins", TENANT_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        UUID guarded = UUID.randomUUID();
        when(tenantAdminService.changeAdmin(eq(guarded), any(), any()))
                .thenThrow(new RoleService.AdminGuardException("already a tenant administrator"));
        mvc.perform(post("/api/v1/tenants/{id}/admins", guarded)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"))
                .andExpect(jsonPath("$.message").value("already a tenant administrator"));

        UUID existing = UUID.randomUUID();
        when(tenantAdminService.changeAdmin(eq(existing), any(), any()))
                .thenThrow(new IllegalStateException("x@acme.test is already a user. Use an existing user."));
        mvc.perform(post("/api/v1/tenants/{id}/admins", existing)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));

        UUID unknown = UUID.randomUUID();
        when(tenantAdminService.changeAdmin(eq(unknown), any(), any())).thenThrow(new TenantNotFoundException(unknown));
        mvc.perform(post("/api/v1/tenants/{id}/admins", unknown)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TENANT_NOT_FOUND"));

        UUID bad = UUID.randomUUID();
        when(tenantAdminService.changeAdmin(eq(bad), any(), any()))
                .thenThrow(new IllegalArgumentException("Send either user_account_id or email"));
        mvc.perform(post("/api/v1/tenants/{id}/admins", bad)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(post("/api/v1/tenants/{id}/admins", TENANT_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{not json"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("W-128: the request body names exactly one way")
    void changeRequest_validation() {
        UUID user = UUID.randomUUID();
        assertThat(new TenantAdminChangeRequest(user, null, null).validate()).isNull();
        assertThat(new TenantAdminChangeRequest(null, null, " New@Acme.Test ").validate())
                .isEqualTo("new@acme.test");
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> new TenantAdminChangeRequest(null, null, null).validate())
                .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> new TenantAdminChangeRequest(user, null, "a@acme.test").validate())
                .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> new TenantAdminChangeRequest(null, user, "a@acme.test").validate())
                .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> new TenantAdminChangeRequest(null, null, "not-an-email").validate())
                .isInstanceOf(IllegalArgumentException.class);
    }
}
