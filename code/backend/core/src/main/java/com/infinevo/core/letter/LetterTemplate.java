package com.infinevo.core.letter;

import com.infinevo.shared.audit.Audited;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** One letter template (W-124.4, {@code core.letter_template}, V302). */
@Entity
@Audited
@Table(name = "letter_template", schema = "core")
public class LetterTemplate {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Enumerated(EnumType.STRING)
    @Column(name = "letter_type", nullable = false, length = 40, updatable = false)
    private LetterType letterType;

    @Column(name = "name", nullable = false, length = 120)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "format", nullable = false, length = 8, updatable = false)
    private LetterFormat format;

    @Column(name = "body_html", columnDefinition = "TEXT")
    private String bodyHtml;

    @Column(name = "word_document_id")
    private UUID wordDocumentId;

    @Column(name = "letterhead_document_id")
    private UUID letterheadDocumentId;

    @Column(name = "margin_top_mm", nullable = false)
    private int marginTopMm = 40;

    @Column(name = "margin_bottom_mm", nullable = false)
    private int marginBottomMm = 25;

    @Column(name = "signatory_name", length = 120)
    private String signatoryName;

    @Column(name = "signatory_title", length = 120)
    private String signatoryTitle;

    @Column(name = "is_default", nullable = false)
    private boolean isDefault;

    @Column(name = "is_retired", nullable = false)
    private boolean retired;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", nullable = false, updatable = false, length = 100)
    private String createdBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by", nullable = false, length = 100)
    private String updatedBy;

    protected LetterTemplate() {}

    public LetterTemplate(UUID tenantId, LetterType letterType, LetterFormat format, String actor) {
        this.id = UUID.randomUUID();
        this.tenantId = tenantId;
        this.letterType = letterType;
        this.format = format;
        this.createdBy = actor;
        this.updatedBy = actor;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public LetterType getLetterType() {
        return letterType;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public LetterFormat getFormat() {
        return format;
    }

    public String getBodyHtml() {
        return bodyHtml;
    }

    public void setBodyHtml(String bodyHtml) {
        this.bodyHtml = bodyHtml;
    }

    public UUID getWordDocumentId() {
        return wordDocumentId;
    }

    public void setWordDocumentId(UUID wordDocumentId) {
        this.wordDocumentId = wordDocumentId;
    }

    public UUID getLetterheadDocumentId() {
        return letterheadDocumentId;
    }

    public void setLetterheadDocumentId(UUID letterheadDocumentId) {
        this.letterheadDocumentId = letterheadDocumentId;
    }

    public int getMarginTopMm() {
        return marginTopMm;
    }

    public void setMarginTopMm(int marginTopMm) {
        this.marginTopMm = marginTopMm;
    }

    public int getMarginBottomMm() {
        return marginBottomMm;
    }

    public void setMarginBottomMm(int marginBottomMm) {
        this.marginBottomMm = marginBottomMm;
    }

    public String getSignatoryName() {
        return signatoryName;
    }

    public void setSignatoryName(String signatoryName) {
        this.signatoryName = signatoryName;
    }

    public String getSignatoryTitle() {
        return signatoryTitle;
    }

    public void setSignatoryTitle(String signatoryTitle) {
        this.signatoryTitle = signatoryTitle;
    }

    public boolean isDefault() {
        return isDefault;
    }

    public void setDefault(boolean isDefault) {
        this.isDefault = isDefault;
    }

    public boolean isRetired() {
        return retired;
    }

    public void setRetired(boolean retired) {
        this.retired = retired;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public String getUpdatedBy() {
        return updatedBy;
    }

    public void setUpdatedBy(String updatedBy) {
        this.updatedBy = updatedBy;
    }
}
