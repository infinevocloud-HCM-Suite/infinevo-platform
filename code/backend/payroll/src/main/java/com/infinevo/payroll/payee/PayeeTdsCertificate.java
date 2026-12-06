package com.infinevo.payroll.payee;

import com.infinevo.shared.audit.Audited;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * A lower-deduction certificate (Form 128 / s.395) for one payee and one payment kind (W-125.6 §2 row 7,
 * {@code payroll/V306__payees.sql:107-125}). A rate of 0 is a nil-deduction certificate. A retired certificate is
 * kept, with {@code retired_at}, and never applies again.
 */
@Entity
@Table(
        name = "payee_tds_certificate",
        schema = "payroll",
        indexes = {
            @Index(
                    name = "idx_payee_tds_certificate_tenant_payee_kind_from",
                    columnList = "tenant_id, payee_id, kind_code, valid_from"),
            @Index(name = "idx_payee_tds_certificate_tenant_kind", columnList = "tenant_id, kind_code")
        })
@Audited
public class PayeeTdsCertificate {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "payee_id", nullable = false, updatable = false)
    private UUID payeeId;

    @Column(name = "certificate_number", length = 32, nullable = false)
    private String certificateNumber;

    @Column(name = "kind_code", length = 32, nullable = false)
    private String kindCode;

    @Column(name = "rate_percent", precision = 5, scale = 2, nullable = false)
    private BigDecimal ratePercent;

    @Column(name = "valid_from", nullable = false)
    private LocalDate validFrom;

    @Column(name = "valid_to", nullable = false)
    private LocalDate validTo;

    @Column(name = "amount_limit", precision = 19, scale = 4, nullable = false)
    private BigDecimal amountLimit;

    @Column(name = "retired_at")
    private Instant retiredAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", length = 100, nullable = false, updatable = false)
    private String createdBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by", length = 100, nullable = false)
    private String updatedBy;

    protected PayeeTdsCertificate() {}

    public PayeeTdsCertificate(UUID tenantId, UUID payeeId, String actor) {
        this.tenantId = tenantId;
        this.payeeId = payeeId;
        this.createdAt = Instant.now();
        this.createdBy = actor;
        this.updatedAt = this.createdAt;
        this.updatedBy = actor;
    }

    void apply(
            String certificateNumber,
            String kindCode,
            BigDecimal ratePercent,
            LocalDate validFrom,
            LocalDate validTo,
            BigDecimal amountLimit,
            String actor) {
        this.certificateNumber = certificateNumber;
        this.kindCode = kindCode;
        this.ratePercent = ratePercent;
        this.validFrom = validFrom;
        this.validTo = validTo;
        this.amountLimit = amountLimit;
        this.updatedAt = Instant.now();
        this.updatedBy = actor;
    }

    void retire(String actor) {
        this.retiredAt = Instant.now();
        this.updatedAt = this.retiredAt;
        this.updatedBy = actor;
    }

    public boolean isRetired() {
        return retiredAt != null;
    }

    /** In force on {@code day}: not retired and {@code valid_from <= day <= valid_to}. */
    public boolean inForceOn(LocalDate day) {
        return retiredAt == null && !day.isBefore(validFrom) && !day.isAfter(validTo);
    }

    /** True when the two periods share at least one day. */
    static boolean overlaps(LocalDate from1, LocalDate to1, LocalDate from2, LocalDate to2) {
        return !from1.isAfter(to2) && !from2.isAfter(to1);
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public UUID getPayeeId() {
        return payeeId;
    }

    public String getCertificateNumber() {
        return certificateNumber;
    }

    public String getKindCode() {
        return kindCode;
    }

    public BigDecimal getRatePercent() {
        return ratePercent;
    }

    public LocalDate getValidFrom() {
        return validFrom;
    }

    public LocalDate getValidTo() {
        return validTo;
    }

    public BigDecimal getAmountLimit() {
        return amountLimit;
    }

    public Instant getRetiredAt() {
        return retiredAt;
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
