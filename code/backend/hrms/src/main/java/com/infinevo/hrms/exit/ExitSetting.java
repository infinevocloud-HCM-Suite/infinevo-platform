package com.infinevo.hrms.exit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

/**
 * The company's exit settings, one row per tenant in {@code hrms.exit_setting} (W-103.2): who signs the experience
 * and relieving letters (W-103.5). A blank name prints no name line; the title defaults to HR.
 */
@Entity
@Table(name = "exit_setting", schema = "hrms")
public class ExitSetting {

    public static final int MAX_LEN = 100;
    public static final String DEFAULT_TITLE = "HR";

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "signatory_name", length = MAX_LEN)
    private String signatoryName;

    @Column(name = "signatory_title", nullable = false, length = MAX_LEN)
    private String signatoryTitle = DEFAULT_TITLE;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", nullable = false, length = 100, updatable = false)
    private String createdBy = ExitActor.SYSTEM;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by", nullable = false, length = 100)
    private String updatedBy = ExitActor.SYSTEM;

    protected ExitSetting() {}

    ExitSetting(UUID tenantId, String actor) {
        this.tenantId = tenantId;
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

    void apply(String signatoryName, String signatoryTitle, String actor) {
        this.signatoryName = signatoryName;
        this.signatoryTitle = signatoryTitle;
        this.updatedBy = actor;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public String getSignatoryName() {
        return signatoryName;
    }

    public String getSignatoryTitle() {
        return signatoryTitle;
    }
}
