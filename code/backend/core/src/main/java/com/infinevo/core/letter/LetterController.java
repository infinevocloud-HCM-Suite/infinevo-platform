package com.infinevo.core.letter;

import com.infinevo.core.document.DocumentLinkService;
import com.infinevo.shared.authz.RequiresAction;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Issued letters (W-124.4): preview, issue, list, download, email. The field provider checks the caller may read the
 * subject (a salary version needs {@code payroll.salary.read}).
 */
@RestController
@RequestMapping("/api/v1/letters")
public class LetterController {

    private final LetterIssueService service;

    public LetterController(LetterIssueService service) {
        this.service = Objects.requireNonNull(service, "service must not be null");
    }

    @PostMapping("/preview")
    @RequiresAction(LetterTemplateController.ISSUE)
    public ResponseEntity<byte[]> preview(@RequestBody LetterIssueRequest request) {
        return LetterFiles.body(service.preview(request));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @RequiresAction(LetterTemplateController.ISSUE)
    public LetterIssueResponse issue(@RequestBody LetterIssueRequest request) {
        return service.issue(request);
    }

    @GetMapping
    @RequiresAction(LetterTemplateController.ISSUE)
    public List<LetterIssueResponse> list(
            @RequestParam("letterType") LetterType letterType, @RequestParam("subjectId") UUID subjectId) {
        return service.list(letterType, subjectId);
    }

    /** A fifteen-minute download link. */
    @GetMapping("/{id}/link")
    @RequiresAction(LetterTemplateController.ISSUE)
    public LinkResponse link(@PathVariable("id") UUID id) {
        DocumentLinkService.SignedLink link = service.download(id);
        return new LinkResponse(link.url(), link.expiresAt());
    }

    @PostMapping("/{id}/send")
    @RequiresAction(LetterTemplateController.ISSUE)
    public LetterIssueResponse send(@PathVariable("id") UUID id) {
        return service.send(id);
    }

    /** The URL is the credential; it goes to the caller only, never to a log. */
    public record LinkResponse(String url, Instant expiresAt) {
        @Override
        public String toString() {
            return "LinkResponse[url=<withheld>, expiresAt=" + expiresAt + "]";
        }
    }
}
