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
import java.util.Objects;
import java.util.UUID;

/**
 * One employee's review in one cycle, in {@code hrms.performance_review} (W-106.1, V292). {@code PENDING_SELF_REVIEW}
 * to {@code PENDING_MANAGER_REVIEW} (the employee's self-review) to {@code COMPLETED} (the rating; final). The service
 * checks who may move it and the cycle's state and deadlines; these methods check the review's own state.
 */
@Entity
@Audited
@Table(
        name = "performance_review",
        schema = "hrms",
        indexes = {
            @Index(
                    name = "uk_performance_review_tenant_cycle_employee",
                    columnList = "tenant_id, cycle_id, employee_id",
                    unique = true),
            @Index(name = "idx_performance_review_tenant_manager", columnList = "tenant_id, manager_id, status"),
            @Index(name = "idx_performance_review_tenant_employee", columnList = "tenant_id, employee_id")
        })
public class PerformanceReview {

    /** The fixed scale: 1 Needs improvement to 5 Outstanding. */
    public static final int MIN_RATING = 1;

    public static final int MAX_RATING = 5;

    public static final int MAX_COMMENTS = 4000;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "cycle_id", nullable = false, updatable = false)
    private UUID cycleId;

    @Column(name = "employee_id", nullable = false, updatable = false)
    private UUID employeeId;

    @Column(name = "manager_id")
    private UUID managerId;

    @Column(name = "self_rating")
    private Integer selfRating;

    @Column(name = "self_comments", length = MAX_COMMENTS)
    private String selfComments;

    @Column(name = "self_submitted_at")
    private Instant selfSubmittedAt;

    @Column(name = "manager_rating")
    private Integer managerRating;

    @Column(name = "manager_comments", length = MAX_COMMENTS)
    private String managerComments;

    @Column(name = "manager_submitted_at")
    private Instant managerSubmittedAt;

    @Column(name = "rated_by", length = 100)
    private String ratedBy;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private PerformanceReviewStatus status = PerformanceReviewStatus.PENDING_SELF_REVIEW;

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

    protected PerformanceReview() {}

    /** A new review, waiting for the self-review. {@code managerId} is null when the employee has no manager. */
    public PerformanceReview(UUID tenantId, UUID cycleId, UUID employeeId, UUID managerId, String actor) {
        this.tenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
        this.cycleId = Objects.requireNonNull(cycleId, "cycleId must not be null");
        this.employeeId = Objects.requireNonNull(employeeId, "employeeId must not be null");
        this.managerId = employeeId.equals(managerId) ? null : managerId;
        this.status = PerformanceReviewStatus.PENDING_SELF_REVIEW;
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

    void submitSelfReview(int rating, String comments, Instant now, String actor) {
        if (status != PerformanceReviewStatus.PENDING_SELF_REVIEW) {
            throw new PerformanceConflictException("The self-review has already been submitted");
        }
        selfRating = rating;
        selfComments = comments;
        selfSubmittedAt = now;
        status = PerformanceReviewStatus.PENDING_MANAGER_REVIEW;
        updatedBy = actor;
    }

    /** Only after the self-review, and only once: a completed review is never re-rated. */
    void submitManagerReview(int rating, String comments, Instant now, String actor) {
        if (status == PerformanceReviewStatus.COMPLETED) {
            throw new PerformanceConflictException("This review is already rated. A rating cannot be changed.");
        }
        if (status != PerformanceReviewStatus.PENDING_MANAGER_REVIEW) {
            throw new PerformanceConflictException("The employee has not submitted the self-review yet");
        }
        managerRating = rating;
        managerComments = comments;
        managerSubmittedAt = now;
        ratedBy = actor;
        status = PerformanceReviewStatus.COMPLETED;
        updatedBy = actor;
    }

    /** Sets or changes the rater while the review is not completed; never the employee. */
    void assignManager(UUID newManagerId, String actor) {
        if (status == PerformanceReviewStatus.COMPLETED) {
            throw new PerformanceConflictException("This review is already rated. Its manager cannot change.");
        }
        Objects.requireNonNull(newManagerId, "newManagerId must not be null");
        if (newManagerId.equals(employeeId)) {
            throw new PerformanceValidationException("managerId", "An employee cannot rate their own review");
        }
        managerId = newManagerId;
        updatedBy = actor;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public UUID getCycleId() {
        return cycleId;
    }

    public UUID getEmployeeId() {
        return employeeId;
    }

    public UUID getManagerId() {
        return managerId;
    }

    public Integer getSelfRating() {
        return selfRating;
    }

    public String getSelfComments() {
        return selfComments;
    }

    public Instant getSelfSubmittedAt() {
        return selfSubmittedAt;
    }

    public Integer getManagerRating() {
        return managerRating;
    }

    public String getManagerComments() {
        return managerComments;
    }

    public Instant getManagerSubmittedAt() {
        return managerSubmittedAt;
    }

    public String getRatedBy() {
        return ratedBy;
    }

    public PerformanceReviewStatus getStatus() {
        return status;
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
