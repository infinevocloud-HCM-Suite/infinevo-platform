package com.infinevo.core.letter;

import java.util.List;

/**
 * A table a letter carries in place of a {@code {{block}}} field (W-124.4): the salary table, the variable pay
 * months. The first column is text; the others are figures and are right-aligned. A bold row is a total.
 */
public record LetterTable(List<String> headers, List<Row> rows) {

    public LetterTable {
        headers = List.copyOf(headers);
        rows = List.copyOf(rows);
    }

    /** One row; {@code bold} for a total. */
    public record Row(List<String> cells, boolean bold) {
        public Row {
            cells = List.copyOf(cells);
        }

        public static Row of(String... cells) {
            return new Row(List.of(cells), false);
        }

        public static Row total(String... cells) {
            return new Row(List.of(cells), true);
        }
    }
}
