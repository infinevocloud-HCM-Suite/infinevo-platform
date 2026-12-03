package com.infinevo.core.letter;

import java.util.UUID;

/**
 * What issuing a letter would use (W-124.5), worked out without making the file: the template, the employee and
 * the signatory. The AI helper's Confirm card is built from it.
 */
public record LetterIssuePlan(
        UUID templateId,
        String templateName,
        LetterType letterType,
        UUID employeeId,
        String employeeLabel,
        String fileTitle,
        String signatoryName,
        String signatoryTitle) {}
