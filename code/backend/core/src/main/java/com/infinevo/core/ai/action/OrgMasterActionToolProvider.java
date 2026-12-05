package com.infinevo.core.ai.action;

import static com.infinevo.core.ai.AiToolInputs.enumProperty;
import static com.infinevo.core.ai.AiToolInputs.rejectUnknown;
import static com.infinevo.core.ai.AiToolInputs.schema;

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
import com.infinevo.core.org.DepartmentService;
import com.infinevo.core.org.DesignationService;
import com.infinevo.core.org.EmploymentNature;
import com.infinevo.core.org.EmploymentTypeService;
import com.infinevo.core.org.WorkLocationService;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * W-114.28 steps 1-3: {@code core.propose_department}, {@code core.propose_designation} and
 * {@code core.propose_work_location}, and W-125.1's {@code core.propose_employment_type} (with a nature). Each checks the code is not taken (inactive ones included - the index is over
 * every row) and that the name is not already in use, then proposes; nothing is written until Confirm. All need
 * {@code core.org.manage}, the screens' create action.
 */
@Component
public class OrgMasterActionToolProvider implements AiToolProvider {

    /** The service's limits ({@code org/AbstractOrgMasterServiceImpl.java:39-40}), checked before the card. */
    static final int MAX_CODE = 32;

    static final int MAX_TEXT = 128;
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final AiActionProposals proposals;
    private final TransactionOperations tx;
    private final List<AiTool> tools;

    /** What the tool reads of one list: every code and name, inactive ones included. */
    record Existing(String code, String name) {}

    @Autowired
    public OrgMasterActionToolProvider(
            DepartmentService departments,
            DesignationService designations,
            WorkLocationService locations,
            EmploymentTypeService employmentTypes,
            AiActionProposals proposals,
            PlatformTransactionManager transactionManager) {
        this(
                () -> departments.list(false).stream().map(d -> new Existing(d.code(), d.name())),
                () -> designations.list(false).stream().map(d -> new Existing(d.code(), d.name())),
                () -> locations.list(false).stream().map(d -> new Existing(d.code(), d.name())),
                () -> employmentTypes.list(false).stream().map(d -> new Existing(d.code(), d.name())),
                proposals,
                new TransactionTemplate(transactionManager));
    }

    OrgMasterActionToolProvider(
            Supplier<Stream<Existing>> departments,
            Supplier<Stream<Existing>> designations,
            Supplier<Stream<Existing>> locations,
            Supplier<Stream<Existing>> employmentTypes,
            AiActionProposals proposals,
            TransactionOperations tx) {
        this.proposals = Objects.requireNonNull(proposals, "proposals must not be null");
        this.tx = Objects.requireNonNull(tx, "tx must not be null");
        this.tools = List.of(
                new ProposeTool(
                        "core.propose_department",
                        "department",
                        OrgMasterExecutors.Department.ACTION_CODE,
                        departments,
                        false,
                        false),
                new ProposeTool(
                        "core.propose_designation",
                        "designation",
                        OrgMasterExecutors.Designation.ACTION_CODE,
                        designations,
                        false,
                        false),
                new ProposeTool(
                        "core.propose_work_location",
                        "work location",
                        OrgMasterExecutors.Location.ACTION_CODE,
                        locations,
                        true,
                        false),
                new ProposeTool(
                        "core.propose_employment_type",
                        "employment type",
                        OrgMasterExecutors.EmploymentType.ACTION_CODE,
                        employmentTypes,
                        false,
                        true));
    }

    @Override
    public List<AiTool> tools() {
        return tools;
    }

    private static ObjectNode textProperty(int max, String description) {
        return NODES.objectNode().put("type", "string").put("maxLength", max).put("description", description);
    }

    private final class ProposeTool implements AiTool {

        private final String name;
        private final String kind;
        private final String actionCode;
        private final Supplier<Stream<Existing>> existing;
        private final boolean address;
        private final boolean nature;
        private final ObjectNode inputSchema;

        ProposeTool(
                String name,
                String kind,
                String actionCode,
                Supplier<Stream<Existing>> existing,
                boolean address,
                boolean nature) {
            this.name = name;
            this.kind = kind;
            this.actionCode = actionCode;
            this.existing = existing;
            this.address = address;
            this.nature = nature;
            Map<String, ObjectNode> props = new LinkedHashMap<>();
            props.put("code", textProperty(MAX_CODE, "A short code, unique in the company, for example FIN."));
            props.put("name", textProperty(MAX_TEXT, "The " + kind + "'s name."));
            if (address) {
                props.put("addressLine1", textProperty(200, "Street address, if given."));
                props.put("city", textProperty(100, "City, if given."));
                props.put("state", textProperty(100, "State, if given."));
                props.put("stateCode", textProperty(8, "The state's two-digit GST code, if given."));
                props.put("zipCode", textProperty(16, "PIN code, if given."));
            }
            if (nature) {
                props.put(
                        "nature",
                        enumProperty(
                                "What the type is: EMPLOYEE (on the payroll, paid a salary), APPRENTICE (paid a"
                                        + " stipend), NON_EMPLOYEE (a consultant or contractor, not on the payroll),"
                                        + " NON_EXEC_DIRECTOR (a director who is not an employee). Ask if not clear.",
                                Arrays.stream(EmploymentNature.values())
                                        .map(Enum::name)
                                        .toList()));
            }
            this.inputSchema = schema(props, "code", "name");
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public String description() {
            return "Proposes adding a " + kind + ". Nothing is added: the user sees a card and must press Confirm."
                    + " Ask for the code and the name if they are not given; never make up a code.";
        }

        @Override
        public JsonNode inputSchema() {
            return inputSchema.deepCopy();
        }

        @Override
        public String requiredAction() {
            return "core.org.manage";
        }

        @Override
        public AiToolResult execute(AiToolContext ctx, JsonNode input) {
            JsonNode args = input == null || input.isNull() ? NODES.objectNode() : input;
            try {
                if (!args.isObject()) {
                    throw new BadInput("input must be a JSON object");
                }
                rejectUnknown(args, inputSchema.path("properties"));
                String code = given(args, "code");
                String label = given(args, "name");
                if (code == null || label == null) {
                    throw new BadInput("code and name are required. Ask the user for them.");
                }
                if (code.length() > MAX_CODE) {
                    throw new BadInput("The code must be at most " + MAX_CODE + " characters.");
                }
                if (label.length() > MAX_TEXT) {
                    throw new BadInput("The name must be at most " + MAX_TEXT + " characters.");
                }
                AiProposedAction card = tx.execute(s -> {
                    for (Existing e : existing.get().toList()) {
                        if (e.code() != null && e.code().trim().equalsIgnoreCase(code)) {
                            throw new BadInput("A " + kind + " with code " + code + " already exists.");
                        }
                        if (e.name() != null && e.name().trim().equalsIgnoreCase(label)) {
                            throw new BadInput("A " + kind + " named " + label + " already exists.");
                        }
                    }
                    ObjectNode payload = NODES.objectNode();
                    payload.put(OrgMasterCreateExecutor.CODE, code.toUpperCase(Locale.ROOT));
                    payload.put(OrgMasterCreateExecutor.NAME, label);
                    if (address) {
                        for (String f : List.of(
                                OrgMasterCreateExecutor.ADDRESS,
                                OrgMasterCreateExecutor.CITY,
                                OrgMasterCreateExecutor.STATE,
                                OrgMasterCreateExecutor.STATE_CODE,
                                OrgMasterCreateExecutor.ZIP)) {
                            String v = given(args, f);
                            if (v == null) {
                                payload.putNull(f);
                            } else {
                                payload.put(f, v);
                            }
                        }
                    }
                    if (nature) {
                        String n = given(args, "nature");
                        payload.put(
                                OrgMasterCreateExecutor.NATURE,
                                n == null
                                        ? EmploymentNature.EMPLOYEE.name()
                                        : natureOf(n).name());
                    }
                    return proposals.propose(ctx, actionCode, payload);
                });
                return AiToolResult.success(answer(Objects.requireNonNull(card, "card")));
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

    /** What the model reads: the card, and that the user must confirm. No ids. */
    static JsonNode answer(AiProposedAction card) {
        ObjectNode out = NODES.objectNode();
        out.put("status", card.status().name());
        out.put("summary", card.summary());
        ArrayNode fields = out.putArray("fields");
        for (AiActionField field : card.fields()) {
            fields.addObject().put("label", field.label()).put("value", field.value());
        }
        out.put("note", "Nothing has been added yet. The user must press Confirm on the card.");
        return out;
    }

    /** One of the four natures by name, ignoring case; anything else is refused with the four. */
    static EmploymentNature natureOf(String value) {
        try {
            return EmploymentNature.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BadInput("nature must be one of "
                    + String.join(
                            ", ",
                            Arrays.stream(EmploymentNature.values())
                                    .map(Enum::name)
                                    .toList())
                    + ".");
        }
    }

    /** A text value, or {@code null} when absent or blank. */
    static String given(JsonNode args, String name) {
        JsonNode v = args.get(name);
        if (v == null || v.isNull()) {
            return null;
        }
        if (!v.isTextual()) {
            throw new BadInput(name + " must be text");
        }
        String s = v.asText().trim();
        return s.isEmpty() ? null : s;
    }
}
