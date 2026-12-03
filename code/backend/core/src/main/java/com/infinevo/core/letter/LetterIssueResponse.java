package com.infinevo.core.letter;

import java.time.Instant;
import java.util.UUID;

/** A letter issued (W-124.4): which template, the stored file, and whether it was emailed. */
public record LetterIssueResponse(
        UUID id,
        UUID templateId,
        String templateName,
        LetterType letterType,
        UUID subjectId,
        UUID employeeId,
        UUID documentId,
        String fileName,
        String signatoryName,
        String signatoryTitle,
        Instant issuedAt,
        String issuedBy,
        Instant emailedAt,
        String emailedBy) {}
