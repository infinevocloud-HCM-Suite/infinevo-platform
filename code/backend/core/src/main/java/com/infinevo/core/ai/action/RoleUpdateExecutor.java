package com.infinevo.core.ai.action;

import static com.infinevo.core.ai.action.RoleToolProvider.ADD;
import static com.infinevo.core.ai.action.RoleToolProvider.NAME;
import static com.infinevo.core.ai.action.RoleToolProvider.REMOVE;
import static com.infinevo.core.ai.action.RoleToolProvider.ROLE;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.infinevo.core.ai.AiActionField;
import com.infinevo.core.ai.AiToolContext;
import com.infinevo.core.authz.ActionRepository;
import com.infinevo.core.authz.Role;
import com.infinevo.core.authz.RoleAction;
import com.infinevo.core.authz.RoleActionRepository;
import com.infinevo.core.authz.RoleRepository;
import com.infinevo.core.authz.RoleService;
import com.infinevo.core.authz.RoleUpdateRequest;
import com.infinevo.core.authz.UserRoleRepository;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Changes the role {@code core.propose_role_update} proposed (W-126.6). The role is found again by code at Confirm;
 * the complete action list {@link RoleService#update} needs is the role's actions at Confirm plus {@code add} less
 * {@code remove}, so a change made on the Roles screen in between is kept. A role archived or locked in between ends
 * {@code FAILED}; the escalation guard is the service's.
 */
@Component
public class RoleUpdateExecutor implements AiActionExecutor {

    public static final String ACTION_CODE = "core.role.update";

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final RoleService roleService;
    private final RoleRepository roles;
    private final RoleActionRepository roleActions;
    private final UserRoleRepository holders;
    private final ActionRepository catalogue;

    public RoleUpdateExecutor(
            RoleService roleService,
            RoleRepository roles,
            RoleActionRepository roleActions,
            UserRoleRepository holders,
            ActionRepository catalogue) {
        this.roleService = Objects.requireNonNull(roleService, "roleService must not be null");
        this.roles = Objects.requireNonNull(roles, "roles must not be null");
        this.roleActions = Objects.requireNonNull(roleActions, "roleActions must not be null");
        this.holders = Objects.requireNonNull(holders, "holders must not be null");
        this.catalogue = Objects.requireNonNull(catalogue, "catalogue must not be null");
    }

    @Override
    public String actionCode() {
        return ACTION_CODE;
    }

    @Override
    public String requiredAction() {
        return RoleToolProvider.ROLE_MANAGE;
    }

    /** Company set-up: an administrator need not be an employee. */
    @Override
    public boolean requiresEmployeeProfile() {
        return false;
    }

    @Override
    public AiActionDescription describe(AiToolContext ctx, JsonNode payload) {
        Map<String, String> names = RoleToolProvider.permissionNames(catalogue);
        String code = OrgMasterCreateExecutor.text(payload, ROLE);
        String rename = OrgMasterCreateExecutor.text(payload, NAME);
        Optional<Role> role = roles.findByTenantIdAndCode(ctx.tenantId(), code);
        String shown = role.map(Role::getName).orElse(code);
        List<AiActionField> fields = new ArrayList<>();
        fields.add(new AiActionField("Role", shown));
        if (rename != null) {
            fields.add(new AiActionField("New name", rename));
        }
        RoleToolProvider.namesOf(RoleToolProvider.list(payload, ADD), names)
                .forEach(n -> fields.add(new AiActionField("Adds", n)));
        RoleToolProvider.namesOf(RoleToolProvider.list(payload, REMOVE), names)
                .forEach(n -> fields.add(new AiActionField("Removes", n)));
        long count = role.map(r -> holders.countByTenantIdAndRoleId(ctx.tenantId(), r.getId()))
                .orElse(0L);
        fields.add(new AiActionField("People holding it", RoleToolProvider.holdersLine(count)));
        return new AiActionDescription("Change the role " + shown, fields);
    }

    @Override
    public JsonNode execute(AiToolContext ctx, JsonNode payload) {
        String code = OrgMasterCreateExecutor.text(payload, ROLE);
        Optional<Role> found = roles.findByTenantIdAndCode(ctx.tenantId(), code);
        String shown = found.map(Role::getName).orElse(code);
        Role role = found.filter(r -> !r.isArchived())
                .orElseThrow(() -> new IllegalStateException(RoleToolProvider.gone(shown)));
        if (RoleToolProvider.locked(role)) {
            throw new IllegalStateException(RoleToolProvider.LOCKED);
        }
        String rename = OrgMasterCreateExecutor.text(payload, NAME);
        Set<String> after = new LinkedHashSet<>();
        for (RoleAction ra : roleActions.findByTenantIdAndRoleId(ctx.tenantId(), role.getId())) {
            after.add(ra.getActionCode());
        }
        after.addAll(RoleToolProvider.list(payload, ADD));
        after.removeAll(RoleToolProvider.list(payload, REMOVE));
        try {
            roleService.update(
                    role.getId(), new RoleUpdateRequest(rename == null ? role.getName() : rename, List.copyOf(after)));
        } catch (RuntimeException e) {
            throw RoleToolProvider.refusal(e, RoleToolProvider.permissionNames(catalogue), shown);
        }
        return NODES.objectNode().put("code", role.getCode());
    }
}
