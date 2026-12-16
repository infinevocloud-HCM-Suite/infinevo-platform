package com.infinevo.payroll.payrun;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/**
 * Snapshot of one employee pay line from the previous compute of a pay run (W-114.36).
 */
@Entity
@Table(name = "payrun_line_snapshot", schema = "payroll")
public class PayRunLineSnapshot {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "payrun_id", nullable = false, updatable = false)
    private UUID payrunId;

    @Column(name = "employee_id", nullable = false, updatable = false)
    private UUID employeeId;

    @Column(name = "compute_attempt", nullable = false, updatable = false)
    private int computeAttempt;

    @Enumerated(EnumType.STRING)
    @Column(name = "line_kind", nullable = false, length = 16, updatable = false)
    private LineKind lineKind;

    @Column(name = "component_code", nullable = false, length = 64, updatable = false)
    private String componentCode;

    @Column(name = "component_name", nullable = false, length = 120, updatable = false)
    private String componentName;

    @Column(name = "amount", nullable = false, precision = 19, scale = 4, updatable = false)
    private BigDecimal amount;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected PayRunLineSnapshot() {}

    public PayRunLineSnapshot(
            UUID tenantId,
            UUID payrunId,
            UUID employeeId,
            int computeAttempt,
            LineKind lineKind,
            String componentCode,
            String componentName,
            BigDecimal amount) {
        this.tenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
        this.payrunId = Objects.requireNonNull(payrunId, "payrunId must not be null");
        this.employeeId = Objects.requireNonNull(employeeId, "employeeId must not be null");
        this.computeAttempt = computeAttempt;
        this.lineKind = Objects.requireNonNull(lineKind, "lineKind must not be null");
        this.componentCode = Objects.requireNonNull(componentCode, "componentCode must not be null");
        this.componentName = Objects.requireNonNull(componentName, "componentName must not be null");
        this.amount = Objects.requireNonNull(amount, "amount must not be null");
    }

    @PrePersist
    void onCreate() {
        this.createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public UUID getPayrunId() {
        return payrunId;
    }

    public UUID getEmployeeId() {
        return employeeId;
    }

    public int getComputeAttempt() {
        return computeAttempt;
    }

    public LineKind getLineKind() {
        return lineKind;
    }

    public String getComponentCode() {
        return componentCode;
    }

    public String getComponentName() {
        return componentName;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
