package com.infinevo.core.letter;

/**
 * One field a template may use as {@code {{name}}} (W-124.4).
 *
 * @param name lowercase snake, as in notification templates
 * @param label what the field picker shows
 * @param sample the value a preview uses; for a table, a short description
 * @param table true for a block that becomes a table and must sit alone on its own line
 */
public record LetterField(String name, String label, String sample, boolean table) {

    public static LetterField text(String name, String label, String sample) {
        return new LetterField(name, label, sample, false);
    }

    public static LetterField table(String name, String label, String sample) {
        return new LetterField(name, label, sample, true);
    }
}
