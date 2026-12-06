package com.infinevo.payroll.payee;

import com.infinevo.core.employee.detail.BankAccountType;
import com.infinevo.core.employee.detail.PaymentMode;
import com.infinevo.core.employee.detail.TransferType;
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
 * A consultant, contractor or director paid outside the pay run (W-125.6 §2, {@code payroll/V306__payees.sql:17-79}).
 *
 * <p>A {@link PayeeType#LINKED} payee points at an employee and holds no PAN and no bank: those are read from the
 * employee's own records ({@link PayeeView}). An {@link PayeeType#OUTSIDE} payee holds its own. The bank columns keep
 * the names {@code bank_account_number} and {@code ifsc_code}, which the audit writer redacts
 * ({@code shared/audit/AuditWriter.java:58,74-75}); {@code pan} is redacted as a whole word.
 *
 * <p>All checks live in {@link PayeeServiceImpl}; this class only holds the row.
 */
@Entity
@Table(
        name = "payee",
        schema = "payroll",
        indexes = {
            @Index(name = "idx_payee_tenant_status", columnList = "tenant_id, status"),
            @Index(name = "idx_payee_tenant_pan", columnList = "tenant_id, pan"),
            @Index(name = "idx_payee_tenant_employee", columnList = "tenant_id, employee_id"),
            @Index(name = "idx_payee_tenant_default_kind", columnList = "tenant_id, default_kind_code")
        })
@Audited
public class Payee {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Enumerated(EnumType.STRING)
    @Column(name = "payee_type", length = 8, nullable = false, updatable = false)
    private PayeeType payeeType;

    @Column(name = "employee_id", updatable = false)
    private UUID employeeId;

    @Column(name = "legal_name", length = 200)
    private String legalName;

    @Enumerated(EnumType.STRING)
    @Column(name = "constitution", length = 12, nullable = false)
    private PayeeConstitution constitution;

    @Column(name = "pan", length = 10, columnDefinition = "char(10)")
    private String pan;

    @Column(name = "pan_inoperative", nullable = false)
    private boolean panInoperative;

    @Column(name = "gstin", length = 15)
    private String gstin;

    @Column(name = "email", length = 254)
    private String email;

    @Column(name = "phone", length = 20)
    private String phone;

    @Column(name = "address", length = 500)
    private String address;

    @Column(name = "default_kind_code", length = 32, nullable = false)
    private String defaultKindCode;

    @Column(name = "own_rate_percent", precision = 5, scale = 2)
    private BigDecimal ownRatePercent;

    @Column(name = "own_rate_reason", length = 500)
    private String ownRateReason;

    @Enumerated(EnumType.STRING)
    @Column(name = "fee_basis", length = 8)
    private PayeeFeeBasis feeBasis;

    @Column(name = "fee_rate", precision = 19, scale = 4)
    private BigDecimal feeRate;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_mode", length = 32)
    private PaymentMode paymentMode;

    @Column(name = "account_holder_name", length = 100)
    private String accountHolderName;

    @Column(name = "bank_name", length = 128)
    private String bankName;

    @Column(name = "ifsc_code", length = 20)
    private String ifscCode;

    @Column(name = "bank_account_number", length = 64)
    private String bankAccountNumber;

    @Enumerated(EnumType.STRING)
    @Column(name = "bank_account_type", length = 32)
    private BankAccountType bankAccountType;

    @Enumerated(EnumType.STRING)
    @Column(name = "transfer_type", length = 16)
    private TransferType transferType;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 8, nullable = false)
    private PayeeStatus status;

    @Column(name = "closed_on")
    private LocalDate closedOn;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", length = 100, nullable = false, updatable = false)
    private String createdBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by", length = 100, nullable = false)
    private String updatedBy;

    protected Payee() {}

    /** A new, open payee. Type and employee never change after this. */
    public Payee(UUID tenantId, PayeeType payeeType, UUID employeeId, String actor) {
        this.tenantId = tenantId;
        this.payeeType = payeeType;
        this.employeeId = employeeId;
        this.constitution = PayeeConstitution.INDIVIDUAL;
        this.status = PayeeStatus.ACTIVE;
        this.createdAt = Instant.now();
        this.createdBy = actor;
        this.updatedAt = this.createdAt;
        this.updatedBy = actor;
    }

    /** The details every payee has. */
    void details(
            String legalName,
            PayeeConstitution constitution,
            boolean panInoperative,
            String gstin,
            String email,
            String phone,
            String address,
            String defaultKindCode,
            BigDecimal ownRatePercent,
            String ownRateReason,
            PayeeFeeBasis feeBasis,
            BigDecimal feeRate) {
        this.legalName = legalName;
        this.constitution = constitution;
        this.panInoperative = panInoperative;
        this.gstin = gstin;
        this.email = email;
        this.phone = phone;
        this.address = address;
        this.defaultKindCode = defaultKindCode;
        this.ownRatePercent = ownRatePercent;
        this.ownRateReason = ownRateReason;
        this.feeBasis = feeBasis;
        this.feeRate = feeRate;
    }

    /** An outside payee's own PAN and bank. A linked payee keeps all of these null (V306 {@code ck_payee_linked_shape}). */
    void ownIdentity(
            String pan,
            PaymentMode paymentMode,
            String accountHolderName,
            String bankName,
            String ifscCode,
            String bankAccountNumber,
            BankAccountType bankAccountType,
            TransferType transferType) {
        this.pan = pan;
        this.paymentMode = paymentMode;
        this.accountHolderName = accountHolderName;
        this.bankName = bankName;
        this.ifscCode = ifscCode;
        this.bankAccountNumber = bankAccountNumber;
        this.bankAccountType = bankAccountType;
        this.transferType = transferType;
    }

    void close(LocalDate on) {
        this.status = PayeeStatus.CLOSED;
        this.closedOn = on;
    }

    void reopen() {
        this.status = PayeeStatus.ACTIVE;
        this.closedOn = null;
    }

    void touched(String actor) {
        this.updatedAt = Instant.now();
        this.updatedBy = actor;
    }

    /**
     * Whether a bill dated {@code billDate} may be recorded (W-125.6 §2 row 8): an open payee takes any date; a closed
     * one takes dates up to and including {@code closed_on}, which may be in the future.
     */
    public boolean acceptsBillDated(LocalDate billDate) {
        return status == PayeeStatus.ACTIVE || closedOn == null || !billDate.isAfter(closedOn);
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public PayeeType getPayeeType() {
        return payeeType;
    }

    public UUID getEmployeeId() {
        return employeeId;
    }

    public String getLegalName() {
        return legalName;
    }

    public PayeeConstitution getConstitution() {
        return constitution;
    }

    public String getPan() {
        return pan;
    }

    public boolean isPanInoperative() {
        return panInoperative;
    }

    public String getGstin() {
        return gstin;
    }

    public String getEmail() {
        return email;
    }

    public String getPhone() {
        return phone;
    }

    public String getAddress() {
        return address;
    }

    public String getDefaultKindCode() {
        return defaultKindCode;
    }

    public BigDecimal getOwnRatePercent() {
        return ownRatePercent;
    }

    public String getOwnRateReason() {
        return ownRateReason;
    }

    public PayeeFeeBasis getFeeBasis() {
        return feeBasis;
    }

    public BigDecimal getFeeRate() {
        return feeRate;
    }

    public PaymentMode getPaymentMode() {
        return paymentMode;
    }

    public String getAccountHolderName() {
        return accountHolderName;
    }

    public String getBankName() {
        return bankName;
    }

    public String getIfscCode() {
        return ifscCode;
    }

    public String getBankAccountNumber() {
        return bankAccountNumber;
    }

    public BankAccountType getBankAccountType() {
        return bankAccountType;
    }

    public TransferType getTransferType() {
        return transferType;
    }

    public PayeeStatus getStatus() {
        return status;
    }

    public LocalDate getClosedOn() {
        return closedOn;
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
