package com.infinevo.core.ai;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Checks that a tool's input schema is one the model service accepts (D-174). The service refuses the whole request
 * when any offered tool's schema is malformed, so one bad tool silences the helper for every user who is offered it.
 * {@link AiToolRegistry} leaves such a tool out at start-up, and the build fails on it.
 *
 * <p>Checked, at every level: the schema is an object; {@code type} is a known type name; {@code enum} and
 * {@code required} are non-empty lists; {@code properties} is an object of schemas; an array names its
 * {@code items}; every {@code required} name is a property; {@code description} and {@code pattern} are text.
 */
public final class AiToolSchemaCheck {

    private static final Set<String> TYPES =
            Set.of("object", "string", "number", "integer", "boolean", "array", "null");

    private AiToolSchemaCheck() {}

    /** What is wrong with {@code schema}, one line each; empty when nothing is. A {@code null} schema is fine. */
    public static List<String> problems(JsonNode schema) {
        List<String> problems = new ArrayList<>();
        if (schema == null || schema.isNull()) {
            return problems;
        }
        if (!schema.isObject() || !"object".equals(schema.path("type").asText(null))) {
            problems.add("the input schema must be an object with type \"object\"");
            return problems;
        }
        check(schema, "input", problems);
        return problems;
    }

    private static void check(JsonNode schema, String at, List<String> problems) {
        if (!schema.isObject()) {
            problems.add(at + " must be a schema object");
            return;
        }
        JsonNode type = schema.get("type");
        if (type != null && !(type.isTextual() && TYPES.contains(type.asText()))) {
            problems.add(at + ".type must be one of " + TYPES);
        }
        list(schema, "enum", at, problems);
        list(schema, "required", at, problems);
        for (String name : List.of("description", "pattern", "format")) {
            JsonNode value = schema.get(name);
            if (value != null && !value.isTextual()) {
                problems.add(at + "." + name + " must be text");
            }
        }
        JsonNode properties = schema.get("properties");
        if (properties != null) {
            if (!properties.isObject()) {
                problems.add(at + ".properties must be an object");
            } else {
                Iterator<Map.Entry<String, JsonNode>> fields = properties.fields();
                while (fields.hasNext()) {
                    Map.Entry<String, JsonNode> field = fields.next();
                    check(field.getValue(), at + "." + field.getKey(), problems);
                }
                JsonNode required = schema.get("required");
                if (required != null && required.isArray()) {
                    for (JsonNode name : required) {
                        if (!name.isTextual() || !properties.has(name.asText())) {
                            problems.add(at + ".required names '" + name.asText() + "', which is not a property");
                        }
                    }
                }
            }
        }
        boolean array = type != null && "array".equals(type.asText(null));
        JsonNode items = schema.get("items");
        if (array && items == null) {
            problems.add(at + " is an array and must say what its items are");
        }
        if (items != null) {
            check(items, at + "[]", problems);
        }
    }

    private static void list(JsonNode schema, String name, String at, List<String> problems) {
        JsonNode value = schema.get(name);
        if (value != null && !(value.isArray() && !value.isEmpty())) {
            problems.add(at + "." + name + " must be a non-empty list");
        }
    }
}
