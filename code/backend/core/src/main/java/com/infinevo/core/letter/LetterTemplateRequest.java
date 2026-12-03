package com.infinevo.core.letter;

/**
 * Create or change a template (W-124.4). On create from the editor {@code letterType} and {@code bodyHtml} are
 * required; on change {@code letterType} is ignored and a null leaves the value as it is. {@code bodyHtml} applies to
 * an editor template only.
 */
public record LetterTemplateRequest(
        LetterType letterType,
        String name,
        String bodyHtml,
        Integer marginTopMm,
        Integer marginBottomMm,
        String signatoryName,
        String signatoryTitle,
        Boolean isDefault) {}
