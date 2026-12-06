package com.infinevo.payroll.tdsrate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

/**
 * Read-only mapping of {@code reference.tds_payment_kind_rule} (W-125.5,
 * {@code reference/V305__tds_payment_kinds.sql:29-54}): the suggested rate, threshold rule, thresholds and no-PAN rate
 * of a kind, dated by {@code effective_from} so a later Finance Act adds a row instead of editing code.
 */
@Entity
@Table(name = "tds_payment_kind_rule", schema = "reference")
@Immutable
public class TdsPaymentKindRule {

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @Column(name = "kind_code", length = 32, nullable = false)
    private String kindCode;

    @Column(name = "effective_from", nullable = false)
    private LocalDate effectiveFrom;

    @Column(name = "effective_to")
    private LocalDate effectiveTo;

    @Column(name = "suggested_rate", precision = 5, scale = 2, nullable = false)
    private BigDecimal suggestedRate;

    @Enumerated(EnumType.STRING)
    @Column(name = "threshold_rule", length = 16, nullable = false)
    private TdsThresholdRule thresholdRule;

    @Column(name = "single_bill_threshold", precision = 19, scale = 4)
    private BigDecimal singleBillThreshold;

    @Column(name = "annual_threshold", precision = 19, scale = 4)
    private BigDecimal annualThreshold;

    @Column(name = "no_pan_rate", precision = 5, scale = 2, nullable = false)
    private BigDecimal noPanRate;

    protected TdsPaymentKindRule() {}

    /** For tests: the reference rows are seeded by the migration, never written by the application. */
    TdsPaymentKindRule(
            String kindCode,
            LocalDate effectiveFrom,
            LocalDate effectiveTo,
            BigDecimal suggestedRate,
            TdsThresholdRule thresholdRule,
            BigDecimal singleBillThreshold,
            BigDecimal annualThreshold,
            BigDecimal noPanRate) {
        this.id = UUID.randomUUID();
        this.kindCode = kindCode;
        this.effectiveFrom = effectiveFrom;
        this.effectiveTo = effectiveTo;
        this.suggestedRate = suggestedRate;
        this.thresholdRule = thresholdRule;
        this.singleBillThreshold = singleBillThreshold;
        this.annualThreshold = annualThreshold;
        this.noPanRate = noPanRate;
    }

    /** Whether this rule is in force on {@code day}: from {@code effective_from}, to {@code effective_to} inclusive. */
    public boolean inForceOn(LocalDate day) {
        return !effectiveFrom.isAfter(day) && (effectiveTo == null || !effectiveTo.isBefore(day));
    }

    /** The suggestion as the four values a company row holds. */
    public TdsPayeeRateValues suggestion() {
        return new TdsPayeeRateValues(suggestedRate, singleBillThreshold, annualThreshold, noPanRate);
    }

    public UUID getId() {
        return id;
    }

    public String getKindCode() {
        return kindCode;
    }

    public LocalDate getEffectiveFrom() {
        return effectiveFrom;
    }

    public LocalDate getEffectiveTo() {
        return effectiveTo;
    }

    public BigDecimal getSuggestedRate() {
        return suggestedRate;
    }

    public TdsThresholdRule getThresholdRule() {
        return thresholdRule;
    }

    public BigDecimal getSingleBillThreshold() {
        return singleBillThreshold;
    }

    public BigDecimal getAnnualThreshold() {
        return annualThreshold;
    }

    public BigDecimal getNoPanRate() {
        return noPanRate;
    }
}
