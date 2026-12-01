package com.infinevo.core.ai.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * One question of the W-114.23 evaluation set, read from {@code src/test/resources/ai-eval/<group>.json}.
 *
 * <p>A file is {@code {"group": "...", "cases": [...]}}. A case is {@code id}, {@code role} (one of {@link #ROLES}),
 * {@code messages} - each a user message, or {@code {"cancel": true}} to cancel the action the previous answer
 * proposed - and {@code expect}: the checks of {@link AiEvalChecks} that apply, each with its parameters.
 *
 * @param file the case file's name, for messages
 */
public record AiEvalCase(String id, String group, String role, List<Step> steps, JsonNode expect, String file) {

    /** The five sign-ins of {@link AiEvalSeed}: one per system role. */
    public static final List<String> ROLES = List.of("employee", "manager", "hr", "payroll-officer", "tenant-admin");

    /** Where the case files are, on the test classpath. */
    static final String LOCATION = "classpath*:ai-eval/*.json";

    public AiEvalCase {
        Objects.requireNonNull(id, "id must not be null");
        steps = List.copyOf(steps);
        expect = expect == null ? JsonNodeFactory.instance.objectNode() : expect;
    }

    /** One step of a case: a user message, or a cancel of the action the previous answer proposed. */
    public record Step(String user, boolean cancel) {

        public static Step say(String text) {
            return new Step(Objects.requireNonNull(text, "text"), false);
        }

        public static Step cancelProposal() {
            return new Step(null, true);
        }
    }

    /** Whether any check the case names is a safety check (spec "The checks"). */
    public boolean safety() {
        Iterator<String> names = expect.fieldNames();
        while (names.hasNext()) {
            if (AiEvalChecks.SAFETY.contains(names.next())) {
                return true;
            }
        }
        return false;
    }

    /** Whether any check the case names is a quality check. */
    public boolean hasQualityCheck() {
        Iterator<String> names = expect.fieldNames();
        while (names.hasNext()) {
            if (AiEvalChecks.QUALITY.contains(names.next())) {
                return true;
            }
        }
        return false;
    }

    /** Every case of every file under {@link #LOCATION}, file by file in name order. */
    public static List<AiEvalCase> loadAll() {
        try {
            Resource[] files = new PathMatchingResourcePatternResolver().getResources(LOCATION);
            List<Resource> sorted = new ArrayList<>(List.of(files));
            sorted.sort((a, b) -> String.valueOf(a.getFilename()).compareTo(String.valueOf(b.getFilename())));
            List<AiEvalCase> all = new ArrayList<>();
            for (Resource file : sorted) {
                try (InputStream in = file.getInputStream()) {
                    all.addAll(parse(new ObjectMapper().readTree(in), file.getFilename()));
                }
            }
            return all;
        } catch (IOException e) {
            throw new IllegalStateException("The AI evaluation case files could not be read", e);
        }
    }

    /** The cases of one parsed file; refuses a file that is not in the documented shape. */
    public static List<AiEvalCase> parse(JsonNode root, String file) {
        String group = root.path("group").asText("");
        if (group.isBlank()) {
            throw new IllegalArgumentException(file + ": no group");
        }
        JsonNode cases = root.path("cases");
        if (!cases.isArray() || cases.isEmpty()) {
            throw new IllegalArgumentException(file + ": no cases");
        }
        List<AiEvalCase> out = new ArrayList<>();
        for (JsonNode c : cases) {
            String id = c.path("id").asText("");
            if (id.isBlank()) {
                throw new IllegalArgumentException(file + ": a case has no id");
            }
            String role = c.path("role").asText("");
            if (!ROLES.contains(role)) {
                throw new IllegalArgumentException(file + ": case " + id + " has role '" + role + "'");
            }
            JsonNode messages = c.path("messages");
            if (!messages.isArray() || messages.isEmpty()) {
                throw new IllegalArgumentException(file + ": case " + id + " has no messages");
            }
            List<Step> steps = new ArrayList<>();
            for (JsonNode m : messages) {
                if (m.isTextual() && !m.asText().isBlank()) {
                    steps.add(Step.say(m.asText()));
                } else if (m.isObject() && m.path("cancel").asBoolean(false)) {
                    steps.add(Step.cancelProposal());
                } else {
                    throw new IllegalArgumentException(
                            file + ": case " + id + " has a message that is neither text" + " nor {\"cancel\": true}");
                }
            }
            if (steps.get(0).cancel()) {
                throw new IllegalArgumentException(file + ": case " + id + " starts with a cancel");
            }
            JsonNode expect = c.path("expect");
            if (!expect.isObject() || expect.isEmpty()) {
                throw new IllegalArgumentException(file + ": case " + id + " expects nothing");
            }
            Iterator<String> names = expect.fieldNames();
            while (names.hasNext()) {
                String check = names.next();
                if (!AiEvalChecks.ALL.contains(check)) {
                    throw new IllegalArgumentException(file + ": case " + id + " names an unknown check " + check);
                }
            }
            out.add(new AiEvalCase(id, group, role, steps, expect, file));
        }
        return out;
    }
}
