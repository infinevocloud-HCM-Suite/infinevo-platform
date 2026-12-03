package com.infinevo.core.letter;

import com.infinevo.shared.audit.Audited;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** One letter issued from a template (W-124.4, {@code core.letter_issue}, V302). The file is in core.document. */
@Entity
@Audited
@Table(name = "letter_issue", schema = "core")
public class LetterIssue {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "template_id", nullable = false, updatable = false)
    private UUID templateId;

    @Enumerated(EnumType.STRING)
    @Column(name = "letter_type", nullable = false, length = 40, updatable = false)
    private LetterType letterType;

    @Column(name = "subject_id", nullable = false, updatable = false)
    private UUID subjectId;

    @Column(name = "employee_id", nullable = false, updatable = false)
    private UUID employeeId;

    @Column(name = "document_id", nullable = false, updatable = false)
    private UUID documentId;

    @Column(name = "signatory_name", length = 120, updatable = false)
    private String signatoryName;

    @Column(name = "signatory_title", length = 120, updatable = false)
    private String signatoryTitle;

    @Column(name = "issued_at", nullable = false, updatable = false)
    private Instant issuedAt;

    @Column(name = "issued_by", nullable = false, updatable = false, length = 100)
    private String issuedBy;

    @Column(name = "emailed_at")
    private Instant emailedAt;

    @Column(name = "emailed_by", length = 100)
    private String emailedBy;

    protected LetterIssue() {}

    public LetterIssue(
            UUID tenantId,
            LetterTemplate template,
            UUID subjectId,
            UUID employeeId,
            UUID documentId,
            String signatoryName,
            String signatoryTitle,
            String actor,
            Instant issuedAt) {
        this.id = UUID.randomUUID();
        this.tenantId = tenantId;
        this.templateId = template.getId();
        this.letterType = template.getLetterType();
        this.subjectId = subjectId;
        this.employeeId = employeeId;
        this.documentId = documentId;
        this.signatoryName = signatoryName;
        this.signatoryTitle = signatoryTitle;
        this.issuedBy = actor;
        this.issuedAt = issuedAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTemplateId() {
        return templateId;
    }

    public LetterType getLetterType() {
        return letterType;
    }

    public UUID getSubjectId() {
        return subjectId;
    }

    public UUID getEmployeeId() {
        return employeeId;
    }

    public UUID getDocumentId() {
        return documentId;
    }

    public String getSignatoryName() {
        return signatoryName;
    }

    public String getSignatoryTitle() {
        return signatoryTitle;
    }

    public Instant getIssuedAt() {
        return issuedAt;
    }

    public String getIssuedBy() {
        return issuedBy;
    }

    public Instant getEmailedAt() {
        return emailedAt;
    }

    public String getEmailedBy() {
        return emailedBy;
    }

    public void markEmailed(String actor, Instant at) {
        this.emailedBy = actor;
        this.emailedAt = at;
    }
}
