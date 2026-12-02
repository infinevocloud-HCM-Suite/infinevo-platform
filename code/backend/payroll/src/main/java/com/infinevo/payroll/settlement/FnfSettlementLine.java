package com.infinevo.payroll.settlement;

import com.infinevo.shared.audit.Audited;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

/**
 * One earning or deduction of a settlement in {@code payroll.fnf_settlement_line} (W-90.3). The drafted
 * amount is kept beside the amount in force, with the reason for any change and who made it.
 */
@Entity
@Audited
@Table(name = "fnf_settlement_line", schema = "payroll")
public class FnfSettlementLine {

    private static final String ACTOR_SYSTEM = "system";

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "settlement_id", nullable = false, updatable = false)
    private UUID settlementId;

    @Enumerated(EnumType.STRING)
    @Column(name = "code", nullable = false, length = 30, updatable = false)
    private SettlementLineCode code;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, length = 10, updatable = false)
    private SettlementLineKind kind;

    @Enumerated(EnumType.STRING)
    @Column(name = "origin", nullable = false, length = 10, updatable = false)
    private SettlementLineOrigin origin;

    @Column(name = "label", nullable = false, length = 120)
    private String label;

    @Enumerated(EnumType.STRING)
    @Column(name = "deduction_type", length = 20)
    private SettlementDeductionType deductionType;

    @Column(name = "drafted_amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal draftedAmount = zero();

    @Column(name = "amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal amount = zero();

    @Column(name = "tax_exempt_amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal taxExemptAmount = zero();

    @Column(name = "is_taxable", nullable = false)
    private boolean taxable = true;

    @Column(name = "is_included", nullable = false)
    private boolean included = true;

    @Column(name = "is_amount_changed", nullable = false)
    private boolean amountChanged;

    @Column(name = "change_reason", length = 500)
    private String changeReason;

    @Column(name = "changed_by", length = 100)
    private String changedBy;

    @Column(name = "changed_at")
    private Instant changedAt;

    @Column(name = "workings", columnDefinition = "TEXT")
    private String workings;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", nullable = false, length = 100, updatable = false)
    private String createdBy = ACTOR_SYSTEM;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by", nullable = false, length = 100)
    private String updatedBy = ACTOR_SYSTEM;

    protected FnfSettlementLine() {}

    public FnfSettlementLine(
            UUID tenantId,
            UUID settlementId,
            SettlementLineCode code,
            SettlementLineKind kind,
            SettlementLineOrigin origin,
            String createdBy) {
        this.tenantId = tenantId;
        this.settlementId = settlementId;
        this.code = code;
        this.kind = kind;
        this.origin = origin;
        this.sortOrder = code.sortOrder();
        this.createdBy = (createdBy != null && !createdBy.isBlank()) ? createdBy : ACTOR_SYSTEM;
        this.updatedBy = this.createdBy;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    private static BigDecimal zero() {
        return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    }

    /** What this line adds to taxable income: nothing when switched off, a deduction, or not taxable. */
    public BigDecimal taxablePart() {
        if (!included || kind != SettlementLineKind.EARNING || !taxable) {
            return zero();
        }
        return amount.subtract(taxExemptAmount).max(BigDecimal.ZERO);
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    /** A line drafted before its settlement was saved is given the settlement here, before it is saved itself. */
    void attachTo(UUID settlementId) {
        this.settlementId = settlementId;
    }

    public UUID getSettlementId() {
        return settlementId;
    }

    public SettlementLineCode getCode() {
        return code;
    }

    public SettlementLineKind getKind() {
        return kind;
    }

    public SettlementLineOrigin getOrigin() {
        return origin;
    }

    public String getLabel() {
        return label;
    }

    public void setLabel(String label) {
        this.label = label;
    }

    public SettlementDeductionType getDeductionType() {
        return deductionType;
    }

    public void setDeductionType(SettlementDeductionType deductionType) {
        this.deductionType = deductionType;
    }

    public BigDecimal getDraftedAmount() {
        return draftedAmount;
    }

    public void setDraftedAmount(BigDecimal draftedAmount) {
        this.draftedAmount = draftedAmount;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount;
    }

    public BigDecimal getTaxExemptAmount() {
        return taxExemptAmount;
    }

    public void setTaxExemptAmount(BigDecimal taxExemptAmount) {
        this.taxExemptAmount = taxExemptAmount;
    }

    public boolean isTaxable() {
        return taxable;
    }

    public void setTaxable(boolean taxable) {
        this.taxable = taxable;
    }

    public boolean isIncluded() {
        return included;
    }

    public void setIncluded(boolean included) {
        this.included = included;
    }

    public boolean isAmountChanged() {
        return amountChanged;
    }

    public void setAmountChanged(boolean amountChanged) {
        this.amountChanged = amountChanged;
    }

    public String getChangeReason() {
        return changeReason;
    }

    public void setChangeReason(String changeReason) {
        this.changeReason = changeReason;
    }

    public String getChangedBy() {
        return changedBy;
    }

    public void setChangedBy(String changedBy) {
        this.changedBy = changedBy;
    }

    public Instant getChangedAt() {
        return changedAt;
    }

    public void setChangedAt(Instant changedAt) {
        this.changedAt = changedAt;
    }

    public String getWorkings() {
        return workings;
    }

    public void setWorkings(String workings) {
        this.workings = workings;
    }

    public int getSortOrder() {
        return sortOrder;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setUpdatedBy(String updatedBy) {
        this.updatedBy = (updatedBy != null && !updatedBy.isBlank()) ? updatedBy : ACTOR_SYSTEM;
    }
}
