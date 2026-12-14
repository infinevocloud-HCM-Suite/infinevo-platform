package com.infinevo.core.ai.action;

import static com.infinevo.core.ai.action.RoleToolProvider.ROLE;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.infinevo.core.ai.AiActionField;
import com.infinevo.core.ai.AiToolContext;
import com.infinevo.core.authz.ActionRepository;
import com.infinevo.core.authz.Role;
import com.infinevo.core.authz.RoleRepository;
import com.infinevo.core.authz.RoleService;
import com.infinevo.core.authz.UserRoleRepository;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Removes the role {@code core.propose_role_archive} proposed (W-126.6) through {@link RoleService#delete}: deleted
 * when nobody holds it, archived (W-126.1 soft delete) when people do, and they keep it. The role is found again by
 * code at Confirm; one archived or locked in between ends {@code FAILED}.
 */
@Component
public class RoleArchiveExecutor implements AiActionExecutor {

    public static final String ACTION_CODE = "core.role.archive";

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final RoleService roleService;
    private final RoleRepository roles;
    private final UserRoleRepository holders;
    private final ActionRepository catalogue;

    public RoleArchiveExecutor(
            RoleService roleService, RoleRepository roles, UserRoleRepository holders, ActionRepository catalogue) {
        this.roleService = Objects.requireNonNull(roleService, "roleService must not be null");
        this.roles = Objects.requireNonNull(roles, "roles must not be null");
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
        String code = OrgMasterCreateExecutor.text(payload, ROLE);
        Optional<Role> role = roles.findByTenantIdAndCode(ctx.tenantId(), code);
        String shown = role.map(Role::getName).orElse(code);
        long count = role.map(r -> holders.countByTenantIdAndRoleId(ctx.tenantId(), r.getId()))
                .orElse(0L);
        return new AiActionDescription(
                (count == 0 ? "Delete the role " : "Archive the role ") + shown,
                List.of(new AiActionField("Role", shown), new AiActionField("What happens", outcome(count))));
    }

    /** "Deleted, nobody holds it." or "Archived, 2 people keep it." */
    static String outcome(long count) {
        if (count == 0) {
            return "Deleted, nobody holds it.";
        }
        return "Archived, " + (count == 1 ? "1 person keeps" : count + " people keep")
                + " it. It can no longer be given to anyone new.";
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
        long count = holders.countByTenantIdAndRoleId(ctx.tenantId(), role.getId());
        try {
            roleService.delete(role.getId());
        } catch (RuntimeException e) {
            throw RoleToolProvider.refusal(e, RoleToolProvider.permissionNames(catalogue), shown);
        }
        return NODES.objectNode().put("code", role.getCode()).put("outcome", count == 0 ? "deleted" : "archived");
    }
}
