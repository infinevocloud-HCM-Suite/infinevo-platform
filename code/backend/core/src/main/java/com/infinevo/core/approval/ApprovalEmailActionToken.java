package com.infinevo.core.approval;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Single-use, tenant-scoped token allowing an approver to approve or reject a specific pending
 * {@link ApprovalStep} from an escalation warning email ({@code core.approval_email_action_token}).
 */
@Entity
@Table(name = "approval_email_action_token", schema = "core")
public class ApprovalEmailActionToken {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "step_id", nullable = false, updatable = false)
    private UUID stepId;

    @Column(name = "approver_employee_id", nullable = false, updatable = false)
    private UUID approverEmployeeId;

    @Enumerated(EnumType.STRING)
    @Column(name = "action", nullable = false, length = 16, updatable = false)
    private ApprovalEmailActionType action;

    @Column(name = "token_hash", nullable = false, length = 64, unique = true, updatable = false)
    private String tokenHash;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Column(name = "used_at")
    private Instant usedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected ApprovalEmailActionToken() {}

    public ApprovalEmailActionToken(
            UUID tenantId,
            UUID stepId,
            UUID approverEmployeeId,
            ApprovalEmailActionType action,
            String tokenHash,
            Instant expiresAt) {
        this.tenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
        this.stepId = Objects.requireNonNull(stepId, "stepId must not be null");
        this.approverEmployeeId = Objects.requireNonNull(approverEmployeeId, "approverEmployeeId must not be null");
        this.action = Objects.requireNonNull(action, "action must not be null");
        this.tokenHash = Objects.requireNonNull(tokenHash, "tokenHash must not be null");
        this.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt must not be null");
    }

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public UUID getStepId() {
        return stepId;
    }

    public UUID getApproverEmployeeId() {
        return approverEmployeeId;
    }

    public ApprovalEmailActionType getAction() {
        return action;
    }

    public String getTokenHash() {
        return tokenHash;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public Instant getUsedAt() {
        return usedAt;
    }

    public void setUsedAt(Instant usedAt) {
        this.usedAt = usedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
