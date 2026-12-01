package com.infinevo.payroll.gratuity;

import com.infinevo.shared.audit.Audited;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * Company gratuity setting in schema payroll (W-91): which pay the formula uses. A tenant with no row
 * uses {@link GratuityWageBase#BASIC_DA_MIN_HALF_GROSS}.
 */
@Entity
@Audited
@Table(name = "gratuity_setting", schema = "payroll")
public class GratuitySetting {

    public static final GratuityWageBase DEFAULT_WAGE_BASE = GratuityWageBase.BASIC_DA_MIN_HALF_GROSS;
    private static final String ACTOR_SYSTEM = "system";

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Enumerated(EnumType.STRING)
    @Column(name = "wage_base", nullable = false, length = 30)
    private GratuityWageBase wageBase = DEFAULT_WAGE_BASE;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", nullable = false, length = 100, updatable = false)
    private String createdBy = ACTOR_SYSTEM;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by", nullable = false, length = 100)
    private String updatedBy = ACTOR_SYSTEM;

    protected GratuitySetting() {}

    public GratuitySetting(UUID tenantId, String createdBy) {
        this.tenantId = tenantId;
        this.createdBy = (createdBy != null && !createdBy.isBlank()) ? createdBy : ACTOR_SYSTEM;
        this.updatedBy = this.createdBy;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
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

    public GratuityWageBase getWageBase() {
        return wageBase;
    }

    public void setWageBase(GratuityWageBase wageBase) {
        this.wageBase = wageBase;
    }

    public void setUpdatedBy(String updatedBy) {
        this.updatedBy = (updatedBy != null && !updatedBy.isBlank()) ? updatedBy : ACTOR_SYSTEM;
    }
}
