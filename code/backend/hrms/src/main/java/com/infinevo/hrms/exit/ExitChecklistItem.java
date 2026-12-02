package com.infinevo.hrms.exit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

/**
 * One item of the company's clearance list, in {@code hrms.exit_checklist_item} (W-103.2). An item in use is
 * switched off, never deleted. The six defaults carry a fixed {@link #getCode() code}; an item the company adds has
 * none.
 */
@Entity
@Table(
        name = "exit_checklist_item",
        schema = "hrms",
        indexes = {@Index(name = "idx_exit_checklist_item_tenant_order", columnList = "tenant_id, sort_order")})
public class ExitChecklistItem {

    public static final int MAX_TITLE = 120;
    public static final int MAX_DESCRIPTION = 500;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "code", length = 40, updatable = false)
    private String code;

    @Column(name = "title", nullable = false, length = MAX_TITLE)
    private String title;

    @Column(name = "description", length = MAX_DESCRIPTION)
    private String description;

    @Column(name = "is_manager_tickable", nullable = false)
    private boolean managerMayTick;

    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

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

    protected ExitChecklistItem() {}

    ExitChecklistItem(UUID tenantId, String actor) {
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

    void apply(String title, String description, boolean managerMayTick, boolean active, int sortOrder, String actor) {
        this.title = title;
        this.description = description;
        this.managerMayTick = managerMayTick;
        this.active = active;
        this.sortOrder = sortOrder;
        this.updatedBy = actor;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public String getCode() {
        return code;
    }

    public String getTitle() {
        return title;
    }

    public String getDescription() {
        return description;
    }

    public boolean isManagerMayTick() {
        return managerMayTick;
    }

    public boolean isActive() {
        return active;
    }

    public int getSortOrder() {
        return sortOrder;
    }
}
