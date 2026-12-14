package com.infinevo.core.ai.action;

import static com.infinevo.core.ai.action.RoleToolProvider.ADD;
import static com.infinevo.core.ai.action.RoleToolProvider.COPY_FROM;
import static com.infinevo.core.ai.action.RoleToolProvider.NAME;
import static com.infinevo.core.ai.action.RoleToolProvider.REMOVE;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.infinevo.core.ai.AiActionField;
import com.infinevo.core.ai.AiToolContext;
import com.infinevo.core.authz.ActionRepository;
import com.infinevo.core.authz.Role;
import com.infinevo.core.authz.RoleCloneRequest;
import com.infinevo.core.authz.RoleCreateRequest;
import com.infinevo.core.authz.RoleRepository;
import com.infinevo.core.authz.RoleResponse;
import com.infinevo.core.authz.RoleService;
import com.infinevo.core.authz.RoleUpdateRequest;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Creates the role {@code core.propose_role_create} proposed (W-126.6). Without {@code copyFrom}, Confirm calls
 * {@link RoleService#create}; with it, {@link RoleService#clone} and then {@link RoleService#update} with the copy's
 * actions plus {@code add} less {@code remove} — both inside the one Confirm transaction, so a refused update leaves no
 * half-made role. The source is found again by code at Confirm; one archived in between ends {@code FAILED}. The
 * escalation guard is the service's.
 */
@Component
public class RoleCreateExecutor implements AiActionExecutor {

    public static final String ACTION_CODE = "core.role.create";

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final RoleService roleService;
    private final RoleRepository roles;
    private final ActionRepository catalogue;

    public RoleCreateExecutor(RoleService roleService, RoleRepository roles, ActionRepository catalogue) {
        this.roleService = Objects.requireNonNull(roleService, "roleService must not be null");
        this.roles = Objects.requireNonNull(roles, "roles must not be null");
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
        String name = OrgMasterCreateExecutor.text(payload, NAME);
        String from = OrgMasterCreateExecutor.text(payload, COPY_FROM);
        List<AiActionField> fields = new ArrayList<>();
        fields.add(new AiActionField("Name", name));
        String fromName = null;
        if (from != null) {
            fromName = roles.findByTenantIdAndCode(ctx.tenantId(), from)
                    .map(Role::getName)
                    .orElse(from);
            fields.add(new AiActionField("Copied from", fromName));
        }
        List<String> add = RoleToolProvider.list(payload, ADD);
        List<String> remove = RoleToolProvider.list(payload, REMOVE);
        String addLabel = from == null ? "Permission" : "Adds";
        RoleToolProvider.namesOf(add, names).forEach(n -> fields.add(new AiActionField(addLabel, n)));
        RoleToolProvider.namesOf(remove, names).forEach(n -> fields.add(new AiActionField("Removes", n)));
        if (from == null && add.isEmpty()) {
            fields.add(new AiActionField("Permissions", "(none)"));
        }
        fields.add(new AiActionField("People holding it", "Nobody yet. Give it to people on the Users screen."));
        String summary = "Create the role " + name + (fromName == null ? "" : ", copied from " + fromName);
        return new AiActionDescription(summary, fields);
    }

    @Override
    public JsonNode execute(AiToolContext ctx, JsonNode payload) {
        String name = OrgMasterCreateExecutor.text(payload, NAME);
        String from = OrgMasterCreateExecutor.text(payload, COPY_FROM);
        List<String> add = RoleToolProvider.list(payload, ADD);
        List<String> remove = RoleToolProvider.list(payload, REMOVE);
        String code;
        try {
            if (from == null) {
                code = roleService
                        .create(new RoleCreateRequest(null, name, add))
                        .code();
            } else {
                Optional<Role> source = roles.findByTenantIdAndCode(ctx.tenantId(), from);
                String shown = source.map(Role::getName).orElse(from);
                Role found = source.filter(r -> !r.isArchived() && !RoleToolProvider.PLATFORM_ADMIN.equals(r.getCode()))
                        .orElseThrow(() -> new IllegalStateException(RoleToolProvider.gone(shown)));
                RoleResponse copy;
                try {
                    copy = roleService.clone(found.getId(), new RoleCloneRequest(name));
                } catch (RoleService.NotFoundException e) {
                    throw new IllegalStateException(RoleToolProvider.gone(shown));
                }
                if (!add.isEmpty() || !remove.isEmpty()) {
                    Set<String> after = new LinkedHashSet<>(copy.actionCodes());
                    after.addAll(add);
                    after.removeAll(remove);
                    roleService.update(copy.id(), new RoleUpdateRequest(name, List.copyOf(after)));
                }
                code = copy.code();
            }
        } catch (RuntimeException e) {
            throw RoleToolProvider.refusal(e, RoleToolProvider.permissionNames(catalogue), name);
        }
        return NODES.objectNode().put("code", code);
    }
}
