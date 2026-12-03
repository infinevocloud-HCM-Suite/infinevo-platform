package com.infinevo.core.letter;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A template as the Settings screen shows it (W-124.4). {@code unknownFields} names the fields the template uses that
 * its letter type does not have: a letter cannot be issued from it until they are fixed.
 */
public record LetterTemplateResponse(
        UUID id,
        LetterType letterType,
        String letterTypeLabel,
        String name,
        LetterFormat format,
        String bodyHtml,
        String wordFileName,
        String letterheadFileName,
        String letterheadContentType,
        int marginTopMm,
        int marginBottomMm,
        String signatoryName,
        String signatoryTitle,
        boolean isDefault,
        boolean retired,
        boolean used,
        Instant lastIssuedAt,
        List<String> fieldsUsed,
        List<String> unknownFields,
        Instant updatedAt,
        String updatedBy) {}
