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
import java.util.UUID;

/**
 * One line of a payee bill (W-125.7 §2 row 1a, {@code payroll.payee_bill_line}): a fixed-fee bill has one
 * {@code LUMP_SUM} line; a timesheet bill one per project (W-125.9). Editable only while the bill is a draft.
 */
@Entity
@Table(
        name = "payee_bill_line",
        schema = "payroll",
        indexes = {
            @Index(
                    name = "uk_payee_bill_line_tenant_bill_line",
                    columnList = "tenant_id, bill_id, line_no",
                    unique = true)
        })
public class PayeeBillLine {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "bill_id", nullable = false, updatable = false)
    private UUID billId;

    @Column(name = "line_no", nullable = false)
    private int lineNo;

    @Column(name = "description", length = 500, nullable = false)
    private String description;

    @Column(name = "quantity", precision = 12, scale = 2, nullable = false)
    private BigDecimal quantity;

    @Enumerated(EnumType.STRING)
    @Column(name = "unit", length = 10, nullable = false)
    private PayeeBillUnit unit;

    @Column(name = "rate", precision = 19, scale = 4, nullable = false)
    private BigDecimal rate;

    @Column(name = "amount", precision = 19, scale = 4, nullable = false)
    private BigDecimal amount;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", length = 100, nullable = false, updatable = false)
    private String createdBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by", length = 100, nullable = false)
    private String updatedBy;

    protected PayeeBillLine() {}

    public PayeeBillLine(
            UUID tenantId,
            UUID billId,
            int lineNo,
            String description,
            BigDecimal quantity,
            PayeeBillUnit unit,
            BigDecimal rate,
            BigDecimal amount,
            String actor,
            Instant now) {
        this.tenantId = tenantId;
        this.billId = billId;
        this.lineNo = lineNo;
        this.description = description;
        this.quantity = quantity;
        this.unit = unit;
        this.rate = rate;
        this.amount = amount;
        this.createdAt = now;
        this.createdBy = actor;
        this.updatedAt = now;
        this.updatedBy = actor;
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

    public int getLineNo() {
        return lineNo;
    }

    public String getDescription() {
        return description;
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

    public BigDecimal getAmount() {
        return amount;
    }
}
