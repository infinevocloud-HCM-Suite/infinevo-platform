package com.infinevo.hrms.exit;

import com.infinevo.shared.audit.Audited;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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
 * One clearance item on one exit, in {@code hrms.exit_clearance} (W-103.2): a copy of a checklist item taken when HR
 * confirmed the exit, so a later change to the company's list does not touch it.
 */
@Entity
@Audited
@Table(
        name = "exit_clearance",
        schema = "hrms",
        indexes = {@Index(name = "idx_exit_clearance_exit", columnList = "tenant_id, exit_id, sort_order")})
public class ExitClearance {

    public static final int MAX_NOTE = 500;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "exit_id", nullable = false, updatable = false)
    private UUID exitId;

    @Column(name = "checklist_item_id", updatable = false)
    private UUID checklistItemId;

    @Column(name = "code", length = 40, updatable = false)
    private String code;

    @Column(name = "title", nullable = false, length = ExitChecklistItem.MAX_TITLE, updatable = false)
    private String title;

    @Column(name = "is_manager_tickable", nullable = false, updatable = false)
    private boolean managerMayTick;

    @Column(name = "sort_order", nullable = false, updatable = false)
    private int sortOrder;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private ClearanceStatus status = ClearanceStatus.PENDING;

    @Column(name = "note", length = MAX_NOTE)
    private String note;

    @Column(name = "done_by", length = 100)
    private String doneBy;

    @Column(name = "done_at")
    private Instant doneAt;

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

    protected ExitClearance() {}

    /** The copy of one checklist item onto an exit. */
    static ExitClearance copyOf(EmployeeExit exit, ExitChecklistItem item, String actor) {
        ExitClearance row = new ExitClearance();
        row.tenantId = exit.getTenantId();
        row.exitId = exit.getId();
        row.checklistItemId = item.getId();
        row.code = item.getCode();
        row.title = item.getTitle();
        row.managerMayTick = item.isManagerMayTick();
        row.sortOrder = item.getSortOrder();
        row.createdBy = actor;
        row.updatedBy = actor;
        return row;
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

    /** Ticks, waives or reopens. A reopen clears who did it and when, and the note. */
    void mark(ClearanceStatus status, String note, String actor, Instant at) {
        this.status = status;
        if (status == ClearanceStatus.PENDING) {
            this.note = null;
            this.doneBy = null;
            this.doneAt = null;
        } else {
            this.note = note;
            this.doneBy = actor;
            this.doneAt = at;
        }
        this.updatedBy = actor;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public UUID getExitId() {
        return exitId;
    }

    public UUID getChecklistItemId() {
        return checklistItemId;
    }

    public String getCode() {
        return code;
    }

    public String getTitle() {
        return title;
    }

    public boolean isManagerMayTick() {
        return managerMayTick;
    }

    public int getSortOrder() {
        return sortOrder;
    }

    public ClearanceStatus getStatus() {
        return status;
    }

    public String getNote() {
        return note;
    }

    public String getDoneBy() {
        return doneBy;
    }

    public Instant getDoneAt() {
        return doneAt;
    }
}
