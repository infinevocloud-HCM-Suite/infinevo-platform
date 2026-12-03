package com.infinevo.core.letter;

import java.util.UUID;

/**
 * Preview or issue one letter (W-124.4). {@code templateId} null takes the type's default. A signatory given here is
 * for this letter only; null keeps the template's.
 *
 * @param subjectId what the letter is about: a salary version id for {@link LetterType#SALARY_REVISION}
 */
public record LetterIssueRequest(
        UUID templateId, LetterType letterType, UUID subjectId, String signatoryName, String signatoryTitle) {}
