package com.infinevo.hrms.exit;

import com.infinevo.core.exit.ExitReason;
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
import java.util.UUID;

/**
 * One person leaving, in {@code hrms.employee_exit} (W-103.1). Every status change is a method here, called only by
 * {@link ExitServiceImpl} and {@link ExitApprovalOutcomeHandler} once they have checked the move; no request carries
 * a status, an approver or a "who".
 */
@Entity
@Audited
@Table(
        name = "employee_exit",
        schema = "hrms",
        indexes = {
            @Index(name = "idx_employee_exit_tenant_status_day", columnList = "tenant_id, status, last_working_day"),
            @Index(name = "idx_employee_exit_tenant_employee", columnList = "tenant_id, employee_id")
        })
public class EmployeeExit {

    /** Length of the employee's, the manager's and HR's notes. */
    public static final int MAX_NOTE = 2000;

    /** Length of the cancel reason. */
    public static final int MAX_REASON = 500;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "employee_id", nullable = false, updatable = false)
    private UUID employeeId;

    @Enumerated(EnumType.STRING)
    @Column(name = "reason", nullable = false, length = 20)
    private ExitReason reason;

    @Enumerated(EnumType.STRING)
    @Column(name = "source", nullable = false, length = 10, updatable = false)
    private ExitSource source;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ExitStatus status;

    @Column(name = "notice_date")
    private LocalDate noticeDate;

    @Column(name = "requested_last_working_day", nullable = false, updatable = false)
    private LocalDate requestedLastWorkingDay;

    @Column(name = "last_working_day", nullable = false)
    private LocalDate lastWorkingDay;

    @Column(name = "required_notice_days")
    private Integer requiredNoticeDays;

    @Column(name = "employee_note", length = MAX_NOTE, updatable = false)
    private String employeeNote;

    @Column(name = "manager_employee_id")
    private UUID managerEmployeeId;

    @Enumerated(EnumType.STRING)
    @Column(name = "manager_decision", length = 10)
    private ManagerDecision managerDecision;

    @Column(name = "manager_note", length = MAX_NOTE)
    private String managerNote;

    @Column(name = "manager_decided_at")
    private Instant managerDecidedAt;

    @Column(name = "approval_instance_id")
    private UUID approvalInstanceId;

    @Column(name = "confirmed_by", length = 100)
    private String confirmedBy;

    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    @Column(name = "hr_note", length = MAX_NOTE)
    private String hrNote;

    @Column(name = "cancel_reason", length = MAX_REASON)
    private String cancelReason;

    @Column(name = "cancelled_by", length = 100)
    private String cancelledBy;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Column(name = "withdrawn_at")
    private Instant withdrawnAt;

    @Column(name = "left_by", length = 100)
    private String leftBy;

    @Column(name = "left_at")
    private Instant leftAt;

    @Column(name = "clearance_completed_at")
    private Instant clearanceCompletedAt;

    @Column(name = "is_clearance_notified", nullable = false)
    private boolean clearanceNotified;

    @Column(name = "experience_letter_issued_on")
    private LocalDate experienceLetterIssuedOn;

    @Column(name = "relieving_letter_issued_on")
    private LocalDate relievingLetterIssuedOn;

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

    protected EmployeeExit() {}

    EmployeeExit(
            UUID tenantId,
            UUID employeeId,
            ExitReason reason,
            ExitSource source,
            ExitStatus status,
            LocalDate noticeDate,
            LocalDate lastWorkingDay,
            Integer requiredNoticeDays,
            String employeeNote,
            String actor) {
        this.tenantId = tenantId;
        this.employeeId = employeeId;
        this.reason = reason;
        this.source = source;
        this.status = status;
        this.noticeDate = noticeDate;
        this.requestedLastWorkingDay = lastWorkingDay;
        this.lastWorkingDay = lastWorkingDay;
        this.requiredNoticeDays = requiredNoticeDays;
        this.employeeNote = employeeNote;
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

    /** The manager on the day it was submitted and the approval they answer. */
    void awaitManager(UUID managerEmployeeId, UUID approvalInstanceId) {
        this.managerEmployeeId = managerEmployeeId;
        this.approvalInstanceId = approvalInstanceId;
    }

    /** The manager answered, on the exit page or in the inbox: the exit goes to HR either way (P3). */
    void managerAnswered(ManagerDecision decision, String note, Instant at, String actor) {
        this.managerDecision = decision;
        this.managerNote = note;
        this.managerDecidedAt = at;
        this.status = ExitStatus.WAITING_HR;
        this.updatedBy = actor;
    }

    /** No manager to answer, or recorded through the AI helper (P4): HR confirms. */
    void waitForHr(String actor) {
        this.status = ExitStatus.WAITING_HR;
        this.updatedBy = actor;
    }

    void confirm(LocalDate lastWorkingDay, Integer requiredNoticeDays, String hrNote, String actor, Instant at) {
        this.lastWorkingDay = lastWorkingDay;
        this.requiredNoticeDays = requiredNoticeDays;
        if (hrNote != null) {
            this.hrNote = hrNote;
        }
        this.confirmedBy = actor;
        this.confirmedAt = at;
        this.status = ExitStatus.CONFIRMED;
        this.updatedBy = actor;
    }

    void change(
            ExitReason reason,
            LocalDate noticeDate,
            LocalDate lastWorkingDay,
            Integer requiredNoticeDays,
            String hrNote,
            String actor) {
        this.reason = reason;
        this.noticeDate = noticeDate;
        this.lastWorkingDay = lastWorkingDay;
        this.requiredNoticeDays = requiredNoticeDays;
        this.hrNote = hrNote;
        this.updatedBy = actor;
    }

    /** The manager agreed with another last day. */
    void moveLastWorkingDay(LocalDate lastWorkingDay) {
        this.lastWorkingDay = lastWorkingDay;
    }

    void withdraw(Instant at, String actor) {
        this.status = ExitStatus.WITHDRAWN;
        this.withdrawnAt = at;
        this.updatedBy = actor;
    }

    void cancel(String reason, Instant at, String actor) {
        this.status = ExitStatus.CANCELLED;
        this.cancelReason = reason;
        this.cancelledBy = actor;
        this.cancelledAt = at;
        this.updatedBy = actor;
    }

    void markLeft(Instant at, String actor) {
        this.status = ExitStatus.LEFT;
        this.leftAt = at;
        this.leftBy = actor;
        this.updatedBy = actor;
    }

    /** Every clearance item is done or waived. Returns true the first time, when the notice is due. */
    boolean clearanceComplete(Instant at) {
        if (clearanceCompletedAt == null) {
            clearanceCompletedAt = at;
        }
        if (clearanceNotified) {
            return false;
        }
        clearanceNotified = true;
        return true;
    }

    /** An item was reopened. The notice stays sent: it goes once (W-103 §4). */
    void clearanceReopened() {
        clearanceCompletedAt = null;
    }

    /** W-103.5: the day a letter is first opened, kept so every reprint carries the same date. */
    LocalDate letterIssued(ExitLetterKind kind, LocalDate today) {
        if (kind == ExitLetterKind.EXPERIENCE) {
            if (experienceLetterIssuedOn == null) {
                experienceLetterIssuedOn = today;
            }
            return experienceLetterIssuedOn;
        }
        if (relievingLetterIssuedOn == null) {
            relievingLetterIssuedOn = today;
        }
        return relievingLetterIssuedOn;
    }

    /** Touches the row so a clearance change bumps the version and the audit trail names who made it. */
    void touchedBy(String actor) {
        this.updatedBy = actor;
        this.updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public UUID getEmployeeId() {
        return employeeId;
    }

    public ExitReason getReason() {
        return reason;
    }

    public ExitSource getSource() {
        return source;
    }

    public ExitStatus getStatus() {
        return status;
    }

    public LocalDate getNoticeDate() {
        return noticeDate;
    }

    public LocalDate getRequestedLastWorkingDay() {
        return requestedLastWorkingDay;
    }

    public LocalDate getLastWorkingDay() {
        return lastWorkingDay;
    }

    public Integer getRequiredNoticeDays() {
        return requiredNoticeDays;
    }

    public String getEmployeeNote() {
        return employeeNote;
    }

    public UUID getManagerEmployeeId() {
        return managerEmployeeId;
    }

    public ManagerDecision getManagerDecision() {
        return managerDecision;
    }

    public String getManagerNote() {
        return managerNote;
    }

    public Instant getManagerDecidedAt() {
        return managerDecidedAt;
    }

    public UUID getApprovalInstanceId() {
        return approvalInstanceId;
    }

    public String getConfirmedBy() {
        return confirmedBy;
    }

    public Instant getConfirmedAt() {
        return confirmedAt;
    }

    public String getHrNote() {
        return hrNote;
    }

    public String getCancelReason() {
        return cancelReason;
    }

    public String getCancelledBy() {
        return cancelledBy;
    }

    public Instant getCancelledAt() {
        return cancelledAt;
    }

    public Instant getWithdrawnAt() {
        return withdrawnAt;
    }

    public String getLeftBy() {
        return leftBy;
    }

    public Instant getLeftAt() {
        return leftAt;
    }

    public Instant getClearanceCompletedAt() {
        return clearanceCompletedAt;
    }

    public boolean isClearanceNotified() {
        return clearanceNotified;
    }

    public LocalDate getExperienceLetterIssuedOn() {
        return experienceLetterIssuedOn;
    }

    public LocalDate getRelievingLetterIssuedOn() {
        return relievingLetterIssuedOn;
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
