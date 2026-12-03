package com.infinevo.core.letter;

/** A filled letter: a PDF from an editor template, a .docx from a Word template (W-124.4). */
public record RenderedLetter(String fileName, String contentType, byte[] bytes) {

    public static final String PDF = "application/pdf";
    public static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
}
