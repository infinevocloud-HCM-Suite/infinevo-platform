package com.infinevo.core.letter;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.poi.ooxml.POIXMLException;
import org.apache.poi.xwpf.usermodel.IBody;
import org.apache.poi.xwpf.usermodel.ParagraphAlignment;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFFooter;
import org.apache.poi.xwpf.usermodel.XWPFHeader;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.apache.xmlbeans.XmlCursor;

/**
 * A Word template filled with a letter's values (W-124.4), with Apache POI.
 *
 * <p>Word often splits {@code {{new_ctc}}} over several runs (a spell-check mark, an edit in the middle). The filler
 * reads a paragraph's runs as one string, and for each field found puts the value into the run where the field
 * starts and empties the runs it spread over, so the field takes the formatting of its first character.
 *
 * <p>A table field alone in its paragraph ({@code {{salary_table}}}) replaces that paragraph with a table, in the body
 * or inside a table cell. Headers and footers are filled too (text fields only).
 */
public final class DocxFiller {

    private static final Pattern FIELD = LetterHtml.FIELD;

    /** Largest Word template accepted: a letter with a logo. */
    public static final int MAX_BYTES = 5 * 1024 * 1024;

    private DocxFiller() {}

    /**
     * Every field the document names, in order, as Word stores it.
     *
     * @throws LetterErrors.Invalid when the file is not a Word document, or carries macros
     */
    public static Set<String> fieldsIn(byte[] docx) {
        Set<String> names = new LinkedHashSet<>();
        try (XWPFDocument doc = open(docx)) {
            for (XWPFParagraph p : allParagraphs(doc)) {
                Matcher m = FIELD.matcher(p.getText());
                while (m.find()) {
                    names.add(m.group(1));
                }
            }
        } catch (IOException e) {
            throw notWord();
        }
        return names;
    }

    /**
     * The template filled.
     *
     * @throws LetterErrors.Invalid naming every field with no value, or a table field that shares its line
     */
    public static byte[] fill(byte[] docx, Map<String, String> text, Map<String, LetterTable> tables) {
        Set<String> missing = new TreeSet<>();
        Set<String> inline = new TreeSet<>();
        try (XWPFDocument doc = open(docx)) {
            replaceTableBlocks(doc, tables);
            for (XWPFTable table : doc.getTables()) {
                for (XWPFTableRow row : table.getRows()) {
                    for (XWPFTableCell cell : row.getTableCells()) {
                        replaceTableBlocks(cell, tables);
                    }
                }
            }
            for (XWPFParagraph p : allParagraphs(doc)) {
                fillParagraph(p, text, tables, missing, inline);
            }
            if (!missing.isEmpty() || !inline.isEmpty()) {
                List<String> problems = new ArrayList<>();
                if (!missing.isEmpty()) {
                    problems.add("no value for " + String.join(", ", missing));
                }
                if (!inline.isEmpty()) {
                    problems.add(String.join(", ", inline) + " must be on a line of its own");
                }
                throw new LetterErrors.Invalid(
                        "fields", "The template cannot be filled: " + String.join("; ", problems));
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream(docx.length + 4096);
            doc.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw notWord();
        }
    }

    private static XWPFDocument open(byte[] docx) {
        if (docx == null || docx.length == 0) {
            throw new LetterErrors.Invalid("file", "The file is empty");
        }
        if (docx.length > MAX_BYTES) {
            throw new LetterErrors.Invalid("file", "A Word template must be under 5 MB");
        }
        XWPFDocument doc;
        try {
            doc = new XWPFDocument(new ByteArrayInputStream(docx));
        } catch (IOException | POIXMLException | IllegalArgumentException | UnsupportedOperationException e) {
            throw notWord();
        }
        if (!doc.getPackage()
                .getPartsByName(Pattern.compile("(?i)/word/vbaProject\\.bin"))
                .isEmpty()) {
            closeQuietly(doc);
            throw new LetterErrors.Invalid("file", "A Word file with macros is not accepted; save it as .docx");
        }
        return doc;
    }

    private static void closeQuietly(XWPFDocument doc) {
        try {
            doc.close();
        } catch (IOException ignored) {
            // read-only, nothing to keep
        }
    }

    private static LetterErrors.Invalid notWord() {
        return new LetterErrors.Invalid("file", "The file is not a Word .docx document");
    }

    private static List<XWPFParagraph> allParagraphs(XWPFDocument doc) {
        List<XWPFParagraph> all = new ArrayList<>();
        collect(doc, all);
        for (XWPFHeader header : doc.getHeaderList()) {
            collect(header, all);
        }
        for (XWPFFooter footer : doc.getFooterList()) {
            collect(footer, all);
        }
        return all;
    }

    private static void collect(IBody body, List<XWPFParagraph> into) {
        into.addAll(body.getParagraphs());
        for (XWPFTable table : body.getTables()) {
            for (XWPFTableRow row : table.getRows()) {
                for (XWPFTableCell cell : row.getTableCells()) {
                    collect(cell, into);
                }
            }
        }
    }

    /** A paragraph holding only a table field becomes the table. */
    private static void replaceTableBlocks(IBody body, Map<String, LetterTable> tables) {
        for (XWPFParagraph p : new ArrayList<>(body.getParagraphs())) {
            Matcher alone = FIELD.matcher(p.getText().strip());
            if (!alone.matches() || !tables.containsKey(alone.group(1))) {
                continue;
            }
            XmlCursor cursor = p.getCTP().newCursor();
            XWPFTable table = body.insertNewTbl(cursor);
            cursor.dispose();
            if (table == null) {
                continue;
            }
            writeTable(table, tables.get(alone.group(1)));
            if (body instanceof XWPFDocument doc) {
                doc.removeBodyElement(doc.getPosOfParagraph(p));
            } else if (body instanceof XWPFTableCell cell) {
                cell.removeParagraph(cell.getParagraphs().indexOf(p));
            }
        }
    }

    private static void writeTable(XWPFTable table, LetterTable data) {
        table.setWidth("100%");
        table.setTopBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, "999999");
        table.setBottomBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, "999999");
        table.setLeftBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, "999999");
        table.setRightBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, "999999");
        table.setInsideHBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, "999999");
        table.setInsideVBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, "999999");
        writeRow(table, data.headers(), true);
        for (LetterTable.Row row : data.rows()) {
            writeRow(table, row.cells(), row.bold());
        }
        // insertNewTbl may start the table with an empty row; drop it so the header is first.
        while (table.getRows().size() > data.rows().size() + 1) {
            table.removeRow(0);
        }
    }

    private static void writeRow(XWPFTable table, List<String> cells, boolean bold) {
        XWPFTableRow row = table.createRow();
        while (row.getTableCells().size() < cells.size()) {
            row.createCell();
        }
        for (int i = 0; i < cells.size(); i++) {
            XWPFTableCell cell = row.getCell(i);
            XWPFParagraph p = cell.getParagraphs().isEmpty()
                    ? cell.addParagraph()
                    : cell.getParagraphs().get(0);
            if (i > 0) {
                p.setAlignment(ParagraphAlignment.RIGHT);
            }
            XWPFRun run = p.createRun();
            run.setBold(bold);
            run.setText(cells.get(i) == null ? "" : cells.get(i));
        }
    }

    private static void fillParagraph(
            XWPFParagraph p,
            Map<String, String> text,
            Map<String, LetterTable> tables,
            Set<String> missing,
            Set<String> inline) {
        List<XWPFRun> runs = p.getRuns();
        int searchFrom = 0;
        while (true) {
            StringBuilder joined = new StringBuilder();
            List<Integer> starts = new ArrayList<>();
            for (XWPFRun run : runs) {
                starts.add(joined.length());
                joined.append(runText(run));
            }
            Matcher m = FIELD.matcher(joined);
            if (!m.find(searchFrom)) {
                return;
            }
            String name = m.group(1);
            String value = text.get(name);
            if (value == null) {
                (tables.containsKey(name) ? inline : missing).add(name);
                searchFrom = m.end();
                continue;
            }
            int first = runAt(starts, m.start());
            int last = runAt(starts, m.end() - 1);
            String firstText = runText(runs.get(first));
            String lastText = runText(runs.get(last));
            String before = firstText.substring(0, m.start() - starts.get(first));
            String after = lastText.substring(m.end() - starts.get(last));
            if (first == last) {
                setRunText(runs.get(first), before + value + after);
            } else {
                setRunText(runs.get(first), before + value);
                for (int i = first + 1; i < last; i++) {
                    setRunText(runs.get(i), "");
                }
                setRunText(runs.get(last), after);
            }
            searchFrom = m.start() + value.length();
        }
    }

    private static int runAt(List<Integer> starts, int offset) {
        int index = 0;
        for (int i = 0; i < starts.size(); i++) {
            if (starts.get(i) <= offset) {
                index = i;
            }
        }
        return index;
    }

    private static String runText(XWPFRun run) {
        String t = run.getText(0);
        if (run.getCTR().sizeOfTArray() <= 1) {
            return t == null ? "" : t;
        }
        StringBuilder all = new StringBuilder();
        for (int i = 0; i < run.getCTR().sizeOfTArray(); i++) {
            String part = run.getText(i);
            all.append(part == null ? "" : part);
        }
        return all.toString();
    }

    private static void setRunText(XWPFRun run, String value) {
        for (int i = run.getCTR().sizeOfTArray() - 1; i > 0; i--) {
            run.getCTR().removeT(i);
        }
        run.setText(value, 0);
    }
}
