package com.infinevo.core.letter;

import com.openhtmltopdf.outputdevice.helper.BaseRendererBuilder;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Locale;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.multipdf.LayerUtility;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.util.Matrix;
import org.jsoup.Jsoup;
import org.jsoup.helper.W3CDom;
import org.jsoup.nodes.Document;

/**
 * An editor letter as a PDF (W-124.4): the filled HTML laid out on A4 by openhtmltopdf in Noto Sans (which has the
 * rupee sign), then the letterhead - a PNG, a JPG or the first page of a PDF - drawn behind every page with PDFBox.
 *
 * <p>The HTML reaching here has been through {@link LetterHtml#clean}: it names no URL, so the renderer loads
 * nothing but the fonts on the classpath.
 */
public final class PdfLetterRenderer {

    private static final String FONT_FAMILY = "Noto Sans";
    private static final int SIDE_MARGIN_MM = 20;

    /** A letterhead file: its bytes and its content type. */
    public record Letterhead(byte[] bytes, String contentType) {}

    private PdfLetterRenderer() {}

    /**
     * The PDF.
     *
     * @param filledBody the filled body HTML ({@link LetterHtml#fill})
     * @param letterhead drawn behind every page, or {@code null}
     */
    public static byte[] render(String filledBody, Letterhead letterhead, int marginTopMm, int marginBottomMm) {
        byte[] pdf = layout(filledBody, marginTopMm, marginBottomMm);
        return letterhead == null ? pdf : withLetterhead(pdf, letterhead);
    }

    private static byte[] layout(String body, int top, int bottom) {
        String css = String.format(
                Locale.ROOT,
                "@page { size: A4; margin: %dmm %dmm %dmm %dmm; }"
                        + " body { font-family: '%s'; font-size: 11pt; line-height: 1.45; color: #111; }"
                        + " p { margin: 0 0 8pt 0; }"
                        + " h1 { font-size: 16pt; } h2 { font-size: 14pt; } h3 { font-size: 12pt; }"
                        + " table { border-collapse: collapse; width: 100%%; margin: 6pt 0 10pt 0; }"
                        + " th, td { border: 0.6pt solid #999; padding: 3pt 6pt; font-size: 10pt; vertical-align: top; }"
                        + " th { background: #f2f2f2; text-align: left; }"
                        + " .num { text-align: right; }"
                        + " tr.total td { font-weight: bold; }",
                top,
                SIDE_MARGIN_MM,
                bottom,
                SIDE_MARGIN_MM,
                FONT_FAMILY);
        Document doc = Jsoup.parse("<html><head><meta charset=\"utf-8\"/><style>" + css + "</style></head><body>"
                + (body == null ? "" : body) + "</body></html>");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            PdfRendererBuilder builder = new PdfRendererBuilder();
            builder.useFastMode();
            font(builder, "NotoSans-Regular.ttf", 400, BaseRendererBuilder.FontStyle.NORMAL);
            font(builder, "NotoSans-Bold.ttf", 700, BaseRendererBuilder.FontStyle.NORMAL);
            font(builder, "NotoSans-Italic.ttf", 400, BaseRendererBuilder.FontStyle.ITALIC);
            builder.withW3cDocument(new W3CDom().fromJsoup(doc), null);
            builder.toStream(out);
            builder.run();
        } catch (IOException e) {
            throw new UncheckedIOException("The letter could not be laid out", e);
        }
        return out.toByteArray();
    }

    private static void font(PdfRendererBuilder builder, String file, int weight, BaseRendererBuilder.FontStyle style) {
        builder.useFont(
                () -> {
                    InputStream in = PdfLetterRenderer.class.getResourceAsStream("/letter/fonts/" + file);
                    if (in == null) {
                        throw new IllegalStateException("Font " + file + " is missing from the classpath");
                    }
                    return in;
                },
                FONT_FAMILY,
                weight,
                style,
                true);
    }

    private static byte[] withLetterhead(byte[] pdf, Letterhead letterhead) {
        try (PDDocument letter = Loader.loadPDF(pdf)) {
            if (isPdf(letterhead)) {
                try (PDDocument head = Loader.loadPDF(letterhead.bytes())) {
                    if (head.getNumberOfPages() == 0) {
                        throw new LetterErrors.Invalid("letterhead", "The letterhead PDF has no page");
                    }
                    PDFormXObject form = new LayerUtility(letter).importPageAsForm(head, 0);
                    PDRectangle box = form.getBBox();
                    for (PDPage page : letter.getPages()) {
                        PDRectangle media = page.getMediaBox();
                        try (PDPageContentStream cs =
                                new PDPageContentStream(letter, page, PDPageContentStream.AppendMode.PREPEND, true)) {
                            cs.saveGraphicsState();
                            cs.transform(Matrix.getScaleInstance(
                                    media.getWidth() / box.getWidth(), media.getHeight() / box.getHeight()));
                            cs.transform(Matrix.getTranslateInstance(-box.getLowerLeftX(), -box.getLowerLeftY()));
                            cs.drawForm(form);
                            cs.restoreGraphicsState();
                        }
                    }
                    return save(letter);
                }
            }
            PDImageXObject image = PDImageXObject.createFromByteArray(letter, letterhead.bytes(), "letterhead");
            for (PDPage page : letter.getPages()) {
                PDRectangle media = page.getMediaBox();
                try (PDPageContentStream cs =
                        new PDPageContentStream(letter, page, PDPageContentStream.AppendMode.PREPEND, true)) {
                    cs.saveGraphicsState();
                    cs.drawImage(image, 0, 0, media.getWidth(), media.getHeight());
                    cs.restoreGraphicsState();
                }
            }
            return save(letter);
        } catch (IOException | IllegalArgumentException e) {
            throw new LetterErrors.Invalid("letterhead", "The letterhead could not be read; use a PNG, JPG or PDF");
        }
    }

    private static boolean isPdf(Letterhead letterhead) {
        return "application/pdf".equalsIgnoreCase(letterhead.contentType());
    }

    private static byte[] save(PDDocument doc) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        doc.save(out);
        return out.toByteArray();
    }
}
