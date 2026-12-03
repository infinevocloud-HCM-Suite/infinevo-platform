package com.infinevo.core.letter;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Entities;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.safety.Safelist;

/**
 * The editor template's HTML (W-124.4): cleaned when saved, filled when a letter is made.
 *
 * <p><strong>Cleaning</strong> keeps text formatting only: paragraphs, headings, bold, italic, underline, lists,
 * tables, line breaks. No script, no link, no image, no attribute that names a URL; a {@code style} keeps only
 * {@code text-align}, {@code font-weight}, {@code font-style}, {@code text-decoration} and {@code font-size} with
 * plain values, so nothing in a template can make the PDF renderer fetch anything.
 *
 * <p><strong>Filling</strong> replaces {@code {{field}}} in text with the escaped value. A table field must sit alone
 * in its paragraph and the paragraph becomes the table. A field with no value stops the letter with its name: a
 * letter must never go out with {@code {{new_ctc}}} in it.
 */
public final class LetterHtml {

    /** {@code {{ name }}}: lowercase snake, spaces inside the braces allowed. */
    public static final Pattern FIELD = Pattern.compile("\\{\\{\\s*([a-z][a-z0-9_]*)\\s*}}");

    private static final Set<String> STYLE_PROPERTIES =
            Set.of("text-align", "font-weight", "font-style", "text-decoration", "font-size");
    private static final Pattern STYLE_VALUE = Pattern.compile("[a-z0-9 .%-]{1,40}");

    private static final Safelist SAFE = new Safelist()
            .addTags(
                    "p",
                    "div",
                    "br",
                    "span",
                    "h1",
                    "h2",
                    "h3",
                    "h4",
                    "strong",
                    "b",
                    "em",
                    "i",
                    "u",
                    "s",
                    "ul",
                    "ol",
                    "li",
                    "table",
                    "thead",
                    "tbody",
                    "tr",
                    "th",
                    "td",
                    "blockquote",
                    "hr")
            .addAttributes(":all", "style")
            .addAttributes("td", "colspan", "rowspan")
            .addAttributes("th", "colspan", "rowspan");

    /** Largest body kept: a letter is a few pages of text. */
    static final int MAX_LENGTH = 200_000;

    private LetterHtml() {}

    /** The editor's HTML, cleaned to the safe subset. Blank stays blank. */
    public static String clean(String html) {
        if (html == null || html.isBlank()) {
            return "";
        }
        if (html.length() > MAX_LENGTH) {
            throw new LetterErrors.Invalid("bodyHtml", "The letter is too long");
        }
        Document dirty = Jsoup.parseBodyFragment(html);
        Document clean = new org.jsoup.safety.Cleaner(SAFE).clean(dirty);
        for (Element element : clean.body().select("[style]")) {
            String style = safeStyle(element.attr("style"));
            if (style.isEmpty()) {
                element.removeAttr("style");
            } else {
                element.attr("style", style);
            }
        }
        clean.outputSettings().prettyPrint(false).escapeMode(Entities.EscapeMode.xhtml);
        return clean.body().html();
    }

    /** Every field the HTML names, in first-use order. */
    public static Set<String> fieldsIn(String html) {
        Set<String> names = new LinkedHashSet<>();
        if (html == null) {
            return names;
        }
        Matcher m = FIELD.matcher(Jsoup.parseBodyFragment(html).body().text());
        while (m.find()) {
            names.add(m.group(1));
        }
        return names;
    }

    /**
     * The cleaned HTML with every field filled: text escaped, a table field's paragraph replaced by the table.
     *
     * @throws LetterErrors.Invalid naming every field with no value, or a table field that shares its line
     */
    public static String fill(String cleanHtml, Map<String, String> text, Map<String, LetterTable> tables) {
        Document doc = Jsoup.parseBodyFragment(cleanHtml == null ? "" : cleanHtml);
        Set<String> missing = new TreeSet<>();
        Set<String> inline = new TreeSet<>();

        for (Element block : new ArrayList<>(doc.body().select("p, div, li, td, th, h1, h2, h3, h4"))) {
            Matcher alone = FIELD.matcher(block.text().strip());
            if (alone.matches()
                    && tables.containsKey(alone.group(1))
                    && block.children().select("p, div, table").isEmpty()) {
                block.before(tableHtml(tables.get(alone.group(1))));
                block.remove();
            }
        }

        for (TextNode node : textNodes(doc.body())) {
            String value = node.getWholeText();
            Matcher m = FIELD.matcher(value);
            if (!m.find()) {
                continue;
            }
            StringBuilder out = new StringBuilder();
            m.reset();
            while (m.find()) {
                String name = m.group(1);
                String replacement;
                if (text.containsKey(name) && text.get(name) != null) {
                    replacement = text.get(name);
                } else {
                    if (tables.containsKey(name)) {
                        inline.add(name);
                    } else {
                        missing.add(name);
                    }
                    replacement = m.group();
                }
                m.appendReplacement(out, Matcher.quoteReplacement(replacement));
            }
            m.appendTail(out);
            node.text(out.toString());
        }

        if (missing.isEmpty() && inline.isEmpty()) {
            // A field with formatting inside its braces is two text nodes and was not seen above.
            Matcher left = FIELD.matcher(doc.body().text());
            while (left.find()) {
                missing.add(left.group(1) + " (remove the formatting inside its braces)");
            }
        }
        if (!missing.isEmpty() || !inline.isEmpty()) {
            List<String> problems = new ArrayList<>();
            if (!missing.isEmpty()) {
                problems.add("no value for " + String.join(", ", missing));
            }
            if (!inline.isEmpty()) {
                problems.add(String.join(", ", inline) + " must be on a line of its own");
            }
            throw new LetterErrors.Invalid("fields", "The template cannot be filled: " + String.join("; ", problems));
        }
        doc.outputSettings().prettyPrint(false).escapeMode(Entities.EscapeMode.xhtml);
        return doc.body().html();
    }

    /** The table as HTML, every cell escaped; figures right-aligned, a total row bold. */
    static String tableHtml(LetterTable table) {
        StringBuilder html = new StringBuilder("<table class=\"letter-table\"><thead><tr>");
        for (int i = 0; i < table.headers().size(); i++) {
            html.append("<th")
                    .append(i == 0 ? "" : " class=\"num\"")
                    .append('>')
                    .append(Entities.escape(table.headers().get(i)))
                    .append("</th>");
        }
        html.append("</tr></thead><tbody>");
        for (LetterTable.Row row : table.rows()) {
            html.append(row.bold() ? "<tr class=\"total\">" : "<tr>");
            for (int i = 0; i < row.cells().size(); i++) {
                html.append("<td")
                        .append(i == 0 ? "" : " class=\"num\"")
                        .append('>')
                        .append(Entities.escape(
                                row.cells().get(i) == null ? "" : row.cells().get(i)))
                        .append("</td>");
            }
            html.append("</tr>");
        }
        return html.append("</tbody></table>").toString();
    }

    private static String safeStyle(String style) {
        List<String> kept = new ArrayList<>();
        for (String declaration : style.split(";")) {
            int colon = declaration.indexOf(':');
            if (colon < 0) {
                continue;
            }
            String property = declaration.substring(0, colon).strip().toLowerCase(Locale.ROOT);
            String value = declaration.substring(colon + 1).strip().toLowerCase(Locale.ROOT);
            if (STYLE_PROPERTIES.contains(property)
                    && STYLE_VALUE.matcher(value).matches()) {
                kept.add(property + ": " + value);
            }
        }
        return String.join("; ", kept);
    }

    private static List<TextNode> textNodes(Element root) {
        List<TextNode> nodes = new ArrayList<>();
        collect(root, nodes);
        return nodes;
    }

    private static void collect(Node node, List<TextNode> into) {
        for (Node child : node.childNodes()) {
            if (child instanceof TextNode text) {
                into.add(text);
            } else {
                collect(child, into);
            }
        }
    }
}
