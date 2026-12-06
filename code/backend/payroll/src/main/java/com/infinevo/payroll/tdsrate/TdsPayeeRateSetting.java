package com.infinevo.payroll.tdsrate;

import com.infinevo.shared.audit.Audited;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * The company's own values for one payment kind (W-125.5, {@code payroll/V305.1__tds_payee_rates.sql:17-38}). A kind
 * with no row uses the suggestion. One row per kind per tenant.
 */
@Entity
@Table(name = "tds_payee_rate_setting", schema = "payroll")
@Audited
public class TdsPayeeRateSetting {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "kind_code", length = 32, nullable = false, updatable = false)
    private String kindCode;

    @Column(name = "rate_percent", precision = 5, scale = 2, nullable = false)
    private BigDecimal ratePercent;

    @Column(name = "single_bill_threshold", precision = 19, scale = 4)
    private BigDecimal singleBillThreshold;

    @Column(name = "annual_threshold", precision = 19, scale = 4)
    private BigDecimal annualThreshold;

    @Column(name = "no_pan_rate_percent", precision = 5, scale = 2, nullable = false)
    private BigDecimal noPanRatePercent;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", length = 100, nullable = false, updatable = false)
    private String createdBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by", length = 100, nullable = false)
    private String updatedBy;

    protected TdsPayeeRateSetting() {}

    public TdsPayeeRateSetting(UUID tenantId, String kindCode, TdsPayeeRateValues values, String actor) {
        this.tenantId = tenantId;
        this.kindCode = kindCode;
        this.createdAt = Instant.now();
        this.createdBy = actor != null ? actor : "system";
        apply(values, this.createdBy);
    }

    /** Replaces the four values. */
    public void update(TdsPayeeRateValues values, String actor) {
        apply(values, actor != null ? actor : "system");
    }

    private void apply(TdsPayeeRateValues values, String actor) {
        this.ratePercent = values.ratePercent();
        this.singleBillThreshold = values.singleBillThreshold();
        this.annualThreshold = values.annualThreshold();
        this.noPanRatePercent = values.noPanRatePercent();
        this.updatedAt = Instant.now();
        this.updatedBy = actor;
    }

    public TdsPayeeRateValues values() {
        return new TdsPayeeRateValues(ratePercent, singleBillThreshold, annualThreshold, noPanRatePercent);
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

    public BigDecimal getRatePercent() {
        return ratePercent;
    }

    public BigDecimal getSingleBillThreshold() {
        return singleBillThreshold;
    }

    public BigDecimal getAnnualThreshold() {
        return annualThreshold;
    }

    public BigDecimal getNoPanRatePercent() {
        return noPanRatePercent;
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
