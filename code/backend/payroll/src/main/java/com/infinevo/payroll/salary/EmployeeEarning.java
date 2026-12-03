package com.infinevo.payroll.salary;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Employee earning component entity in a CTC version (W-26.2); payout months and the in-CTC
 * override of a variable line (W-124.1).
 */
@Entity
@Table(
        name = "employee_earning",
        schema = "payroll",
        indexes = {
            @Index(name = "idx_employee_earning_tenant_structure", columnList = "tenant_id, ctc_structure_id"),
            @Index(name = "idx_employee_earning_tenant_component", columnList = "tenant_id, component_id")
        })
public class EmployeeEarning extends EmployeeSalaryComponent {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "ctc_structure_id", nullable = false)
    private CtcStructure ctcStructure;

    @Column(name = "earning_frequency", length = 16)
    private String earningFrequency;

    /** W-124.1: the months a variable line pays and the amount each; empty for every other line. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payouts")
    private List<PayoutMonth> payouts;

    /** W-124.1: this employee's in-CTC choice for a variable line; null means the component's setting. */
    @Column(name = "is_included_in_ctc")
    private Boolean includedInCtc;

    /** W-124.2: "Up to ₹X, based on performance" on a variable line; null shows no note. */
    @Column(name = "up_to_amount", precision = 19, scale = 4)
    private BigDecimal upToAmount;

    protected EmployeeEarning() {}

    public EmployeeEarning(UUID tenantId, UUID componentId, CtcStructure ctcStructure, String actor) {
        super(tenantId, componentId, actor);
        this.ctcStructure = ctcStructure;
    }

    public CtcStructure getCtcStructure() {
        return ctcStructure;
    }

    public void setCtcStructure(CtcStructure ctcStructure) {
        this.ctcStructure = ctcStructure;
    }

    public String getEarningFrequency() {
        return earningFrequency;
    }

    public void setEarningFrequency(String earningFrequency) {
        this.earningFrequency = earningFrequency;
    }

    public List<PayoutMonth> getPayouts() {
        return payouts == null ? List.of() : payouts;
    }

    public void setPayouts(List<PayoutMonth> payouts) {
        this.payouts = payouts == null || payouts.isEmpty() ? null : new ArrayList<>(payouts);
    }

    public Boolean getIncludedInCtc() {
        return includedInCtc;
    }

    public void setIncludedInCtc(Boolean includedInCtc) {
        this.includedInCtc = includedInCtc;
    }

    public BigDecimal getUpToAmount() {
        return upToAmount;
    }

    public void setUpToAmount(BigDecimal upToAmount) {
        this.upToAmount = upToAmount;
    }
}
