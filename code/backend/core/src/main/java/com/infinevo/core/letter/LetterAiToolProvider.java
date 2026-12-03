package com.infinevo.core.letter;

import static com.infinevo.core.ai.AiToolInputs.enumProperty;
import static com.infinevo.core.ai.AiToolInputs.enumValue;
import static com.infinevo.core.ai.AiToolInputs.rejectUnknown;
import static com.infinevo.core.ai.AiToolInputs.schema;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.infinevo.core.ai.AiTool;
import com.infinevo.core.ai.AiToolContext;
import com.infinevo.core.ai.AiToolInputs;
import com.infinevo.core.ai.AiToolInputs.BadInput;
import com.infinevo.core.ai.AiToolProvider;
import com.infinevo.core.ai.AiToolResult;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * The AI helper's read of letter templates (W-124.5): {@code core.letter_fields} lists, for each letter type, the
 * fields a template may use and how a template is written or uploaded. It reads no employee and changes nothing.
 * Issuing and emailing a letter are proposed by the letter type's own module (for the salary revision letter,
 * {@code payroll/ai/SalaryAiToolProvider.java}) and carried out on Confirm by {@link LetterIssueExecutor} and
 * {@link LetterSendExecutor}.
 */
@Component
public class LetterAiToolProvider implements AiToolProvider {

    static final String TOOL_FIELDS = "core.letter_fields";
    static final String MANAGE = "core.letter_template.manage";
    static final String ISSUE = "core.letter.issue";
    static final String SCREEN_PATH = "/settings/letter-templates";

    static final String HOW_TO = "How it is done on the screens: Settings, Letter templates. New template opens the"
            + " editor with a first draft: write the letter, pick a field from Insert field to place it, add a"
            + " letterhead (PNG, JPG or PDF) after the first save, set the top margin so the text clears it, and use"
            + " Preview to see it with sample values. Or Upload Word template: write the letter in Word, type each field"
            + " where its value goes, for example {{employee_name}}, with a table field such as {{salary_table}} alone on"
            + " its own line, and save as .docx. Turn on Default for the letter type that Issue letter should pick"
            + " first. To issue the salary revision letter: the employee's Salary tab, Letter on the version, Preview,"
            + " Issue letter; Send emails the employee a seven-day download link.";

    private static final Logger log = LoggerFactory.getLogger(LetterAiToolProvider.class);
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final LetterTemplateService templates;
    private final List<AiTool> tools;

    public LetterAiToolProvider(LetterTemplateService templates) {
        this.templates = Objects.requireNonNull(templates, "templates must not be null");
        this.tools = List.of(new Fields());
    }

    @Override
    public List<AiTool> tools() {
        return tools;
    }

    private final class Fields implements AiTool {

        private final ObjectNode inputSchema = schema(Map.of(
                "letterType",
                enumProperty("Leave out for every letter type.", AiToolInputs.constantNames(LetterType.values()))));

        @Override
        public String name() {
            return TOOL_FIELDS;
        }

        @Override
        public String description() {
            return "The fields a letter template may use, by letter type (for example the salary revision letter),"
                    + " each written as {{name}}, and how to write a template in the editor or upload one from Word."
                    + " For 'which fields can I use', 'how do I add a letterhead', 'how do I make a letter template'. "
                    + HOW_TO;
        }

        @Override
        public JsonNode inputSchema() {
            return inputSchema.deepCopy();
        }

        @Override
        public String requiredAction() {
            return MANAGE;
        }

        @Override
        public List<String> requiredAnyOf() {
            return List.of(ISSUE);
        }

        @Override
        public AiToolResult execute(AiToolContext ctx, JsonNode input) {
            try {
                JsonNode args = input == null || input.isNull() ? NODES.objectNode() : input;
                if (!args.isObject()) {
                    throw new BadInput("input must be a JSON object");
                }
                rejectUnknown(args, inputSchema.path("properties"));
                LetterType wanted = enumValue(args, "letterType", LetterType.class);
                ObjectNode out = NODES.objectNode();
                ArrayNode types = out.putArray("letterTypes");
                for (LetterTypeResponse type : templates.types()) {
                    if (wanted != null && type.type() != wanted) {
                        continue;
                    }
                    ObjectNode t = types.addObject();
                    t.put("letterType", type.label());
                    ArrayNode fields = t.putArray("fields");
                    for (LetterField f : type.fields()) {
                        fields.addObject()
                                .put("write", "{{" + f.name() + "}}")
                                .put("label", f.label())
                                .put("kind", f.table() ? "table, on a line of its own" : "text")
                                .put("example", f.sample());
                    }
                }
                out.put("howTo", HOW_TO);
                out.put("screenPath", SCREEN_PATH);
                return AiToolResult.success(out);
            } catch (BadInput e) {
                return AiToolResult.failure(e.getMessage());
            } catch (RuntimeException e) {
                log.warn("AI tool {} failed: {}", TOOL_FIELDS, e.toString());
                return AiToolResult.failure("Letter templates could not be read just now. Try again later.");
            }
        }
    }
}
