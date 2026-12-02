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
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * A full and final settlement in {@code payroll.fnf_settlement} (W-90.3): who, when, why, the choices
 * HR made and the totals. Its lines are {@link FnfSettlementLine}.
 */
@Entity
@Audited
@Table(name = "fnf_settlement", schema = "payroll")
public class FnfSettlement {

    private static final String ACTOR_SYSTEM = "system";

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "employee_id", nullable = false, updatable = false)
    private UUID employeeId;

    @Column(name = "last_working_day", nullable = false)
    private LocalDate lastWorkingDay;

    @Column(name = "notice_given_on")
    private LocalDate noticeGivenOn;

    @Enumerated(EnumType.STRING)
    @Column(name = "reason", nullable = false, length = 20)
    private SettlementReason reason;

    @Column(name = "required_notice_days")
    private Integer requiredNoticeDays;

    @Column(name = "is_salary_held", nullable = false)
    private boolean salaryHeld;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private SettlementStatus status = SettlementStatus.DRAFT;

    @Column(name = "total_earnings", nullable = false, precision = 14, scale = 2)
    private BigDecimal totalEarnings = zero();

    @Column(name = "total_deductions", nullable = false, precision = 14, scale = 2)
    private BigDecimal totalDeductions = zero();

    @Column(name = "net_payable", nullable = false, precision = 14, scale = 2)
    private BigDecimal netPayable = zero();

    @Column(name = "recoverable_from_employee", nullable = false, precision = 14, scale = 2)
    private BigDecimal recoverableFromEmployee = zero();

    @Column(name = "tax_note", length = 500)
    private String taxNote;

    @Column(name = "payrun_id")
    private UUID payrunId;

    @Column(name = "gratuity_settlement_id")
    private UUID gratuitySettlementId;

    @Column(name = "is_gratuity_record_created", nullable = false)
    private boolean gratuityRecordCreated;

    @Column(name = "draft_notes", columnDefinition = "TEXT")
    private String draftNotes;

    @Column(name = "approved_by", length = 100)
    private String approvedBy;

    @Column(name = "approved_at")
    private Instant approvedAt;

    @Column(name = "paid_at")
    private Instant paidAt;

    @Column(name = "cancelled_by", length = 100)
    private String cancelledBy;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Column(name = "cancel_reason", length = 500)
    private String cancelReason;

    /**
     * YYYY-MM. Set when this settlement held the last salary and was cancelled after the monthly run was
     * locked without the employee: that month is paid by nobody until HR acts.
     */
    @Column(name = "unpaid_salary_month", length = 7)
    private String unpaidSalaryMonth;

    /**
     * The TDS the monthly run of the exit month had deducted when this settlement was approved; the final
     * tax was worked out net of it. Null while the settlement is a draft.
     */
    @Column(name = "exit_month_run_tds", precision = 14, scale = 2)
    private BigDecimal exitMonthRunTds;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", nullable = false, length = 100, updatable = false)
    private String createdBy = ACTOR_SYSTEM;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by", nullable = false, length = 100)
    private String updatedBy = ACTOR_SYSTEM;

    protected FnfSettlement() {}

    public FnfSettlement(UUID tenantId, UUID employeeId, String createdBy) {
        this.tenantId = tenantId;
        this.employeeId = employeeId;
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

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public UUID getEmployeeId() {
        return employeeId;
    }

    public LocalDate getLastWorkingDay() {
        return lastWorkingDay;
    }

    public void setLastWorkingDay(LocalDate lastWorkingDay) {
        this.lastWorkingDay = lastWorkingDay;
    }

    public LocalDate getNoticeGivenOn() {
        return noticeGivenOn;
    }

    public void setNoticeGivenOn(LocalDate noticeGivenOn) {
        this.noticeGivenOn = noticeGivenOn;
    }

    public SettlementReason getReason() {
        return reason;
    }

    public void setReason(SettlementReason reason) {
        this.reason = reason;
    }

    public Integer getRequiredNoticeDays() {
        return requiredNoticeDays;
    }

    public void setRequiredNoticeDays(Integer requiredNoticeDays) {
        this.requiredNoticeDays = requiredNoticeDays;
    }

    public boolean isSalaryHeld() {
        return salaryHeld;
    }

    public void setSalaryHeld(boolean salaryHeld) {
        this.salaryHeld = salaryHeld;
    }

    public SettlementStatus getStatus() {
        return status;
    }

    public void setStatus(SettlementStatus status) {
        this.status = status;
    }

    public BigDecimal getTotalEarnings() {
        return totalEarnings;
    }

    public void setTotalEarnings(BigDecimal totalEarnings) {
        this.totalEarnings = totalEarnings;
    }

    public BigDecimal getTotalDeductions() {
        return totalDeductions;
    }

    public void setTotalDeductions(BigDecimal totalDeductions) {
        this.totalDeductions = totalDeductions;
    }

    public BigDecimal getNetPayable() {
        return netPayable;
    }

    public void setNetPayable(BigDecimal netPayable) {
        this.netPayable = netPayable;
    }

    public BigDecimal getRecoverableFromEmployee() {
        return recoverableFromEmployee;
    }

    public void setRecoverableFromEmployee(BigDecimal recoverableFromEmployee) {
        this.recoverableFromEmployee = recoverableFromEmployee;
    }

    public String getTaxNote() {
        return taxNote;
    }

    public void setTaxNote(String taxNote) {
        this.taxNote = taxNote;
    }

    public UUID getPayrunId() {
        return payrunId;
    }

    public void setPayrunId(UUID payrunId) {
        this.payrunId = payrunId;
    }

    public UUID getGratuitySettlementId() {
        return gratuitySettlementId;
    }

    public void setGratuitySettlementId(UUID gratuitySettlementId) {
        this.gratuitySettlementId = gratuitySettlementId;
    }

    public boolean isGratuityRecordCreated() {
        return gratuityRecordCreated;
    }

    public void setGratuityRecordCreated(boolean gratuityRecordCreated) {
        this.gratuityRecordCreated = gratuityRecordCreated;
    }

    public String getDraftNotes() {
        return draftNotes;
    }

    public void setDraftNotes(String draftNotes) {
        this.draftNotes = draftNotes;
    }

    public String getApprovedBy() {
        return approvedBy;
    }

    public void setApprovedBy(String approvedBy) {
        this.approvedBy = approvedBy;
    }

    public Instant getApprovedAt() {
        return approvedAt;
    }

    public void setApprovedAt(Instant approvedAt) {
        this.approvedAt = approvedAt;
    }

    public Instant getPaidAt() {
        return paidAt;
    }

    public void setPaidAt(Instant paidAt) {
        this.paidAt = paidAt;
    }

    public String getCancelledBy() {
        return cancelledBy;
    }

    public void setCancelledBy(String cancelledBy) {
        this.cancelledBy = cancelledBy;
    }

    public Instant getCancelledAt() {
        return cancelledAt;
    }

    public void setCancelledAt(Instant cancelledAt) {
        this.cancelledAt = cancelledAt;
    }

    public String getCancelReason() {
        return cancelReason;
    }

    public void setCancelReason(String cancelReason) {
        this.cancelReason = cancelReason;
    }

    public String getUnpaidSalaryMonth() {
        return unpaidSalaryMonth;
    }

    public void setUnpaidSalaryMonth(String unpaidSalaryMonth) {
        this.unpaidSalaryMonth = unpaidSalaryMonth;
    }

    public BigDecimal getExitMonthRunTds() {
        return exitMonthRunTds;
    }

    public void setExitMonthRunTds(BigDecimal exitMonthRunTds) {
        this.exitMonthRunTds = exitMonthRunTds;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public void setUpdatedBy(String updatedBy) {
        this.updatedBy = (updatedBy != null && !updatedBy.isBlank()) ? updatedBy : ACTOR_SYSTEM;
    }

    /**
     * Marks the settlement changed even when only its lines were, so every save moves the version and two
     * people changing lines at once cannot both win.
     */
    public void touch(String updatedBy) {
        setUpdatedBy(updatedBy);
        this.updatedAt = Instant.now();
    }
}
