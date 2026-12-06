package com.infinevo.payroll.payee.bill;

import com.infinevo.shared.audit.Audited;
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
 * One bill for one payee (W-125.7 §2, {@code payroll/V307__payee_bills.sql}): amounts, the TDS worked out on approval,
 * status and payment, and W-125.9's timesheet columns. Every check lives in {@link PayeeBillServiceImpl}; this class
 * only holds the row.
 */
@Entity
@Table(
        name = "payee_bill",
        schema = "payroll",
        indexes = {
            @Index(
                    name = "idx_payee_bill_tenant_payee_kind_fy",
                    columnList = "tenant_id, payee_id, kind_code, financial_year"),
            @Index(name = "idx_payee_bill_tenant_payee_period_from", columnList = "tenant_id, payee_id, period_from"),
            @Index(name = "idx_payee_bill_tenant_status_credit_date", columnList = "tenant_id, status, credit_date"),
            @Index(name = "idx_payee_bill_tenant_caught_up_by", columnList = "tenant_id, caught_up_by_bill_id"),
            @Index(name = "idx_payee_bill_tenant_kind", columnList = "tenant_id, kind_code")
        })
@Audited
public class PayeeBill {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "payee_id", nullable = false, updatable = false)
    private UUID payeeId;

    @Column(name = "kind_code", length = 32, nullable = false)
    private String kindCode;

    @Enumerated(EnumType.STRING)
    @Column(name = "source", length = 10, nullable = false, updatable = false)
    private PayeeBillSource source;

    @Column(name = "invoice_number", length = 50)
    private String invoiceNumber;

    @Column(name = "credit_date", nullable = false)
    private LocalDate creditDate;

    @Column(name = "financial_year", length = 9, nullable = false)
    private String financialYear;

    @Column(name = "description", length = 500)
    private String description;

    @Column(name = "taxable_amount", precision = 19, scale = 4, nullable = false)
    private BigDecimal taxableAmount;

    @Column(name = "gst_amount", precision = 19, scale = 4, nullable = false)
    private BigDecimal gstAmount;

    @Column(name = "gst_shown_separately", nullable = false)
    private boolean gstShownSeparately;

    @Column(name = "tds_base", precision = 19, scale = 4, nullable = false)
    private BigDecimal tdsBase;

    @Column(name = "tds_amount", precision = 19, scale = 4, nullable = false)
    private BigDecimal tdsAmount;

    @Column(name = "tds_applied", nullable = false)
    private boolean tdsApplied;

    @Column(name = "caught_up_by_bill_id")
    private UUID caughtUpByBillId;

    @Column(name = "recovery_applied", precision = 19, scale = 4, nullable = false)
    private BigDecimal recoveryApplied;

    @Column(name = "recovery_carried", precision = 19, scale = 4, nullable = false)
    private BigDecimal recoveryCarried;

    @Column(name = "net_payable", precision = 19, scale = 4, nullable = false)
    private BigDecimal netPayable;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 10, nullable = false)
    private PayeeBillStatus status;

    @Column(name = "approved_by", length = 100)
    private String approvedBy;

    @Column(name = "approved_at")
    private Instant approvedAt;

    @Column(name = "paid_on")
    private LocalDate paidOn;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_mode", length = 16)
    private PayeeBillPaymentMode paymentMode;

    @Column(name = "payment_reference", length = 64)
    private String paymentReference;

    @Column(name = "cancelled_by", length = 100)
    private String cancelledBy;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Column(name = "cancelled_reason", length = 500)
    private String cancelledReason;

    @Column(name = "period_from")
    private LocalDate periodFrom;

    @Column(name = "period_to")
    private LocalDate periodTo;

    @Column(name = "quantity", precision = 12, scale = 2)
    private BigDecimal quantity;

    @Enumerated(EnumType.STRING)
    @Column(name = "unit", length = 10)
    private PayeeBillUnit unit;

    @Column(name = "rate", precision = 19, scale = 4)
    private BigDecimal rate;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", length = 100, nullable = false, updatable = false)
    private String createdBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by", length = 100, nullable = false)
    private String updatedBy;

    protected PayeeBill() {}

    /** A new draft. Payee and source never change after this. */
    public PayeeBill(UUID tenantId, UUID payeeId, PayeeBillSource source, String actor, Instant now) {
        this.tenantId = tenantId;
        this.payeeId = payeeId;
        this.source = source;
        this.status = PayeeBillStatus.DRAFT;
        this.gstAmount = BigDecimal.ZERO;
        this.gstShownSeparately = true;
        this.tdsBase = BigDecimal.ZERO;
        this.tdsAmount = BigDecimal.ZERO;
        this.recoveryApplied = BigDecimal.ZERO;
        this.recoveryCarried = BigDecimal.ZERO;
        this.netPayable = BigDecimal.ZERO;
        this.createdAt = now;
        this.createdBy = actor;
        this.updatedAt = now;
        this.updatedBy = actor;
    }

    void details(
            String kindCode,
            String invoiceNumber,
            LocalDate creditDate,
            String financialYear,
            String description,
            BigDecimal taxableAmount,
            BigDecimal gstAmount,
            boolean gstShownSeparately) {
        this.kindCode = kindCode;
        this.invoiceNumber = invoiceNumber;
        this.creditDate = creditDate;
        this.financialYear = financialYear;
        this.description = description;
        this.taxableAmount = taxableAmount;
        this.gstAmount = gstAmount;
        this.gstShownSeparately = gstShownSeparately;
    }

    void timesheet(LocalDate periodFrom, LocalDate periodTo, BigDecimal quantity, PayeeBillUnit unit, BigDecimal rate) {
        this.periodFrom = periodFrom;
        this.periodTo = periodTo;
        this.quantity = quantity;
        this.unit = unit;
        this.rate = rate;
    }

    /** The TDS figures: previewed on a draft, fixed on approval. */
    void figures(
            BigDecimal tdsBase,
            BigDecimal tdsAmount,
            boolean tdsApplied,
            BigDecimal recoveryApplied,
            BigDecimal recoveryCarried,
            BigDecimal netPayable) {
        this.tdsBase = tdsBase;
        this.tdsAmount = tdsAmount;
        this.tdsApplied = tdsApplied;
        this.recoveryApplied = recoveryApplied;
        this.recoveryCarried = recoveryCarried;
        this.netPayable = netPayable;
    }

    void approve(String actor, Instant at) {
        this.status = PayeeBillStatus.APPROVED;
        this.approvedBy = actor;
        this.approvedAt = at;
    }

    void paid(LocalDate on, PayeeBillPaymentMode mode, String reference) {
        this.status = PayeeBillStatus.PAID;
        this.paidOn = on;
        this.paymentMode = mode;
        this.paymentReference = reference;
    }

    void cancel(String actor, Instant at, String reason) {
        this.status = PayeeBillStatus.CANCELLED;
        this.cancelledBy = actor;
        this.cancelledAt = at;
        this.cancelledReason = reason;
    }

    void caughtUpBy(UUID billId) {
        this.caughtUpByBillId = billId;
    }

    void touched(String actor, Instant at) {
        this.updatedAt = at;
        this.updatedBy = actor;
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

    public String getKindCode() {
        return kindCode;
    }

    public PayeeBillSource getSource() {
        return source;
    }

    public String getInvoiceNumber() {
        return invoiceNumber;
    }

    public LocalDate getCreditDate() {
        return creditDate;
    }

    public String getFinancialYear() {
        return financialYear;
    }

    public String getDescription() {
        return description;
    }

    public BigDecimal getTaxableAmount() {
        return taxableAmount;
    }

    public BigDecimal getGstAmount() {
        return gstAmount;
    }

    public boolean isGstShownSeparately() {
        return gstShownSeparately;
    }

    public BigDecimal getTdsBase() {
        return tdsBase;
    }

    public BigDecimal getTdsAmount() {
        return tdsAmount;
    }

    public boolean isTdsApplied() {
        return tdsApplied;
    }

    public UUID getCaughtUpByBillId() {
        return caughtUpByBillId;
    }

    public BigDecimal getRecoveryApplied() {
        return recoveryApplied;
    }

    public BigDecimal getRecoveryCarried() {
        return recoveryCarried;
    }

    public BigDecimal getNetPayable() {
        return netPayable;
    }

    public PayeeBillStatus getStatus() {
        return status;
    }

    public String getApprovedBy() {
        return approvedBy;
    }

    public Instant getApprovedAt() {
        return approvedAt;
    }

    public LocalDate getPaidOn() {
        return paidOn;
    }

    public PayeeBillPaymentMode getPaymentMode() {
        return paymentMode;
    }

    public String getPaymentReference() {
        return paymentReference;
    }

    public String getCancelledBy() {
        return cancelledBy;
    }

    public Instant getCancelledAt() {
        return cancelledAt;
    }

    public String getCancelledReason() {
        return cancelledReason;
    }

    public LocalDate getPeriodFrom() {
        return periodFrom;
    }

    public LocalDate getPeriodTo() {
        return periodTo;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }

    public PayeeBillUnit getUnit() {
        return unit;
    }

    public BigDecimal getRate() {
        return rate;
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
