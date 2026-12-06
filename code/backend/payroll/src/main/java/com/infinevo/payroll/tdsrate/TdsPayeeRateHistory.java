package com.infinevo.payroll.tdsrate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * One save or reset of a kind's company values (W-125.5, {@code payroll/V305.1__tds_payee_rates.sql:56-90}), as
 * {@code PtHistory} ({@code statutory/pt/PtHistory.java:21-24}). Never changed: {@code app_user} may only insert it.
 */
@Entity
@Table(name = "tds_payee_rate_history", schema = "payroll")
@Immutable
public class TdsPayeeRateHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "kind_code", length = 32, nullable = false, updatable = false)
    private String kindCode;

    @Enumerated(EnumType.STRING)
    @Column(name = "operation", length = 8, nullable = false, updatable = false)
    private TdsRateOperation operation;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "before", updatable = false)
    private TdsPayeeRateValues before;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "after", updatable = false)
    private TdsPayeeRateValues after;

    @Column(name = "below_suggestion", nullable = false, updatable = false)
    private boolean belowSuggestion;

    @Column(name = "reason", length = 500, updatable = false)
    private String reason;

    @Column(name = "changed_at", nullable = false, updatable = false)
    private Instant changedAt;

    @Column(name = "changed_by", nullable = false, updatable = false)
    private UUID changedBy;

    protected TdsPayeeRateHistory() {}

    public TdsPayeeRateHistory(
            UUID tenantId,
            String kindCode,
            TdsRateOperation operation,
            TdsPayeeRateValues before,
            TdsPayeeRateValues after,
            boolean belowSuggestion,
            String reason,
            UUID changedBy) {
        this.tenantId = tenantId;
        this.kindCode = kindCode;
        this.operation = operation;
        this.before = before;
        this.after = after;
        this.belowSuggestion = belowSuggestion;
        this.reason = reason;
        this.changedAt = Instant.now();
        this.changedBy = changedBy != null ? changedBy : new UUID(0L, 0L);
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public String getKindCode() {
        return kindCode;
    }

    public TdsRateOperation getOperation() {
        return operation;
    }

    public TdsPayeeRateValues getBefore() {
        return before;
    }

    public TdsPayeeRateValues getAfter() {
        return after;
    }

    public boolean isBelowSuggestion() {
        return belowSuggestion;
    }

    public String getReason() {
        return reason;
    }

    public Instant getChangedAt() {
        return changedAt;
    }

    public UUID getChangedBy() {
        return changedBy;
    }
}
