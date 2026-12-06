package com.infinevo.payroll.challan;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * A quarter whose TDS return has been filed, with its 15-digit token number (W-89, V225). One per form, year and quarter
 * ({@code uk_tds_return_form_quarter}, V308): Form 138 and Form 140 of a quarter are filed separately (W-125.10).
 */
@Entity
@Table(name = "tds_return", schema = "payroll")
public class TdsReturn {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Convert(converter = TdsFormConverter.class)
    @Column(name = "form", nullable = false, length = 3, updatable = false)
    private TdsForm form = TdsForm.F138;

    @Column(name = "financial_year", nullable = false, length = 9, updatable = false)
    private String financialYear;

    @Column(name = "quarter", nullable = false, length = 2, updatable = false)
    private String quarter;

    @Column(name = "token_number", nullable = false, length = 15)
    private String tokenNumber;

    @Column(name = "filed_on", nullable = false)
    private LocalDate filedOn;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "created_by", nullable = false, length = 100, updatable = false)
    private String createdBy = "system";

    protected TdsReturn() {}

    /** A Form 138 quarter, as before W-125.10. */
    public TdsReturn(UUID tenantId, TdsQuarter quarter, String tokenNumber, LocalDate filedOn, String createdBy) {
        this(tenantId, TdsForm.F138, quarter, tokenNumber, filedOn, createdBy);
    }

    public TdsReturn(
            UUID tenantId, TdsForm form, TdsQuarter quarter, String tokenNumber, LocalDate filedOn, String createdBy) {
        this.tenantId = tenantId;
        this.form = form;
        this.financialYear = quarter.financialYear().label();
        this.quarter = quarter.quarter();
        this.tokenNumber = tokenNumber;
        this.filedOn = filedOn;
        this.createdBy = createdBy;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public TdsForm getForm() {
        return form;
    }

    public String getFinancialYear() {
        return financialYear;
    }

    public String getQuarter() {
        return quarter;
    }

    public String getTokenNumber() {
        return tokenNumber;
    }

    public LocalDate getFiledOn() {
        return filedOn;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public String getCreatedBy() {
        return createdBy;
    }
}
