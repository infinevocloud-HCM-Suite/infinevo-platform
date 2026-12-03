package com.infinevo.hrms.performance;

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
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * A performance review cycle, in {@code hrms.performance_cycle} (W-106.1, V292). {@code DRAFT} to {@code ACTIVE}
 * (the reviews are made) to {@code CLOSED} (final). Every move is a method here; the service checks who may make it.
 * The rating scale is fixed at 1-5 and is not stored.
 */
@Entity
@Audited
@Table(
        name = "performance_cycle",
        schema = "hrms",
        indexes = {
            @Index(
                    name = "idx_performance_cycle_tenant_period",
                    columnList = "tenant_id, period_start DESC, period_end DESC")
        })
public class PerformanceCycle {

    public static final int MAX_NAME = 150;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "name", nullable = false, length = MAX_NAME)
    private String name;

    @Column(name = "period_start", nullable = false)
    private LocalDate periodStart;

    @Column(name = "period_end", nullable = false)
    private LocalDate periodEnd;

    @Column(name = "self_review_deadline", nullable = false)
    private LocalDate selfReviewDeadline;

    @Column(name = "manager_review_deadline", nullable = false)
    private LocalDate managerReviewDeadline;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private PerformanceCycleStatus status = PerformanceCycleStatus.DRAFT;

    @Column(name = "activated_at")
    private Instant activatedAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", nullable = false, length = 100, updatable = false)
    private String createdBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by", nullable = false, length = 100)
    private String updatedBy;

    protected PerformanceCycle() {}

    public PerformanceCycle(
            UUID tenantId,
            String name,
            LocalDate periodStart,
            LocalDate periodEnd,
            LocalDate selfReviewDeadline,
            LocalDate managerReviewDeadline,
            String actor) {
        this.tenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
        this.name = Objects.requireNonNull(name, "name must not be null");
        this.periodStart = Objects.requireNonNull(periodStart, "periodStart must not be null");
        this.periodEnd = Objects.requireNonNull(periodEnd, "periodEnd must not be null");
        this.selfReviewDeadline = Objects.requireNonNull(selfReviewDeadline, "selfReviewDeadline must not be null");
        this.managerReviewDeadline =
                Objects.requireNonNull(managerReviewDeadline, "managerReviewDeadline must not be null");
        this.status = PerformanceCycleStatus.DRAFT;
        this.createdBy = actor;
        this.updatedBy = actor;
    }

    @PrePersist
    void onPersist() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
        if (createdBy == null) {
            createdBy = PerformanceActor.SYSTEM;
        }
        if (updatedBy == null) {
            updatedBy = PerformanceActor.SYSTEM;
        }
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    /** DRAFT to ACTIVE. The service makes the reviews in the same transaction. */
    void activate(Instant now, String actor) {
        if (status != PerformanceCycleStatus.DRAFT) {
            throw new PerformanceConflictException("Only a draft cycle can be activated");
        }
        status = PerformanceCycleStatus.ACTIVE;
        activatedAt = now;
        updatedBy = actor;
    }

    /** ACTIVE to CLOSED, at any time. Reviews not yet completed stay as they are and become read-only. */
    void close(Instant now, String actor) {
        if (status != PerformanceCycleStatus.ACTIVE) {
            throw new PerformanceConflictException("Only an active cycle can be closed");
        }
        status = PerformanceCycleStatus.CLOSED;
        closedAt = now;
        updatedBy = actor;
    }

    /** Either deadline, while DRAFT or ACTIVE; the service has checked their order. */
    void changeDeadlines(LocalDate selfDeadline, LocalDate managerDeadline, String actor) {
        requireOpen();
        selfReviewDeadline = Objects.requireNonNull(selfDeadline, "selfDeadline must not be null");
        managerReviewDeadline = Objects.requireNonNull(managerDeadline, "managerDeadline must not be null");
        updatedBy = actor;
    }

    /** Nothing in a closed cycle can change. */
    void requireOpen() {
        if (status == PerformanceCycleStatus.CLOSED) {
            throw new PerformanceConflictException("The cycle is closed. Nothing in it can change.");
        }
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public String getName() {
        return name;
    }

    public LocalDate getPeriodStart() {
        return periodStart;
    }

    public LocalDate getPeriodEnd() {
        return periodEnd;
    }

    public LocalDate getSelfReviewDeadline() {
        return selfReviewDeadline;
    }

    public LocalDate getManagerReviewDeadline() {
        return managerReviewDeadline;
    }

    public PerformanceCycleStatus getStatus() {
        return status;
    }

    public Instant getActivatedAt() {
        return activatedAt;
    }

    public Instant getClosedAt() {
        return closedAt;
    }

    public long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public String getUpdatedBy() {
        return updatedBy;
    }
}
