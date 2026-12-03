package com.infinevo.core.letter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** W-124.4: cleaning and filling an editor template, filling a Word template, and the PDF. */
class LetterRenderingTest {

    private static final LetterTable SALARY = new LetterTable(
            List.of("Component", "Monthly", "Yearly"),
            List.of(
                    LetterTable.Row.of("Basic", "₹ 25,000", "₹ 3,00,000"),
                    LetterTable.Row.total("CTC", "₹ 54,167", "₹ 6,50,000")));

    private static final Map<String, String> TEXT =
            Map.of("employee_name", "Asha <Verma> & Co", "new_ctc", "₹ 6,50,000");

    @Test
    @DisplayName("Cleaning drops script, links, images and unsafe styles; keeps formatting and fields")
    void cleanKeepsFormattingOnly() {
        String clean = LetterHtml.clean("<p style=\"text-align: center; background: url(http://x)\">Dear"
                + " <b>{{employee_name}}</b><script>alert(1)</script><img src=\"http://x/a.png\">"
                + " <a href=\"http://x\">link</a></p><p onclick=\"x()\">{{salary_table}}</p>");

        assertThat(clean)
                .contains("<p style=\"text-align: center\">", "<b>{{employee_name}}</b>", "link")
                .doesNotContain("script", "img", "href", "url(", "onclick");
        assertThat(LetterHtml.fieldsIn(clean)).containsExactly("employee_name", "salary_table");
    }

    @Test
    @DisplayName("Filling escapes values, puts the table in its paragraph, and names every missing field")
    void fillHtml() {
        String filled = LetterHtml.fill(
                "<p>Dear {{employee_name}},</p><p>New CTC {{ new_ctc }}.</p><p>{{salary_table}}</p>",
                TEXT,
                Map.of("salary_table", SALARY));

        assertThat(filled)
                .contains("Dear Asha &lt;Verma&gt; &amp; Co,", "New CTC ₹ 6,50,000.", "<table class=\"letter-table\">")
                .contains("<tr class=\"total\"><td>CTC</td>")
                .doesNotContain("{{");

        assertThatThrownBy(() -> LetterHtml.fill(
                        "<p>{{bonus_table}} and {{old_ctc}} {{salary_table}}x</p>",
                        TEXT,
                        Map.of("salary_table", SALARY)))
                .isInstanceOf(LetterErrors.Invalid.class)
                .hasMessageContaining("no value for bonus_table, old_ctc")
                .hasMessageContaining("salary_table must be on a line of its own");
    }

    @Test
    @DisplayName(
            "Word: a field split over three runs is filled, the table replaces its paragraph, unknown fields named")
    void fillWord() throws Exception {
        byte[] template = docx();
        assertThat(DocxFiller.fieldsIn(template)).containsExactly("employee_name", "new_ctc", "salary_table");

        byte[] filled = DocxFiller.fill(template, TEXT, Map.of("salary_table", SALARY));

        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(filled))) {
            String text =
                    doc.getParagraphs().stream().map(XWPFParagraph::getText).reduce("", String::concat);
            assertThat(text)
                    .contains("Dear Asha <Verma> & Co,", "Your new CTC is ₹ 6,50,000 a year.")
                    .doesNotContain("{{");
            assertThat(doc.getTables()).hasSize(1);
            XWPFTable table = doc.getTables().get(0);
            assertThat(table.getRows()).hasSize(3);
            assertThat(table.getRow(0).getCell(0).getText()).isEqualTo("Component");
            assertThat(table.getRow(2).getCell(2).getText()).isEqualTo("₹ 6,50,000");
            assertThat(doc.getParagraphs().get(0).getRuns().get(0).isBold()).isTrue();
        }

        assertThatThrownBy(() -> DocxFiller.fill(template, Map.of("employee_name", "A"), Map.of()))
                .isInstanceOf(LetterErrors.Invalid.class)
                .hasMessageContaining("no value for new_ctc, salary_table");
        assertThatThrownBy(() -> DocxFiller.fieldsIn("not a zip".getBytes()))
                .isInstanceOf(LetterErrors.Invalid.class)
                .hasMessageContaining("not a Word");
    }

    @Test
    @DisplayName("PDF: A4, the rupee sign and the table text come out, and a PNG letterhead is drawn behind")
    void pdfWithLetterhead() throws Exception {
        String body = LetterHtml.fill(
                LetterHtml.clean(
                        "<p><b>Dear {{employee_name}}</b>, your new CTC is {{new_ctc}}.</p><p>{{salary_table}}</p>"),
                TEXT,
                Map.of("salary_table", SALARY));
        BufferedImage image = new BufferedImage(20, 28, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(image, "png", png);

        byte[] pdf = PdfLetterRenderer.render(
                body, new PdfLetterRenderer.Letterhead(png.toByteArray(), "image/png"), 40, 25);

        try (PDDocument doc = Loader.loadPDF(pdf)) {
            assertThat(doc.getNumberOfPages()).isEqualTo(1);
            assertThat(doc.getPage(0).getMediaBox().getWidth()).isBetween(594f, 596f);
            String text = new PDFTextStripper().getText(doc);
            assertThat(text).contains("Dear Asha <Verma> & Co", "₹ 6,50,000", "Component", "Yearly");
            assertThat(doc.getPage(0).getResources().getXObjectNames()).isNotEmpty();
        }
    }

    /** A letter written the way Word stores it: the CTC field split over three runs. */
    private static byte[] docx() throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            XWPFParagraph dear = doc.createParagraph();
            dear.createRun().setBold(true);
            dear.getRuns().get(0).setText("Dear {{employee_name}},");
            XWPFParagraph ctc = doc.createParagraph();
            ctc.createRun().setText("Your new CTC is {{new");
            ctc.createRun().setText("_c");
            ctc.createRun().setText("tc}} a year.");
            doc.createParagraph().createRun().setText("{{salary_table}}");
            doc.createParagraph().createRun().setText("Regards");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }
}
