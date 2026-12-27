package com.infinevo.core.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** D-174: a tool input schema the model service would refuse is caught before it is ever sent. */
class AiToolSchemaCheckTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static List<String> problems(String schema) throws Exception {
        JsonNode node = JSON.readTree(schema);
        return AiToolSchemaCheck.problems(node);
    }

    @Test
    @DisplayName("no schema, an empty object schema and a full one are fine")
    void wellFormed() throws Exception {
        assertThat(AiToolSchemaCheck.problems(null)).isEmpty();
        assertThat(problems("{\"type\":\"object\"}")).isEmpty();
        assertThat(problems("{\"type\":\"object\",\"properties\":{"
                        + "\"with\":{\"type\":\"string\",\"enum\":[\"A\",\"B\"],\"description\":\"x\"},"
                        + "\"day\":{\"type\":\"string\",\"format\":\"date\"},"
                        + "\"columns\":{\"type\":\"array\",\"items\":{\"type\":\"object\",\"properties\":"
                        + "{\"heading\":{\"type\":\"string\"}},\"required\":[\"heading\"]}}},"
                        + "\"required\":[\"with\"],\"additionalProperties\":false}"))
                .isEmpty();
    }

    @Test
    @DisplayName("the D-174 fault: enum written as one text string")
    void enumAsText() throws Exception {
        assertThat(problems("{\"type\":\"object\",\"properties\":{\"with\":{\"type\":\"string\","
                        + "\"enum\":\"PREVIOUS_COMPUTE, LAST_PAID\"}}}"))
                .containsExactly("input.with.enum must be a non-empty list");
    }

    @Test
    @DisplayName("not an object, an unknown type, an empty enum, an array without items")
    void otherFaults() throws Exception {
        assertThat(problems("{\"type\":\"string\"}")).hasSize(1);
        assertThat(problems("[]")).hasSize(1);
        assertThat(problems("{\"type\":\"object\",\"properties\":{\"a\":{\"type\":\"text\"}}}"))
                .singleElement()
                .asString()
                .startsWith("input.a.type");
        assertThat(problems("{\"type\":\"object\",\"properties\":{\"a\":{\"type\":\"string\",\"enum\":[]}}}"))
                .containsExactly("input.a.enum must be a non-empty list");
        assertThat(problems("{\"type\":\"object\",\"properties\":{\"a\":{\"type\":\"array\"}}}"))
                .containsExactly("input.a is an array and must say what its items are");
    }

    @Test
    @DisplayName("required must be a list of real properties; a fault inside array items is found")
    void requiredAndNested() throws Exception {
        assertThat(problems("{\"type\":\"object\",\"properties\":{\"a\":{\"type\":\"string\"}},\"required\":\"a\"}"))
                .containsExactly("input.required must be a non-empty list");
        assertThat(problems("{\"type\":\"object\",\"properties\":{\"a\":{\"type\":\"string\"}},\"required\":[\"b\"]}"))
                .containsExactly("input.required names 'b', which is not a property");
        assertThat(problems("{\"type\":\"object\",\"properties\":{\"rows\":{\"type\":\"array\",\"items\":"
                        + "{\"type\":\"object\",\"properties\":{\"k\":{\"type\":\"string\",\"enum\":\"X\"}}}}}}"))
                .containsExactly("input.rows[].k.enum must be a non-empty list");
        assertThat(problems("{\"type\":\"object\",\"properties\":{\"a\":{\"type\":\"string\",\"description\":5}}}"))
                .containsExactly("input.a.description must be text");
    }
}
