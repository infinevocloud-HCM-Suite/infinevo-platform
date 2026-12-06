package com.infinevo.payroll.payee.bill;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * The deduction ledger {@code payroll.payee_tds_deduction} (W-125.7). Insert, supersede and cancel only: nothing here
 * deletes, and {@code app_user} may not (V307). Every finder names the tenant; RLS is the backstop.
 */
public interface PayeeTdsDeductionRepository extends JpaRepository<PayeeTdsDeduction, UUID> {

    /** Rows a bill's approval (or opening entry) wrote, live ones. */
    List<PayeeTdsDeduction> findByTenantIdAndBillIdAndCancelledAtIsNullOrderByCreatedAt(UUID tenantId, UUID billId);

    List<PayeeTdsDeduction> findByTenantIdAndBillIdInAndCancelledAtIsNullOrderByCreatedAt(
            UUID tenantId, Collection<UUID> billIds);

    /** The live, not superseded below-threshold row of each of these bills: what a catch-up supersedes. */
    @Query("SELECT d FROM PayeeTdsDeduction d WHERE d.tenantId = :tenantId AND d.taxedBillId IN :billIds"
            + " AND d.rateReason = com.infinevo.payroll.payee.bill.PayeeTdsRateReason.BELOW_THRESHOLD"
            + " AND d.cancelledAt IS NULL AND d.supersededBy IS NULL")
    List<PayeeTdsDeduction> findOpenBelowThreshold(
            @Param("tenantId") UUID tenantId, @Param("billIds") Collection<UUID> billIds);

    /** Rows superseded by any of these rows: put back when the superseding bill is cancelled. */
    List<PayeeTdsDeduction> findByTenantIdAndSupersededByIn(UUID tenantId, Collection<UUID> rowIds);

    /** The amount already taxed under a certificate: its limit used (W-125.7 §3 step 1). */
    @Query("SELECT COALESCE(SUM(d.amount), 0) FROM PayeeTdsDeduction d WHERE d.tenantId = :tenantId"
            + " AND d.certificateId = :certificateId AND d.cancelledAt IS NULL")
    BigDecimal sumAmountByCertificate(@Param("tenantId") UUID tenantId, @Param("certificateId") UUID certificateId);

    boolean existsByTenantIdAndCertificateIdAndCancelledAtIsNull(UUID tenantId, UUID certificateId);

    /** A quarter's live rows, by date. */
    @Query("SELECT d FROM PayeeTdsDeduction d WHERE d.tenantId = :tenantId AND d.financialYear = :fy"
            + " AND d.quarter = :quarter AND d.cancelledAt IS NULL ORDER BY d.deductionDate, d.createdAt")
    List<PayeeTdsDeduction> findLedgerQuarter(
            @Param("tenantId") UUID tenantId, @Param("fy") String financialYear, @Param("quarter") String quarter);

    /** A year's live rows, by date. */
    @Query("SELECT d FROM PayeeTdsDeduction d WHERE d.tenantId = :tenantId AND d.financialYear = :fy"
            + " AND d.cancelledAt IS NULL ORDER BY d.deductionDate, d.createdAt")
    List<PayeeTdsDeduction> findLedgerYear(@Param("tenantId") UUID tenantId, @Param("fy") String financialYear);
}
