package com.infinevo.payroll.payee.bill;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** {@code payroll.payee_bill} (W-125.7). Every finder names the tenant; RLS is the backstop. */
public interface PayeeBillRepository extends JpaRepository<PayeeBill, UUID> {

    Optional<PayeeBill> findByIdAndTenantId(UUID id, UUID tenantId);

    /**
     * The bill's payee id only. A bill write must not load the bill before it takes the payee lock: Hibernate keeps the
     * state it loaded first even when the later {@code FOR UPDATE} query waited for another transaction's change, so a
     * second approve or cancel would still see {@code DRAFT}. Look the payee up here, lock it, then load the bill with
     * {@link #lockByIdAndTenantId} (as {@code proof/EmployeeProofOfInvestmentRepository}).
     */
    @Query("SELECT b.payeeId FROM PayeeBill b WHERE b.tenantId = :tenantId AND b.id = :id")
    Optional<UUID> findPayeeIdByIdAndTenantId(@Param("id") UUID id, @Param("tenantId") UUID tenantId);

    /** The bill, row-locked, so two approvals, a cancel and a payment of one bill cannot interleave. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM PayeeBill b WHERE b.tenantId = :tenantId AND b.id = :id")
    Optional<PayeeBill> lockByIdAndTenantId(@Param("id") UUID id, @Param("tenantId") UUID tenantId);

    List<PayeeBill> findByTenantIdOrderByCreditDateDescCreatedAtDesc(UUID tenantId);

    List<PayeeBill> findByTenantIdAndFinancialYearOrderByCreditDateDescCreatedAtDesc(
            UUID tenantId, String financialYear);

    List<PayeeBill> findByTenantIdAndPayeeIdOrderByCreditDateDescCreatedAtDesc(UUID tenantId, UUID payeeId);

    /** The approved and paid bills of a payee, kind and year (opening entries included): the year to date. */
    @Query("SELECT b FROM PayeeBill b WHERE b.tenantId = :tenantId AND b.payeeId = :payeeId"
            + " AND b.kindCode = :kindCode AND b.financialYear = :fy"
            + " AND b.status IN (com.infinevo.payroll.payee.bill.PayeeBillStatus.APPROVED,"
            + " com.infinevo.payroll.payee.bill.PayeeBillStatus.PAID)"
            + " ORDER BY b.creditDate, b.approvedAt")
    List<PayeeBill> findApprovedForYear(
            @Param("tenantId") UUID tenantId,
            @Param("payeeId") UUID payeeId,
            @Param("kindCode") String kindCode,
            @Param("fy") String financialYear);

    /** The payee's approved bills, newest approval first, opening entries left out: the first carries the recovery. */
    @Query("SELECT b FROM PayeeBill b WHERE b.tenantId = :tenantId AND b.payeeId = :payeeId"
            + " AND b.status IN (com.infinevo.payroll.payee.bill.PayeeBillStatus.APPROVED,"
            + " com.infinevo.payroll.payee.bill.PayeeBillStatus.PAID)"
            + " AND b.source <> com.infinevo.payroll.payee.bill.PayeeBillSource.OPENING"
            + " ORDER BY b.approvedAt DESC")
    List<PayeeBill> findApprovedNewestFirst(@Param("tenantId") UUID tenantId, @Param("payeeId") UUID payeeId);

    /** Bills approved after {@code after} for the payee, kind and year: a bill with any cannot be cancelled. */
    @Query("SELECT COUNT(b) > 0 FROM PayeeBill b WHERE b.tenantId = :tenantId AND b.payeeId = :payeeId"
            + " AND b.kindCode = :kindCode AND b.financialYear = :fy AND b.id <> :self"
            + " AND b.status IN (com.infinevo.payroll.payee.bill.PayeeBillStatus.APPROVED,"
            + " com.infinevo.payroll.payee.bill.PayeeBillStatus.PAID)"
            + " AND b.approvedAt > :after")
    boolean existsApprovedAfter(
            @Param("tenantId") UUID tenantId,
            @Param("payeeId") UUID payeeId,
            @Param("kindCode") String kindCode,
            @Param("fy") String financialYear,
            @Param("self") UUID self,
            @Param("after") java.time.Instant after);

    /**
     * Bills of the payee of any kind and year, opening entries left out, approved after {@code after}: the next one took
     * the recovery a bill carried ({@link #findApprovedNewestFirst}), so a bill that carried one cannot be cancelled
     * while any exists.
     */
    @Query("SELECT COUNT(b) > 0 FROM PayeeBill b WHERE b.tenantId = :tenantId AND b.payeeId = :payeeId"
            + " AND b.id <> :self"
            + " AND b.status IN (com.infinevo.payroll.payee.bill.PayeeBillStatus.APPROVED,"
            + " com.infinevo.payroll.payee.bill.PayeeBillStatus.PAID)"
            + " AND b.source <> com.infinevo.payroll.payee.bill.PayeeBillSource.OPENING"
            + " AND b.approvedAt > :after")
    boolean existsApprovedAfterAnyKind(
            @Param("tenantId") UUID tenantId,
            @Param("payeeId") UUID payeeId,
            @Param("self") UUID self,
            @Param("after") java.time.Instant after);

    /** The bills a catch-up of {@code billId} taxed. */
    List<PayeeBill> findByTenantIdAndCaughtUpByBillId(UUID tenantId, UUID billId);

    /** The live bills of the payee with this invoice number ({@code uk_payee_bill_tenant_payee_invoice}). */
    @Query(
            "SELECT b.id FROM PayeeBill b WHERE b.tenantId = :tenantId AND b.payeeId = :payeeId"
                    + " AND b.invoiceNumber = :invoice AND b.status <> com.infinevo.payroll.payee.bill.PayeeBillStatus.CANCELLED")
    List<UUID> findLiveInvoiceIds(
            @Param("tenantId") UUID tenantId, @Param("payeeId") UUID payeeId, @Param("invoice") String invoiceNumber);

    /**
     * W-125.9's overlap check: the payee's non-cancelled {@code TIMESHEET} bills whose period shares at least one day
     * with {@code [from, to]} (index {@code idx_payee_bill_tenant_payee_period_from}). Exact-period matches included;
     * the caller tells a top-up from a partial overlap.
     */
    @Query("SELECT b FROM PayeeBill b WHERE b.tenantId = :tenantId AND b.payeeId = :payeeId"
            + " AND b.source = com.infinevo.payroll.payee.bill.PayeeBillSource.TIMESHEET"
            + " AND b.status <> com.infinevo.payroll.payee.bill.PayeeBillStatus.CANCELLED"
            + " AND b.periodFrom <= :to AND b.periodTo >= :from"
            + " ORDER BY b.periodFrom, b.createdAt")
    List<PayeeBill> findTimesheetOverlaps(
            @Param("tenantId") UUID tenantId,
            @Param("payeeId") UUID payeeId,
            @Param("from") LocalDate from,
            @Param("to") LocalDate to);

    List<PayeeBill> findByTenantIdAndIdIn(UUID tenantId, Collection<UUID> ids);
}
