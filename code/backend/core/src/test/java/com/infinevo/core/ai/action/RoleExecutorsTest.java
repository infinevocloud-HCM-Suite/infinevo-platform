package com.infinevo.core.ai.action;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.infinevo.core.ai.AiActionField;
import com.infinevo.core.ai.AiToolContext;
import com.infinevo.core.authz.Action;
import com.infinevo.core.authz.ActionRepository;
import com.infinevo.core.authz.Role;
import com.infinevo.core.authz.RoleAction;
import com.infinevo.core.authz.RoleActionRepository;
import com.infinevo.core.authz.RoleCloneRequest;
import com.infinevo.core.authz.RoleCreateRequest;
import com.infinevo.core.authz.RoleRepository;
import com.infinevo.core.authz.RoleResponse;
import com.infinevo.core.authz.RoleService;
import com.infinevo.core.authz.RoleUpdateRequest;
import com.infinevo.core.authz.UserRoleRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

/** W-126.6 spec section 9: the three role executors, over a mocked {@link RoleService}. */
class RoleExecutorsTest {

    private final ObjectMapper json = new ObjectMapper();
    private final UUID tenantId = UUID.randomUUID();
    private final AiToolContext ctx = new AiToolContext(tenantId, UUID.randomUUID(), null);
    private RoleService service;
    private RoleRepository roles;
    private RoleActionRepository roleActions;
    private UserRoleRepository holders;
    private ActionRepository catalogue;
    private RoleCreateExecutor create;
    private RoleUpdateExecutor update;
    private RoleArchiveExecutor archive;
    private Role officer;
    private Role hr;
    private Role tenantAdmin;

    @BeforeEach
    void setUp() {
        service = mock(RoleService.class);
        roles = mock(RoleRepository.class);
        roleActions = mock(RoleActionRepository.class);
        holders = mock(UserRoleRepository.class);
        catalogue = mock(ActionRepository.class);
        create = new RoleCreateExecutor(service, roles, catalogue);
        update = new RoleUpdateExecutor(service, roles, roleActions, holders, catalogue);
        archive = new RoleArchiveExecutor(service, roles, holders, catalogue);
        List<Action> actions = List.of(
                action("core.role.read", "View roles"),
                action("payroll.run.read", "View payroll runs"),
                action("payroll.run.view_amounts", "View pay run amounts"),
                action("payroll.salary.manage", "Manage employee salaries"));
        when(catalogue.findAllByOrderByCodeAsc()).thenReturn(actions);
        when(roles.findByTenantIdAndCode(eq(tenantId), anyString())).thenReturn(Optional.empty());
        officer = role("payroll-officer", "Payroll officer", false, false);
        hr = role("hr", "HR", false, false);
        tenantAdmin = role("tenant-admin", "Tenant admin", true, false);
    }

    private static Action action(String code, String name) {
        Action a = mock(Action.class);
        when(a.getCode()).thenReturn(code);
        when(a.getName()).thenReturn(name);
        return a;
    }

    private Role role(String code, String name, boolean system, boolean archived) {
        Role r = mock(Role.class);
        when(r.getId()).thenReturn(UUID.randomUUID());
        when(r.getCode()).thenReturn(code);
        when(r.getName()).thenReturn(name);
        when(r.isSystem()).thenReturn(system);
        when(r.isArchived()).thenReturn(archived);
        when(roles.findByTenantIdAndCode(tenantId, code)).thenReturn(Optional.of(r));
        return r;
    }

    private static RoleResponse response(UUID id, String code, String name, List<String> actions) {
        return new RoleResponse(id, null, code, name, false, actions, null, 0L, Instant.now(), Instant.now());
    }

    private static RoleAction held(String code) {
        RoleAction ra = mock(RoleAction.class);
        when(ra.getActionCode()).thenReturn(code);
        return ra;
    }

    private JsonNode payload(String text) throws Exception {
        return json.readTree(text);
    }

    @Test
    @DisplayName("each needs core.role.manage and no employee record; codes are core.role.create/update/archive")
    void declarations() {
        assertThat(List.of(create.actionCode(), update.actionCode(), archive.actionCode()))
                .containsExactly("core.role.create", "core.role.update", "core.role.archive");
        assertThat(List.of(create.requiredAction(), update.requiredAction(), archive.requiredAction()))
                .containsOnly("core.role.manage");
        assertThat(create.requiresEmployeeProfile()).isFalse();
        assertThat(update.requiresEmployeeProfile()).isFalse();
        assertThat(archive.requiresEmployeeProfile()).isFalse();
    }

    @Test
    @DisplayName("create from a copy: clone, then update with the copy less the removed action; result holds the code")
    void createFromCopy() throws Exception {
        UUID newId = UUID.randomUUID();
        when(service.clone(eq(officer.getId()), any()))
                .thenReturn(response(
                        newId,
                        "junior-payroll",
                        "Junior payroll",
                        List.of("payroll.run.read", "payroll.run.view_amounts", "payroll.salary.manage")));
        JsonNode p = payload("{\"name\":\"Junior payroll\",\"copyFrom\":\"payroll-officer\",\"add\":[],"
                + "\"remove\":[\"payroll.run.view_amounts\"]}");

        JsonNode result = create.execute(ctx, p);

        assertThat(result.toString()).isEqualTo("{\"code\":\"junior-payroll\"}");
        InOrder order = inOrder(service);
        order.verify(service).clone(officer.getId(), new RoleCloneRequest("Junior payroll"));
        ArgumentCaptor<RoleUpdateRequest> sent = ArgumentCaptor.forClass(RoleUpdateRequest.class);
        order.verify(service).update(eq(newId), sent.capture());
        assertThat(sent.getValue().actionCodes())
                .containsExactlyInAnyOrder("payroll.run.read", "payroll.salary.manage");

        AiActionDescription card = create.describe(ctx, p);
        assertThat(card.summary()).isEqualTo("Create the role Junior payroll, copied from Payroll officer");
        assertThat(card.fields())
                .contains(new AiActionField("Copied from", "Payroll officer"))
                .contains(new AiActionField("Removes", "View pay run amounts"));
    }

    @Test
    @DisplayName("create without a copy calls create with the action codes")
    void createPlain() throws Exception {
        when(service.create(any())).thenReturn(response(UUID.randomUUID(), "pay-desk", "Pay desk", List.of()));
        create.execute(ctx, payload("{\"name\":\"Pay desk\",\"add\":[\"payroll.run.read\"],\"remove\":[]}"));
        verify(service).create(new RoleCreateRequest(null, "Pay desk", List.of("payroll.run.read")));
        verify(service, never()).clone(any(), any());
    }

    @Test
    @DisplayName("ActionNotHeldException at Confirm ends FAILED naming the missing permission in words")
    void notHeldAtConfirm() throws Exception {
        when(service.create(any())).thenThrow(new RoleService.ActionNotHeldException(List.of("payroll.salary.manage")));
        assertThatThrownBy(() -> create.execute(
                        ctx, payload("{\"name\":\"Pay desk\",\"add\":[\"payroll.salary.manage\"],\"remove\":[]}")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("You do not hold: Manage employee salaries");

        List<RoleAction> hrHolds = List.of(held("core.role.read"));
        when(roleActions.findByTenantIdAndRoleId(tenantId, hr.getId())).thenReturn(hrHolds);
        when(service.update(any(), any()))
                .thenThrow(new RoleService.ActionNotHeldException(List.of("payroll.salary.manage")));
        assertThatThrownBy(() -> update.execute(
                        ctx, payload("{\"role\":\"hr\",\"add\":[\"payroll.salary.manage\"],\"remove\":[]}")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Manage employee salaries");
    }

    @Test
    @DisplayName("the copied-from role archived before Confirm ends FAILED: no longer there")
    void sourceGone() throws Exception {
        role("payroll-officer", "Payroll officer", false, true);
        assertThatThrownBy(() -> create.execute(
                        ctx, payload("{\"name\":\"J\",\"copyFrom\":\"payroll-officer\",\"add\":[],\"remove\":[]}")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The role Payroll officer is no longer there.");
        verify(service, never()).clone(any(), any());
    }

    @Test
    @DisplayName("update: the role's actions at Confirm plus add less remove; the card shows holders")
    void updateRole() throws Exception {
        List<RoleAction> hrHolds = List.of(held("core.role.read"), held("payroll.run.view_amounts"));
        when(roleActions.findByTenantIdAndRoleId(tenantId, hr.getId())).thenReturn(hrHolds);
        JsonNode p = payload("{\"role\":\"hr\",\"name\":\"People team\",\"add\":[\"payroll.run.read\"],"
                + "\"remove\":[\"payroll.run.view_amounts\"]}");

        assertThat(update.execute(ctx, p).toString()).isEqualTo("{\"code\":\"hr\"}");
        ArgumentCaptor<RoleUpdateRequest> sent = ArgumentCaptor.forClass(RoleUpdateRequest.class);
        verify(service).update(eq(hr.getId()), sent.capture());
        assertThat(sent.getValue().name()).isEqualTo("People team");
        assertThat(sent.getValue().actionCodes()).containsExactlyInAnyOrder("core.role.read", "payroll.run.read");

        when(holders.countByTenantIdAndRoleId(tenantId, hr.getId())).thenReturn(12L);
        AiActionDescription card = update.describe(ctx, p);
        assertThat(card.summary()).isEqualTo("Change the role HR");
        assertThat(card.fields())
                .contains(new AiActionField("New name", "People team"))
                .contains(new AiActionField("Adds", "View payroll runs"))
                .contains(new AiActionField("Removes", "View pay run amounts"))
                .contains(new AiActionField(
                        "People holding it", "12 people hold this role. They get the change at their next page load."));
    }

    @Test
    @DisplayName("update or archive of a locked role, or of one archived meanwhile, ends FAILED")
    void refusedAtConfirm() throws Exception {
        assertThatThrownBy(() -> update.execute(ctx, payload("{\"role\":\"tenant-admin\",\"add\":[],\"remove\":[]}")))
                .hasMessage("This role is locked.");
        assertThatThrownBy(() -> archive.execute(ctx, payload("{\"role\":\"tenant-admin\"}")))
                .hasMessage("This role is locked.");
        role("hr", "HR", false, true);
        assertThatThrownBy(() -> update.execute(ctx, payload("{\"role\":\"hr\",\"add\":[],\"remove\":[]}")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The role HR is no longer there.");
        assertThatThrownBy(() -> archive.execute(ctx, payload("{\"role\":\"gone\"}")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The role gone is no longer there.");
        verify(service, never()).update(any(), any());
        verify(service, never()).delete(any());
    }

    @Test
    @DisplayName("archive: two holders says archived, 2 people keep it; Confirm calls delete")
    void archiveHeld() throws Exception {
        when(holders.countByTenantIdAndRoleId(tenantId, hr.getId())).thenReturn(2L);
        JsonNode p = payload("{\"role\":\"hr\"}");
        AiActionDescription card = archive.describe(ctx, p);
        assertThat(card.summary()).isEqualTo("Archive the role HR");
        assertThat(card.fields().get(1).value()).startsWith("Archived, 2 people keep it");

        assertThat(archive.execute(ctx, p).toString()).isEqualTo("{\"code\":\"hr\",\"outcome\":\"archived\"}");
        verify(service).delete(hr.getId());

        when(holders.countByTenantIdAndRoleId(tenantId, hr.getId())).thenReturn(0L);
        assertThat(archive.describe(ctx, p).fields().get(1).value()).isEqualTo("Deleted, nobody holds it.");
        assertThat(tenantAdmin.isSystem()).isTrue();
    }

    @Test
    @DisplayName("a service refusal other than the known ones passes through unchanged")
    void otherErrors() {
        RuntimeException other = new RuntimeException("boom");
        assertThat(RoleToolProvider.refusal(other, java.util.Map.of(), "x")).isSameAs(other);
        assertThat(RoleToolProvider.refusal(
                                new RoleService.SystemRoleException("hr", "edited"), java.util.Map.of(), "x")
                        .getMessage())
                .isEqualTo("This role is locked.");
    }
}
