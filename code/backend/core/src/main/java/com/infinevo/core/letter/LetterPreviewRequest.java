package com.infinevo.core.letter;

import java.util.UUID;

/**
 * Preview unsaved editor content with sample values (W-124.4). {@code templateId}, when given, lends its saved
 * letterhead to the preview.
 */
public record LetterPreviewRequest(
        LetterType letterType,
        String bodyHtml,
        Integer marginTopMm,
        Integer marginBottomMm,
        String signatoryName,
        String signatoryTitle,
        UUID templateId) {}
