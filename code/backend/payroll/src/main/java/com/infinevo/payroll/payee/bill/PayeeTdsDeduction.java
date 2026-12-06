package com.infinevo.payroll.payee.bill;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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
 * One row of the TDS deduction ledger (W-125.7 §2 row 6, {@code payroll.payee_tds_deduction}): a taxed piece of an
 * approved bill, a catch-up of an earlier bill, or a bill left untaxed below the threshold. The id is stable: W-125.10's
 * challan allocation points at it. Insert, supersede and cancel only; {@code app_user} has no DELETE.
 */
@Entity
@Table(
        name = "payee_tds_deduction",
        schema = "payroll",
        indexes = {
            @Index(
                    name = "idx_payee_tds_deduction_tenant_fy_quarter",
                    columnList = "tenant_id, financial_year, quarter"),
            @Index(
                    name = "idx_payee_tds_deduction_tenant_payee_kind_fy",
                    columnList = "tenant_id, payee_id, kind_code, financial_year"),
            @Index(name = "idx_payee_tds_deduction_tenant_certificate", columnList = "tenant_id, certificate_id"),
            @Index(name = "idx_payee_tds_deduction_tenant_bill", columnList = "tenant_id, bill_id"),
            @Index(name = "idx_payee_tds_deduction_tenant_taxed_bill", columnList = "tenant_id, taxed_bill_id"),
            @Index(name = "idx_payee_tds_deduction_tenant_superseded_by", columnList = "tenant_id, superseded_by"),
            @Index(name = "idx_payee_tds_deduction_tenant_kind", columnList = "tenant_id, kind_code")
        })
public class PayeeTdsDeduction {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "bill_id", nullable = false, updatable = false)
    private UUID billId;

    @Column(name = "taxed_bill_id", nullable = false, updatable = false)
    private UUID taxedBillId;

    @Column(name = "payee_id", nullable = false, updatable = false)
    private UUID payeeId;

    @Column(name = "kind_code", length = 32, nullable = false, updatable = false)
    private String kindCode;

    @Column(name = "financial_year", length = 9, nullable = false, updatable = false)
    private String financialYear;

    @Column(name = "quarter", length = 2, nullable = false, updatable = false)
    private String quarter;

    @Column(name = "deduction_date", nullable = false, updatable = false)
    private LocalDate deductionDate;

    @Column(name = "amount", precision = 19, scale = 4, nullable = false, updatable = false)
    private BigDecimal amount;

    @Column(name = "rate_percent", precision = 5, scale = 2, nullable = false, updatable = false)
    private BigDecimal ratePercent;

    @Column(name = "tds_amount", precision = 19, scale = 4, nullable = false, updatable = false)
    private BigDecimal tdsAmount;

    @Enumerated(EnumType.STRING)
    @Column(name = "rate_reason", length = 16, nullable = false, updatable = false)
    private PayeeTdsRateReason rateReason;

    @Column(name = "certificate_id", updatable = false)
    private UUID certificateId;

    @Column(name = "pan_snapshot", length = 10, columnDefinition = "char(10)", updatable = false)
    private String panSnapshot;

    @Column(name = "is_catch_up", nullable = false, updatable = false)
    private boolean catchUp;

    @Column(name = "superseded_by")
    private UUID supersededBy;

    @Enumerated(EnumType.STRING)
    @Column(name = "source", length = 8, nullable = false, updatable = false)
    private PayeeTdsLedgerSource source;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", length = 100, nullable = false, updatable = false)
    private String createdBy;

    protected PayeeTdsDeduction() {}

    @SuppressWarnings("java:S107")
    public PayeeTdsDeduction(
            UUID tenantId,
            UUID billId,
            UUID taxedBillId,
            UUID payeeId,
            String kindCode,
            String financialYear,
            String quarter,
            LocalDate deductionDate,
            BigDecimal amount,
            BigDecimal ratePercent,
            BigDecimal tdsAmount,
            PayeeTdsRateReason rateReason,
            UUID certificateId,
            String panSnapshot,
            boolean catchUp,
            PayeeTdsLedgerSource source,
            String actor,
            Instant now) {
        this.tenantId = tenantId;
        this.billId = billId;
        this.taxedBillId = taxedBillId;
        this.payeeId = payeeId;
        this.kindCode = kindCode;
        this.financialYear = financialYear;
        this.quarter = quarter;
        this.deductionDate = deductionDate;
        this.amount = amount;
        this.ratePercent = ratePercent;
        this.tdsAmount = tdsAmount;
        this.rateReason = rateReason;
        this.certificateId = certificateId;
        this.panSnapshot = panSnapshot;
        this.catchUp = catchUp;
        this.source = source;
        this.createdAt = now;
        this.createdBy = actor;
    }

    void supersededBy(UUID rowId) {
        this.supersededBy = rowId;
    }

    void cancel(Instant at) {
        this.cancelledAt = at;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public UUID getBillId() {
        return billId;
    }

    public UUID getTaxedBillId() {
        return taxedBillId;
    }

    public UUID getPayeeId() {
        return payeeId;
    }

    public String getKindCode() {
        return kindCode;
    }

    public String getFinancialYear() {
        return financialYear;
    }

    public String getQuarter() {
        return quarter;
    }

    public LocalDate getDeductionDate() {
        return deductionDate;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public BigDecimal getRatePercent() {
        return ratePercent;
    }

    public BigDecimal getTdsAmount() {
        return tdsAmount;
    }

    public PayeeTdsRateReason getRateReason() {
        return rateReason;
    }

    public UUID getCertificateId() {
        return certificateId;
    }

    public String getPanSnapshot() {
        return panSnapshot;
    }

    public boolean isCatchUp() {
        return catchUp;
    }

    public UUID getSupersededBy() {
        return supersededBy;
    }

    public PayeeTdsLedgerSource getSource() {
        return source;
    }

    public Instant getCancelledAt() {
        return cancelledAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public String getCreatedBy() {
        return createdBy;
    }
}
