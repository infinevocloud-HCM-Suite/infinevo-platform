package com.infinevo.payroll.challan;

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
import java.util.Objects;
import java.util.UUID;

/**
 * How much of a Form 140 challan covers one row of the payee TDS deduction ledger (W-125.10, V308
 * {@code payroll.tds_challan_payee_allocation}); the payee counterpart of {@link TdsChallanAllocation}.
 */
@Entity
@Audited
@Table(
        name = "tds_challan_payee_allocation",
        schema = "payroll",
        indexes = {
            @Index(
                    name = "uk_tds_challan_payee_alloc_challan_deduction",
                    columnList = "tenant_id, challan_id, deduction_id",
                    unique = true),
            @Index(name = "idx_tds_challan_payee_alloc_deduction", columnList = "tenant_id, deduction_id")
        })
public class TdsChallanPayeeAllocation {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "challan_id", nullable = false, updatable = false)
    private UUID challanId;

    @Column(name = "deduction_id", nullable = false, updatable = false)
    private UUID deductionId;

    @Column(name = "allocated_tax", nullable = false, precision = 14, scale = 2)
    private BigDecimal allocatedTax = BigDecimal.ZERO;

    @Column(name = "allocated_surcharge", nullable = false, precision = 14, scale = 2)
    private BigDecimal allocatedSurcharge = BigDecimal.ZERO;

    @Column(name = "allocated_cess", nullable = false, precision = 14, scale = 2)
    private BigDecimal allocatedCess = BigDecimal.ZERO;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "created_by", nullable = false, length = 100, updatable = false)
    private String createdBy = "system";

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    @Column(name = "updated_by", nullable = false, length = 100)
    private String updatedBy = "system";

    protected TdsChallanPayeeAllocation() {}

    public TdsChallanPayeeAllocation(UUID tenantId, UUID challanId, UUID deductionId, String createdBy) {
        this.tenantId = tenantId;
        this.challanId = challanId;
        this.deductionId = deductionId;
        this.createdBy = createdBy;
        this.updatedBy = createdBy;
    }

    /** Tax + surcharge + cess: what this row takes from the challan's deposit. */
    public BigDecimal total() {
        return allocatedTax.add(allocatedSurcharge).add(allocatedCess);
    }

    public void setAmounts(BigDecimal tax, BigDecimal surcharge, BigDecimal cess, String actor) {
        this.allocatedTax = tax;
        this.allocatedSurcharge = surcharge;
        this.allocatedCess = cess;
        this.updatedAt = Instant.now();
        this.updatedBy = actor;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public UUID getChallanId() {
        return challanId;
    }

    public UUID getDeductionId() {
        return deductionId;
    }

    public BigDecimal getAllocatedTax() {
        return allocatedTax;
    }

    public BigDecimal getAllocatedSurcharge() {
        return allocatedSurcharge;
    }

    public BigDecimal getAllocatedCess() {
        return allocatedCess;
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

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        TdsChallanPayeeAllocation that = (TdsChallanPayeeAllocation) o;
        return id != null && Objects.equals(id, that.id);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(id);
    }
}
