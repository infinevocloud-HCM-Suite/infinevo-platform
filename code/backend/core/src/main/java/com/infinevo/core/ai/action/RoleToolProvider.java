package com.infinevo.core.ai.action;

import static com.infinevo.core.ai.AiToolInputs.rejectUnknown;
import static com.infinevo.core.ai.AiToolInputs.schema;
import static com.infinevo.core.ai.action.OrgMasterActionToolProvider.given;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.infinevo.core.ai.AiActionField;
import com.infinevo.core.ai.AiProposedAction;
import com.infinevo.core.ai.AiTool;
import com.infinevo.core.ai.AiToolContext;
import com.infinevo.core.ai.AiToolInputs.BadInput;
import com.infinevo.core.ai.AiToolProvider;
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
import com.infinevo.shared.identity.UserAccountRepository;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * W-126.6: the AI helper's role tools. {@code core.list_roles} reads the company's roles with their permissions as
 * names; {@code core.propose_role_create}, {@code core.propose_role_update} and {@code core.propose_role_archive}
 * propose a change that runs only at Confirm ({@link RoleCreateExecutor}, {@link RoleUpdateExecutor},
 * {@link RoleArchiveExecutor}). Roles are named by name or code and permissions by their catalogue name; the payload
 * holds role codes and action codes, never ids. The escalation guard is {@code RoleServiceImpl}'s; the check here only
 * refuses early, with the same answer, what Confirm would refuse.
 */
@Component
public class RoleToolProvider implements AiToolProvider {

    static final String LIST = "core.list_roles";
    static final String PROPOSE_CREATE = "core.propose_role_create";
    static final String PROPOSE_UPDATE = "core.propose_role_update";
    static final String PROPOSE_ARCHIVE = "core.propose_role_archive";
    static final String ROLE_READ = "core.role.read";
    static final String ROLE_MANAGE = "core.role.manage";

    /** Payload fields. */
    static final String NAME = "name";

    static final String ROLE = "role";
    static final String COPY_FROM = "copyFrom";
    static final String ADD = "add";
    static final String REMOVE = "remove";

    static final String PLATFORM_ADMIN = RoleService.PLATFORM_ADMIN;
    /**
     * Held by Infinevo staff only, so never offered: the set {@code RoleServiceImpl.PLATFORM_ONLY_ACTIONS} refuses in
     * a customer role ({@code core/authz/RoleServiceImpl.java:101}).
     */
    static final Set<String> PLATFORM_ONLY = Set.of("core.tenant.provision", "core.tenant.impersonate");

    static final String LOCKED = "This role is locked.";
    static final String NOT_HELD = "You can only give permissions you hold yourself. You do not hold: ";
    static final int MAX_NAME = 128;
    static final int MAX_PERMISSIONS = 60;
    static final int MAX_CHOICES = 10;

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final RoleRepository roles;
    private final RoleActionRepository roleActions;
    private final UserRoleRepository holders;
    private final ActionRepository catalogue;
    private final RoleService roleService;
    private final UserAccountRepository accounts;
    private final PermissionService permissions;
    private final AiActionProposals proposals;
    private final TransactionOperations tx;
    private final List<AiTool> tools;

    @Autowired
    public RoleToolProvider(
            RoleRepository roles,
            RoleActionRepository roleActions,
            UserRoleRepository holders,
            ActionRepository catalogue,
            RoleService roleService,
            UserAccountRepository accounts,
            PermissionService permissions,
            AiActionProposals proposals,
            PlatformTransactionManager transactionManager) {
        this(
                roles,
                roleActions,
                holders,
                catalogue,
                roleService,
                accounts,
                permissions,
                proposals,
                (TransactionOperations) new TransactionTemplate(transactionManager));
    }

    RoleToolProvider(
            RoleRepository roles,
            RoleActionRepository roleActions,
            UserRoleRepository holders,
            ActionRepository catalogue,
            RoleService roleService,
            UserAccountRepository accounts,
            PermissionService permissions,
            AiActionProposals proposals,
            TransactionOperations tx) {
        this.roles = Objects.requireNonNull(roles, "roles must not be null");
        this.roleActions = Objects.requireNonNull(roleActions, "roleActions must not be null");
        this.holders = Objects.requireNonNull(holders, "holders must not be null");
        this.catalogue = Objects.requireNonNull(catalogue, "catalogue must not be null");
        this.roleService = Objects.requireNonNull(roleService, "roleService must not be null");
        this.accounts = Objects.requireNonNull(accounts, "accounts must not be null");
        this.permissions = Objects.requireNonNull(permissions, "permissions must not be null");
        this.proposals = Objects.requireNonNull(proposals, "proposals must not be null");
        this.tx = Objects.requireNonNull(tx, "tx must not be null");
        this.tools = List.of(new ListRoles(), new ProposeCreate(), new ProposeUpdate(), new ProposeArchive());
    }

    @Override
    public List<AiTool> tools() {
        return tools;
    }

    // ---- core.list_roles ----

    private final class ListRoles extends RoleTool {

        ListRoles() {
            super(
                    LIST,
                    ROLE_READ,
                    "The company's roles: for each its name, code, whether it is locked, how many people hold it and"
                            + " its permissions by name. Give role (a name or code) for one role only. Archived roles"
                            + " are left out unless includeArchived is true.",
                    props(
                            "role",
                            text("Optional: one role's name or code, for example Payroll officer."),
                            "includeArchived",
                            NODES.objectNode()
                                    .put("type", "boolean")
                                    .put("description", "Also list archived roles. Default false.")));
        }

        @Override
        AiToolResult run(AiToolContext ctx, JsonNode args) {
            String wanted = given(args, "role");
            JsonNode archivedFlag = args.get("includeArchived");
            if (archivedFlag != null && !archivedFlag.isNull() && !archivedFlag.isBoolean()) {
                throw new BadInput("includeArchived must be true or false");
            }
            boolean includeArchived = archivedFlag != null && archivedFlag.asBoolean(false);
            ObjectNode out = Objects.requireNonNull(tx.execute(s -> {
                List<Role> found = (includeArchived
                                ? roles.findByTenantIdOrderByCodeAsc(ctx.tenantId())
                                : roles.findByTenantIdAndArchivedAtIsNullOrderByCodeAsc(ctx.tenantId()))
                        .stream()
                                .filter(r -> !PLATFORM_ADMIN.equals(r.getCode()))
                                .toList();
                if (wanted != null) {
                    found = List.of(findRole(found, wanted));
                }
                return listing(ctx.tenantId(), found);
            }));
            return AiToolResult.success(out);
        }
    }

    private ObjectNode listing(UUID tenantId, List<Role> found) {
        Map<String, String> names = permissionNames(catalogue);
        List<UUID> ids = found.stream().map(Role::getId).toList();
        Map<UUID, Set<String>> held = new HashMap<>();
        Map<UUID, Long> counts = new HashMap<>();
        if (!ids.isEmpty()) {
            for (RoleAction ra : roleActions.findByTenantIdAndRoleIdIn(tenantId, ids)) {
                held.computeIfAbsent(ra.getRoleId(), k -> new TreeSet<>()).add(ra.getActionCode());
            }
            for (Object[] row : holders.countHoldersByRoleIds(tenantId, ids)) {
                counts.put((UUID) row[0], ((Number) row[1]).longValue());
            }
        }
        ObjectNode out = NODES.objectNode();
        ArrayNode list = out.putArray("roles");
        for (Role role : found) {
            ObjectNode row = list.addObject();
            row.set("name", AiUntrustedText.wrap(role.getName()));
            row.put("code", role.getCode());
            row.put("locked", locked(role));
            if (role.isArchived()) {
                row.put("archived", true);
            }
            row.put("holders", counts.getOrDefault(role.getId(), 0L));
            ArrayNode perms = row.putArray("permissions");
            namesOf(held.getOrDefault(role.getId(), Set.of()), names).forEach(perms::add);
        }
        return out;
    }

    // ---- core.propose_role_create ----

    private final class ProposeCreate extends RoleTool {

        ProposeCreate() {
            super(
                    PROPOSE_CREATE,
                    ROLE_MANAGE,
                    "Proposes a new role. Name the permissions in words, as core.list_roles shows them. With copyFrom"
                            + " the new role starts with that role's permissions; add and remove change the copy."
                            + " Nothing is saved: the user sees a card and must press Confirm.",
                    props(
                            NAME,
                            text("The new role's name, for example Junior payroll."),
                            COPY_FROM,
                            text("Optional: the name or code of a role to copy."),
                            ADD,
                            names("Permission names to give the role."),
                            REMOVE,
                            names("With copyFrom only: permission names to leave out of the copy.")),
                    NAME);
        }

        @Override
        AiToolResult run(AiToolContext ctx, JsonNode args) {
            String name = roleName(given(args, NAME));
            String from = given(args, COPY_FROM);
            List<String> addWords = words(args, ADD);
            List<String> removeWords = words(args, REMOVE);
            if (from == null && !removeWords.isEmpty()) {
                throw new BadInput("remove is only for a role copied from another one. Use copyFrom, or leave it out.");
            }
            AiProposedAction card = tx.execute(s -> {
                List<Role> all = roles.findByTenantIdOrderByCodeAsc(ctx.tenantId());
                List<Role> active = all.stream().filter(r -> !r.isArchived()).toList();
                requireNewName(all, name, null);
                if (from == null && roles.existsByTenantIdAndCode(ctx.tenantId(), codeOf(name))) {
                    throw new BadInput("A role with that name already exists. Pick another name.");
                }
                List<Action> actions = offered(catalogue);
                Set<String> base = new LinkedHashSet<>();
                Role source = null;
                if (from != null) {
                    source = findRole(active, from);
                    if (PLATFORM_ADMIN.equals(source.getCode())) {
                        throw new BadInput("That role cannot be copied.");
                    }
                    base.addAll(actionsOf(ctx.tenantId(), source));
                }
                Set<String> add = matchAll(actions, addWords);
                add.removeAll(base);
                Set<String> remove = matchAll(actions, removeWords);
                remove.retainAll(base);
                Set<String> needed = new LinkedHashSet<>(base);
                needed.addAll(add);
                requireHeld(ctx, needed);
                ObjectNode payload = NODES.objectNode().put(NAME, name);
                if (source != null) {
                    payload.put(COPY_FROM, source.getCode());
                }
                payload.set(ADD, array(add));
                payload.set(REMOVE, array(remove));
                return proposals.propose(ctx, RoleCreateExecutor.ACTION_CODE, payload);
            });
            return AiToolResult.success(answer(Objects.requireNonNull(card, "card")));
        }
    }

    // ---- core.propose_role_update ----

    private final class ProposeUpdate extends RoleTool {

        ProposeUpdate() {
            super(
                    PROPOSE_UPDATE,
                    ROLE_MANAGE,
                    "Proposes changing a role: give it permissions (add), take them away (remove), or rename it"
                            + " (name). Name permissions in words, as core.list_roles shows them. Locked roles cannot"
                            + " be changed. Nothing is saved: the user sees a card and must press Confirm.",
                    props(
                            ROLE,
                            text("The role's name or code."),
                            NAME,
                            text("Optional: a new name."),
                            ADD,
                            names("Permission names to give the role."),
                            REMOVE,
                            names("Permission names to take away from the role.")),
                    ROLE);
        }

        @Override
        AiToolResult run(AiToolContext ctx, JsonNode args) {
            String wanted = given(args, ROLE);
            if (wanted == null) {
                throw new BadInput("role is required. Ask the user which role.");
            }
            String rawName = given(args, NAME);
            String newName = rawName == null ? null : roleName(rawName);
            List<String> addWords = words(args, ADD);
            List<String> removeWords = words(args, REMOVE);
            AiProposedAction card = tx.execute(s -> {
                List<Role> all = roles.findByTenantIdOrderByCodeAsc(ctx.tenantId());
                Role role = findRole(all.stream().filter(r -> !r.isArchived()).toList(), wanted);
                if (locked(role)) {
                    throw new BadInput(LOCKED);
                }
                String rename = newName != null && !newName.equals(role.getName()) ? newName : null;
                if (rename != null) {
                    requireNewName(all, rename, role);
                }
                List<Action> actions = offered(catalogue);
                Set<String> current = actionsOf(ctx.tenantId(), role);
                Set<String> add = matchAll(actions, addWords);
                add.removeAll(current);
                Set<String> remove = matchAll(actions, removeWords);
                remove.retainAll(current);
                if (add.isEmpty() && remove.isEmpty() && rename == null) {
                    throw new BadInput("Nothing to change: the role already has those permissions and that name.");
                }
                Set<String> after = new LinkedHashSet<>(current);
                after.addAll(add);
                after.removeAll(remove);
                requireHeld(ctx, after);
                ObjectNode payload = NODES.objectNode().put(ROLE, role.getCode());
                if (rename != null) {
                    payload.put(NAME, rename);
                }
                payload.set(ADD, array(add));
                payload.set(REMOVE, array(remove));
                return proposals.propose(ctx, RoleUpdateExecutor.ACTION_CODE, payload);
            });
            return AiToolResult.success(answer(Objects.requireNonNull(card, "card")));
        }
    }

    // ---- core.propose_role_archive ----

    private final class ProposeArchive extends RoleTool {

        ProposeArchive() {
            super(
                    PROPOSE_ARCHIVE,
                    ROLE_MANAGE,
                    "Proposes removing a role. A role nobody holds is deleted; a role people hold is archived and they"
                            + " keep it. Locked roles cannot be removed. Nothing changes until the user presses"
                            + " Confirm.",
                    props(ROLE, text("The role's name or code.")),
                    ROLE);
        }

        @Override
        AiToolResult run(AiToolContext ctx, JsonNode args) {
            String wanted = given(args, ROLE);
            if (wanted == null) {
                throw new BadInput("role is required. Ask the user which role.");
            }
            AiProposedAction card = tx.execute(s -> {
                Role role = findRole(roles.findByTenantIdAndArchivedAtIsNullOrderByCodeAsc(ctx.tenantId()), wanted);
                if (locked(role)) {
                    throw new BadInput(LOCKED);
                }
                return proposals.propose(
                        ctx, RoleArchiveExecutor.ACTION_CODE, NODES.objectNode().put(ROLE, role.getCode()));
            });
            return AiToolResult.success(answer(Objects.requireNonNull(card, "card")));
        }
    }

    // ---- shared by the four tools ----

    private abstract static class RoleTool implements AiTool {

        private final String name;
        private final String action;
        private final String description;
        private final ObjectNode inputSchema;

        RoleTool(String name, String action, String description, Map<String, ObjectNode> props, String... required) {
            this.name = name;
            this.action = action;
            this.description = description;
            this.inputSchema = schema(props, required);
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public String description() {
            return description;
        }

        @Override
        public JsonNode inputSchema() {
            return inputSchema.deepCopy();
        }

        @Override
        public String requiredAction() {
            return action;
        }

        abstract AiToolResult run(AiToolContext ctx, JsonNode args);

        @Override
        public AiToolResult execute(AiToolContext ctx, JsonNode input) {
            JsonNode args = input == null || input.isNull() ? NODES.objectNode() : input;
            try {
                if (!args.isObject()) {
                    throw new BadInput("input must be a JSON object");
                }
                rejectUnknown(args, inputSchema.path("properties"));
                return run(ctx, args);
            } catch (BadInput e) {
                return AiToolResult.failure(e.getMessage());
            } catch (IllegalArgumentException | IllegalStateException e) {
                return AiToolResult.failure(
                        e.getMessage() != null && e.getMessage().contains("already proposed")
                                ? "One step at a time. Ask the user about the next one."
                                : e.getMessage());
            }
        }
    }

    /**
     * Refuses, before anything is proposed, a permission the caller does not hold, naming each one. A tenant
     * administrator passes, as in {@code RoleServiceImpl.requireCallerHoldsActions}, which checks again at Confirm.
     */
    private void requireHeld(AiToolContext ctx, Set<String> needed) {
        Set<String> missing = new TreeSet<>(needed);
        missing.removeAll(permissions.currentActions());
        if (missing.isEmpty() || callerIsTenantAdmin(ctx)) {
            return;
        }
        throw new BadInput(NOT_HELD + String.join(", ", namesOf(missing, permissionNames(catalogue)))
                + ". Ask someone who holds them, or leave them out.");
    }

    private boolean callerIsTenantAdmin(AiToolContext ctx) {
        return accounts.findByTenantIdAndKeycloakUserId(ctx.tenantId(), ctx.userId())
                .map(a -> roleService.holdsTenantAdmin(a.getId()))
                .orElse(false);
    }

    private Set<String> actionsOf(UUID tenantId, Role role) {
        return roleActions.findByTenantIdAndRoleId(tenantId, role.getId()).stream()
                .map(RoleAction::getActionCode)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /** Refuses a name another role already has, any case. */
    private static void requireNewName(List<Role> all, String name, Role self) {
        boolean taken = all.stream()
                .filter(r -> self == null || !r.getCode().equals(self.getCode()))
                .anyMatch(r -> r.getName() != null && r.getName().trim().equalsIgnoreCase(name));
        if (taken) {
            throw new BadInput("A role with that name already exists. Pick another name.");
        }
    }

    private static String roleName(String raw) {
        if (raw == null) {
            throw new BadInput("name is required. Ask the user what to call the role.");
        }
        if (raw.length() > MAX_NAME) {
            throw new BadInput("name must be at most " + MAX_NAME + " characters");
        }
        if (codeOf(raw).isEmpty()) {
            throw new BadInput("name must contain letters or digits");
        }
        return raw;
    }

    /** The code the service derives from a name: lower-case kebab ({@code RoleServiceImpl.deriveCode}). */
    static String codeOf(String name) {
        String derived =
                name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        return derived.length() > 64 ? derived.substring(0, 64).replaceAll("-+$", "") : derived;
    }

    private static List<String> words(JsonNode args, String field) {
        JsonNode node = args.get(field);
        List<String> out = new ArrayList<>();
        if (node == null || node.isNull()) {
            return out;
        }
        if (!node.isArray() || node.size() > MAX_PERMISSIONS) {
            throw new BadInput(field + " must be a list of at most " + MAX_PERMISSIONS + " permission names");
        }
        for (JsonNode n : node) {
            if (!n.isTextual() || n.asText().isBlank()) {
                throw new BadInput("each permission in " + field + " must be a name");
            }
            out.add(n.asText().trim());
        }
        return out;
    }

    private static Set<String> matchAll(List<Action> actions, List<String> words) {
        Set<String> out = new LinkedHashSet<>();
        for (String w : words) {
            out.add(matchPermission(actions, w));
        }
        return out;
    }

    /**
     * The one catalogue action with this name or code, any case; failing that, the one whose name holds every word
     * given ("Manage salaries" is "Manage employee salaries"). None, or more than one, is refused with the choices, so
     * the model asks rather than guesses.
     */
    static String matchPermission(List<Action> actions, String wanted) {
        String w = wanted.trim();
        List<Action> exact = actions.stream()
                .filter(a -> a.getCode().equalsIgnoreCase(w)
                        || (a.getName() != null && a.getName().trim().equalsIgnoreCase(w)))
                .toList();
        if (exact.size() == 1) {
            return exact.get(0).getCode();
        }
        if (exact.size() > 1) {
            throw ambiguous(w, exact);
        }
        Set<String> asked = tokens(w);
        List<Action> partial = asked.isEmpty()
                ? List.of()
                : actions.stream()
                        .filter(a -> tokens(a.getName()).containsAll(asked))
                        .toList();
        if (partial.size() == 1) {
            return partial.get(0).getCode();
        }
        if (partial.size() > 1) {
            throw ambiguous(w, partial);
        }
        List<String> close = actions.stream()
                .filter(a -> shared(asked, a) > 0)
                .sorted(Comparator.comparingInt((Action a) -> -shared(asked, a)).thenComparing(Action::getName))
                .limit(MAX_CHOICES)
                .map(Action::getName)
                .toList();
        throw new BadInput("No permission is named \"" + w + "\"."
                + (close.isEmpty()
                        ? " Use core.list_roles to see permissions by name."
                        : " Close ones: " + String.join("; ", close) + ".")
                + " Ask the user which one they mean.");
    }

    private static BadInput ambiguous(String w, List<Action> choices) {
        return new BadInput("\"" + w + "\" matches more than one permission: "
                + String.join(
                        "; ",
                        choices.stream().limit(MAX_CHOICES).map(Action::getName).toList())
                + ". Ask the user which one they mean.");
    }

    private static int shared(Set<String> asked, Action a) {
        Set<String> t = tokens(a.getName());
        t.retainAll(asked);
        return t.size();
    }

    private static Set<String> tokens(String text) {
        if (text == null) {
            return new LinkedHashSet<>();
        }
        return Arrays.stream(text.toLowerCase(Locale.ROOT).split("[^a-z0-9]+"))
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /** The role with that name or code among {@code among}, any case. An unknown one points to the list tool. */
    static Role findRole(List<Role> among, String wanted) {
        String w = wanted.trim();
        return among.stream()
                .filter(r -> (r.getName() != null && r.getName().trim().equalsIgnoreCase(w))
                        || (r.getCode() != null && r.getCode().equalsIgnoreCase(w)))
                .findFirst()
                .orElseThrow(() -> new BadInput(
                        "No role is named \"" + w + "\". Use core.list_roles to see the roles, then ask the user."));
    }

    // ---- static helpers the executors share ----

    /**
     * Locked: a protected role, which the database marks {@code is_system} (since V313 only platform-admin,
     * tenant-admin and employee). Read from the flag, not from role codes (W-126.4's {@code NoRoleCodeCheckTest}).
     */
    static boolean locked(Role role) {
        return role.isSystem();
    }

    /** The catalogue less the platform-only actions. */
    static List<Action> offered(ActionRepository catalogue) {
        return catalogue.findAllByOrderByCodeAsc().stream()
                .filter(a -> !PLATFORM_ONLY.contains(a.getCode()))
                .toList();
    }

    /** Code to name over the whole catalogue. */
    static Map<String, String> permissionNames(ActionRepository catalogue) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Action a : catalogue.findAllByOrderByCodeAsc()) {
            out.put(a.getCode(), a.getName() == null ? a.getCode() : a.getName());
        }
        return out;
    }

    /** The names of these codes, sorted. */
    static List<String> namesOf(Collection<String> codes, Map<String, String> names) {
        return codes.stream()
                .map(c -> names.getOrDefault(c, c))
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
    }

    static List<String> list(JsonNode payload, String field) {
        List<String> out = new ArrayList<>();
        if (payload != null && payload.path(field).isArray()) {
            payload.path(field).forEach(n -> out.add(n.asText()));
        }
        return out;
    }

    /** "12 people hold this role. They get the change at their next page load." */
    static String holdersLine(long count) {
        if (count == 0) {
            return "Nobody holds this role.";
        }
        return (count == 1 ? "1 person holds" : count + " people hold")
                + " this role. They get the change at their next page load.";
    }

    static String gone(String role) {
        return "The role " + role + " is no longer there.";
    }

    /**
     * The service's refusal as a sentence for the card: the executor throws it as an {@link IllegalStateException},
     * which ends the action {@code FAILED}. Anything else is rethrown as it is.
     */
    static RuntimeException refusal(RuntimeException e, Map<String, String> names, String role) {
        if (e instanceof RoleService.ActionNotHeldException notHeld) {
            return new IllegalStateException(NOT_HELD + String.join(", ", namesOf(notHeld.missingActions(), names))
                    + ". Ask someone who holds them, or leave them out.");
        }
        if (e instanceof RoleService.NotFoundException || e instanceof RoleService.RoleArchivedException) {
            return new IllegalStateException(gone(role));
        }
        if (e instanceof RoleService.SystemRoleException) {
            return new IllegalStateException(LOCKED);
        }
        if (e instanceof RoleService.DuplicateCodeException) {
            return new IllegalStateException("A role with that name already exists. Pick another name.");
        }
        if (e instanceof RoleService.ValidationException invalid) {
            return new IllegalStateException("The role could not be saved: "
                    + String.join("; ", invalid.fieldErrors().values()));
        }
        return e;
    }

    private static ArrayNode array(Collection<String> codes) {
        ArrayNode out = NODES.arrayNode();
        codes.forEach(out::add);
        return out;
    }

    private static ObjectNode text(String description) {
        return NODES.objectNode()
                .put("type", "string")
                .put("maxLength", MAX_NAME)
                .put("description", description);
    }

    private static ObjectNode names(String description) {
        ObjectNode p = NODES.objectNode()
                .put("type", "array")
                .put("maxItems", MAX_PERMISSIONS)
                .put("description", description);
        p.putObject("items").put("type", "string").put("maxLength", MAX_NAME);
        return p;
    }

    private static Map<String, ObjectNode> props(Object... pairs) {
        Map<String, ObjectNode> out = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            out.put((String) pairs[i], (ObjectNode) pairs[i + 1]);
        }
        return out;
    }

    /**
     * What the model reads for a proposal: the card, and that the user must confirm. Role names are typed by people in
     * the company, so the summary and every field value go back wrapped as untrusted text (W-114 T1, spec section 10).
     */
    static JsonNode answer(AiProposedAction card) {
        ObjectNode out = JsonNodeFactory.instance.objectNode();
        out.put("status", card.status().name());
        out.set("summary", AiUntrustedText.wrap(card.summary()));
        ArrayNode fields = out.putArray("fields");
        for (AiActionField field : card.fields()) {
            fields.addObject().put("label", field.label()).set("value", AiUntrustedText.wrap(field.value()));
        }
        out.put("note", "Nothing has been changed yet. The user must press Confirm on the card.");
        return out;
    }
}
