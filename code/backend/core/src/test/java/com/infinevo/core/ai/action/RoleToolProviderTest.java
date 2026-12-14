package com.infinevo.core.ai.action;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.infinevo.core.ai.AiTool;
import com.infinevo.core.ai.AiToolResult;
import com.infinevo.core.ai.AiUntrustedText;
import com.infinevo.core.authz.Action;
import com.infinevo.core.authz.ActionRepository;
import com.infinevo.core.authz.Role;
import com.infinevo.core.authz.RoleAction;
import com.infinevo.core.authz.RoleActionRepository;
import com.infinevo.core.authz.RoleRepository;
import com.infinevo.core.authz.RoleService;
import com.infinevo.core.authz.UserRoleRepository;
import com.infinevo.shared.authz.PermissionService;
import com.infinevo.shared.identity.UserAccount;
import com.infinevo.shared.identity.UserAccountRepository;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

/** W-126.6 spec section 9: {@code core.list_roles} and the three propose tools, over mocks. */
class RoleToolProviderTest {

    private final ObjectMapper json = new ObjectMapper();
    private RoleRepository roles;
    private RoleActionRepository roleActions;
    private UserRoleRepository holders;
    private ActionRepository catalogue;
    private RoleService roleService;
    private UserAccountRepository accounts;
    private PermissionService permissions;
    private AdminStepsFixture f;
    private Map<String, AiTool> tools;
    private Role hr;
    private Role officer;
    private Role tenantAdmin;
    private Role platformAdmin;
    private Role interns;
    private final Set<String> held = new HashSet<>();

    @BeforeEach
    void setUp() {
        roles = mock(RoleRepository.class);
        roleActions = mock(RoleActionRepository.class);
        holders = mock(UserRoleRepository.class);
        catalogue = mock(ActionRepository.class);
        roleService = mock(RoleService.class);
        accounts = mock(UserAccountRepository.class);
        permissions = mock(PermissionService.class);
        f = new AdminStepsFixture(List.of(
                new RoleCreateExecutor(roleService, roles, catalogue),
                new RoleUpdateExecutor(roleService, roles, roleActions, holders, catalogue),
                new RoleArchiveExecutor(roleService, roles, holders, catalogue)));

        List<Action> actions = List.of(
                action("core.role.manage", "Manage roles"),
                action("core.role.read", "View roles"),
                action("core.tenant.provision", "Provision tenants"),
                action("payroll.employee_deduction.manage", "Manage salary deductions"),
                action("payroll.run.read", "View payroll runs"),
                action("payroll.run.view_amounts", "View pay run amounts"),
                action("payroll.salary.manage", "Manage employee salaries"),
                action("payroll.structure.manage", "Manage salary structures"));
        when(catalogue.findAllByOrderByCodeAsc()).thenReturn(actions);

        hr = role("hr", "HR", false, "core.role.read");
        officer = role(
                "payroll-officer",
                "Payroll officer",
                false,
                "payroll.run.read",
                "payroll.run.view_amounts",
                "payroll.salary.manage");
        tenantAdmin = role("tenant-admin", "Tenant admin", true, "core.role.manage");
        platformAdmin = role("platform-admin", "Platform admin", true, "core.tenant.provision");
        interns = role("interns", "Interns", false);
        List<Role> all = List.of(hr, interns, officer, platformAdmin, tenantAdmin);
        when(roles.findByTenantIdOrderByCodeAsc(f.tenantId)).thenReturn(all);
        when(roles.findByTenantIdAndArchivedAtIsNullOrderByCodeAsc(f.tenantId)).thenReturn(all);
        when(roles.findByTenantIdAndCode(eq(f.tenantId), anyString())).thenReturn(Optional.empty());
        for (Role r : all) {
            when(roles.findByTenantIdAndCode(f.tenantId, r.getCode())).thenReturn(Optional.of(r));
        }
        List<Object[]> counts = List.<Object[]>of(new Object[] {hr.getId(), 12L});
        when(holders.countHoldersByRoleIds(eq(f.tenantId), any())).thenReturn(counts);

        held.addAll(List.of(
                "core.role.manage",
                "core.role.read",
                "payroll.run.read",
                "payroll.run.view_amounts",
                "payroll.salary.manage"));
        when(permissions.currentActions()).thenAnswer(inv -> Set.copyOf(held));
        when(accounts.findByTenantIdAndKeycloakUserId(any(), any())).thenReturn(Optional.empty());

        RoleToolProvider provider = new RoleToolProvider(
                roles,
                roleActions,
                holders,
                catalogue,
                roleService,
                accounts,
                permissions,
                f.actions,
                TransactionOperations.withoutTransaction());
        tools = new java.util.HashMap<>();
        provider.tools().forEach(t -> tools.put(t.name(), t));
    }

    @AfterEach
    void tearDown() {
        f.close();
    }

    private static Action action(String code, String name) {
        Action a = mock(Action.class);
        when(a.getCode()).thenReturn(code);
        when(a.getName()).thenReturn(name);
        return a;
    }

    private Role role(String code, String name, boolean system, String... actions) {
        Role r = mock(Role.class);
        UUID id = UUID.randomUUID();
        when(r.getId()).thenReturn(id);
        when(r.getCode()).thenReturn(code);
        when(r.getName()).thenReturn(name);
        when(r.isSystem()).thenReturn(system);
        List<RoleAction> rows = new ArrayList<>();
        for (String a : actions) {
            RoleAction ra = mock(RoleAction.class);
            when(ra.getRoleId()).thenReturn(id);
            when(ra.getActionCode()).thenReturn(a);
            rows.add(ra);
        }
        when(roleActions.findByTenantIdAndRoleId(f.tenantId, id)).thenReturn(rows);
        List<RoleAction> current = new ArrayList<>(allRows);
        current.addAll(rows);
        allRows = current;
        when(roleActions.findByTenantIdAndRoleIdIn(eq(f.tenantId), any())).thenAnswer(inv -> allRows);
        return r;
    }

    private List<RoleAction> allRows = new ArrayList<>();

    private AiToolResult run(String tool, String input) throws Exception {
        return tools.get(tool).execute(f.ctx, json.readTree(input));
    }

    @Test
    @DisplayName("the read tool needs core.role.read, the three propose tools core.role.manage")
    void declarations() {
        assertThat(tools.keySet())
                .containsExactlyInAnyOrder(
                        "core.list_roles",
                        "core.propose_role_create",
                        "core.propose_role_update",
                        "core.propose_role_archive");
        assertThat(tools.get("core.list_roles").requiredAction()).isEqualTo("core.role.read");
        assertThat(tools.get("core.propose_role_create").requiredAction()).isEqualTo("core.role.manage");
        assertThat(tools.get("core.propose_role_update").requiredAction()).isEqualTo("core.role.manage");
        assertThat(tools.get("core.propose_role_archive").requiredAction()).isEqualTo("core.role.manage");
    }

    @Test
    @DisplayName(
            "list_roles: names wrapped, locked flag, holder counts, permissions by name; no UUID; no platform-admin")
    void listRoles() throws Exception {
        AiToolResult result = run("core.list_roles", "{}");

        assertThat(result.ok()).isTrue();
        String out = result.data().toString();
        assertThat(AdminStepsFixture.UUID_TEXT.matcher(out).find()).isFalse();
        assertThat(out).doesNotContain("Platform admin").doesNotContain("Provision tenants");
        JsonNode first = result.data().path("roles").get(0);
        assertThat(first.path("name")).isEqualTo(AiUntrustedText.wrap("HR"));
        assertThat(first.path("holders").asLong()).isEqualTo(12);
        assertThat(first.path("locked").asBoolean()).isFalse();
        assertThat(first.path("permissions").get(0).asText()).isEqualTo("View roles");
        assertThat(out).contains("View pay run amounts").doesNotContain("payroll.run.view_amounts");

        JsonNode one = run("core.list_roles", "{\"role\":\"tenant admin\"}").data();
        assertThat(one.path("roles")).hasSize(1);
        assertThat(one.path("roles").get(0).path("locked").asBoolean()).isTrue();
        assertThat(run("core.list_roles", "{\"role\":\"Nobody\"}").error()).contains("No role");
    }

    @Test
    @DisplayName("copy Payroll officer without View pay run amounts: payload holds codes only; card names each change")
    void createFromCopy() throws Exception {
        AiToolResult result = run(
                "core.propose_role_create",
                "{\"name\":\"Junior payroll\",\"copyFrom\":\"Payroll officer\",\"remove\":[\"View pay run amounts\"]}");

        assertThat(result.ok()).as(result.error()).isTrue();
        assertThat(f.stored.get(0).getActionCode()).isEqualTo("core.role.create");
        assertThat(f.stored.get(0).getPayload().toString())
                .isEqualTo("{\"name\":\"Junior payroll\",\"copyFrom\":\"payroll-officer\",\"add\":[],"
                        + "\"remove\":[\"payroll.run.view_amounts\"]}");
        String card = result.data().toString();
        assertThat(AdminStepsFixture.UUID_TEXT.matcher(card).find()).isFalse();
        assertThat(card)
                .contains("Create the role Junior payroll, copied from Payroll officer")
                .contains("Removes")
                .contains("View pay run amounts")
                .contains("Nobody yet");
        verify(roleService, never()).clone(any(), any());
    }

    @Test
    @DisplayName("a permission the caller does not hold is refused at propose, by name; a tenant admin passes")
    void notHeld() throws Exception {
        held.remove("payroll.salary.manage");
        AiToolResult refused = run("core.propose_role_create", "{\"name\":\"Pay desk\",\"add\":[\"Manage salaries\"]}");
        assertThat(refused.ok()).isFalse();
        assertThat(refused.error()).contains("You do not hold").contains("Manage employee salaries");
        assertThat(f.stored).isEmpty();

        UserAccount account = mock(UserAccount.class);
        UUID accountId = UUID.randomUUID();
        when(account.getId()).thenReturn(accountId);
        when(accounts.findByTenantIdAndKeycloakUserId(f.tenantId, f.userId)).thenReturn(Optional.of(account));
        when(roleService.holdsTenantAdmin(accountId)).thenReturn(true);
        assertThat(run("core.propose_role_create", "{\"name\":\"Pay desk\",\"add\":[\"Manage salaries\"]}")
                        .ok())
                .isTrue();
        assertThat(f.stored.get(0).getPayload().path("add").get(0).asText()).isEqualTo("payroll.salary.manage");
    }

    @Test
    @DisplayName("the proposal card goes back to the model with its summary and every field wrapped as untrusted text")
    void cardWrapped() throws Exception {
        AiToolResult result = run("core.propose_role_create", "{\"name\":\"Pay desk\",\"add\":[\"View roles\"]}");
        assertThat(result.ok()).as(result.error()).isTrue();
        JsonNode data = result.data();
        assertThat(data.path("summary").path("quotedText").asText()).contains("Pay desk");
        assertThat(data.path("fields")).isNotEmpty();
        for (JsonNode field : data.path("fields")) {
            assertThat(field.path("value").isTextual())
                    .as("field %s", field.path("label").asText())
                    .isFalse();
        }
    }

    @Test
    @DisplayName("tenant-admin, employee and platform-admin are locked for update and archive")
    void locked() throws Exception {
        assertThat(run("core.propose_role_update", "{\"role\":\"tenant-admin\",\"add\":[\"View roles\"]}")
                        .error())
                .isEqualTo("This role is locked.");
        assertThat(run("core.propose_role_archive", "{\"role\":\"Tenant admin\"}")
                        .error())
                .isEqualTo("This role is locked.");
        assertThat(run("core.propose_role_archive", "{\"role\":\"platform-admin\"}")
                        .error())
                .isEqualTo("This role is locked.");
        assertThat(run("core.propose_role_create", "{\"name\":\"X\",\"copyFrom\":\"platform-admin\"}")
                        .error())
                .contains("cannot be copied");
        assertThat(f.stored).isEmpty();
    }

    @Test
    @DisplayName(
            "a name matching two permissions returns both choices and proposes nothing; an unknown one lists close ones")
    void ambiguous() throws Exception {
        AiToolResult two = run("core.propose_role_update", "{\"role\":\"HR\",\"add\":[\"Manage salary\"]}");
        assertThat(two.ok()).isFalse();
        assertThat(two.error()).contains("Manage salary structures").contains("Manage salary deductions");

        AiToolResult none = run("core.propose_role_update", "{\"role\":\"HR\",\"add\":[\"Approve payroll\"]}");
        assertThat(none.error()).contains("No permission is named").contains("View payroll runs");

        AiToolResult platform = run("core.propose_role_update", "{\"role\":\"HR\",\"add\":[\"Provision tenants\"]}");
        assertThat(platform.ok()).isFalse();
        assertThat(platform.error()).contains("No permission is named").doesNotContain("Close ones");
        assertThat(f.stored).isEmpty();
    }

    @Test
    @DisplayName("update: payload holds the role code and the changes; card shows the holder count")
    void update() throws Exception {
        when(holders.countByTenantIdAndRoleId(f.tenantId, hr.getId())).thenReturn(12L);
        AiToolResult result = run(
                "core.propose_role_update",
                "{\"role\":\"HR\",\"add\":[\"payroll.run.read\",\"View roles\"],\"remove\":[\"View roles\"]}");
        assertThat(result.ok()).as(result.error()).isTrue();
        assertThat(f.stored.get(0).getPayload().toString())
                .isEqualTo("{\"role\":\"hr\",\"add\":[\"payroll.run.read\"],\"remove\":[\"core.role.read\"]}");
        assertThat(result.data().toString())
                .contains("Change the role HR")
                .contains("View payroll runs")
                .contains("12 people hold this role. They get the change at their next page load.");

        f.nextMessage();
        assertThat(run("core.propose_role_update", "{\"role\":\"HR\",\"add\":[\"View roles\"]}")
                        .error())
                .contains("Nothing to change");
        assertThat(run("core.propose_role_update", "{\"role\":\"HR\",\"name\":\"interns\"}")
                        .error())
                .contains("already exists");
    }

    @Test
    @DisplayName("archive: an unused role says deleted; the payload is the code")
    void archive() throws Exception {
        AiToolResult result = run("core.propose_role_archive", "{\"role\":\"Interns\"}");
        assertThat(result.ok()).as(result.error()).isTrue();
        assertThat(f.stored.get(0).getPayload().toString()).isEqualTo("{\"role\":\"interns\"}");
        assertThat(result.data().toString()).contains("Delete the role Interns").contains("Deleted, nobody holds it");
    }

    @Test
    @DisplayName("unknown input and a missing name are refused")
    void badInput() throws Exception {
        assertThat(run("core.propose_role_create", "{\"name\":\"A\",\"id\":\"x\"}")
                        .error())
                .contains("unknown input");
        assertThat(run("core.propose_role_create", "{}").error()).contains("name is required");
        assertThat(run("core.propose_role_create", "{\"name\":\"A\",\"remove\":[\"View roles\"]}")
                        .error())
                .contains("copyFrom");
        assertThat(f.stored).isEmpty();
    }
}
