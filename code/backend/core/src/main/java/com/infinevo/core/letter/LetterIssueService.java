package com.infinevo.core.letter;

import com.infinevo.core.document.DocumentLinkService;
import java.util.List;
import java.util.UUID;

/**
 * Issuing letters (W-124.4): preview, issue (stored in the employee's documents), list, download and email. Every
 * method reads the tenant from {@code TenantContext}; all logic lives in {@link LetterIssueServiceImpl}.
 */
public interface LetterIssueService {

    /** The letter as it would be issued, not stored. */
    RenderedLetter preview(LetterIssueRequest request);

    /** W-124.5: the template, employee and signatory an issue would use, without making the file. */
    LetterIssuePlan plan(LetterIssueRequest request);

    /** W-124.5: one issued letter. */
    LetterIssueResponse get(UUID issueId);

    /** Fills the template, stores the file against the employee ({@code HR_LETTER}) and records it. */
    LetterIssueResponse issue(LetterIssueRequest request);

    /** The letters issued about one subject, newest first. */
    List<LetterIssueResponse> list(LetterType type, UUID subjectId);

    /** A fifteen-minute download link for an issued letter. */
    DocumentLinkService.SignedLink download(UUID issueId);

    /** Emails the employee a seven-day link to the letter, and an in-app note. Again sends again. */
    LetterIssueResponse send(UUID issueId);
}
