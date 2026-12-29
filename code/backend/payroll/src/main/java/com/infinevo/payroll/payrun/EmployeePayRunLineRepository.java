package com.infinevo.payroll.payrun;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Every finder takes {@code tenantId} (DEBT-022). */
public interface EmployeePayRunLineRepository extends JpaRepository<EmployeePayRunLine, UUID> {

    /**
     * One employee's lines, in one statement, inside that employee's transaction (W-29.4 §4): a
     * recomputed row starts clean, and a row a resumed attempt skips keeps its lines.
     */
    @Modifying
    @Query("DELETE FROM EmployeePayRunLine l WHERE l.tenantId = :tenantId AND l.employeePayrunId = :employeePayrunId")
    int deleteByTenantIdAndEmployeePayrunId(
            @Param("tenantId") UUID tenantId, @Param("employeePayrunId") UUID employeePayrunId);

    List<EmployeePayRunLine> findByTenantIdAndEmployeePayrunIdOrderBySortOrderAsc(UUID tenantId, UUID employeePayrunId);

    List<EmployeePayRunLine> findByTenantIdAndPayrunId(UUID tenantId, UUID payrunId);

    long countByTenantIdAndPayrunId(UUID tenantId, UUID payrunId);

    /**
     * Year-to-date TAX lines sum for an employee across COMPUTED, APPROVED and PAID runs in a period
     * range (W-36.1 §4), optionally excluding a specific run (e.g. the run being computed/recomputed).
     */
    @Query(
            """
            SELECT COALESCE(SUM(l.amount), 0)
            FROM EmployeePayRunLine l
            JOIN EmployeePayRun epr ON l.employeePayrunId = epr.id
            JOIN PayRun pr ON l.payrunId = pr.id
            WHERE l.tenantId = :tenantId
              AND epr.tenantId = :tenantId
              AND pr.tenantId = :tenantId
              AND epr.employeeId = :employeeId
              AND l.source = com.infinevo.payroll.payrun.LineSource.TAX
              AND pr.status IN (
                  com.infinevo.payroll.payrun.PayRunStatus.COMPUTED,
                  com.infinevo.payroll.payrun.PayRunStatus.APPROVED,
                  com.infinevo.payroll.payrun.PayRunStatus.PAID
              )
              AND pr.period >= :periodFrom
              AND pr.period <= :periodTo
              AND (:excludingPayrunId IS NULL OR pr.id != :excludingPayrunId)
            """)
    BigDecimal sumTaxLines(
            @Param("tenantId") UUID tenantId,
            @Param("employeeId") UUID employeeId,
            @Param("periodFrom") String periodFrom,
            @Param("periodTo") String periodTo,
            @Param("excludingPayrunId") UUID excludingPayrunId);

    /**
     * W-90: the TDS of one employee in the regular run of one month, when that run is computed, approved
     * or paid - the part of the year-to-date tax a final settlement counted for the exit month.
     */
    @Query(
            """
            SELECT COALESCE(SUM(l.amount), 0)
            FROM EmployeePayRunLine l
            JOIN EmployeePayRun epr ON l.employeePayrunId = epr.id
            JOIN PayRun pr ON l.payrunId = pr.id
            WHERE l.tenantId = :tenantId
              AND epr.tenantId = :tenantId
              AND pr.tenantId = :tenantId
              AND epr.employeeId = :employeeId
              AND l.source = com.infinevo.payroll.payrun.LineSource.TAX
              AND pr.runType = com.infinevo.payroll.payrun.PayRunType.REGULAR
              AND pr.status IN (
                  com.infinevo.payroll.payrun.PayRunStatus.COMPUTED,
                  com.infinevo.payroll.payrun.PayRunStatus.APPROVED,
                  com.infinevo.payroll.payrun.PayRunStatus.PAID
              )
              AND pr.period = :period
            """)
    BigDecimal sumRegularRunTaxLines(
            @Param("tenantId") UUID tenantId, @Param("employeeId") UUID employeeId, @Param("period") String period);

    /**
     * Tax line totals grouped by period for PAID runs (W-36.4 §4).
     */
    @Query(
            """
            SELECT pr.period AS period, COALESCE(SUM(l.amount), 0) AS amount
            FROM EmployeePayRunLine l
            JOIN EmployeePayRun epr ON l.employeePayrunId = epr.id
            JOIN PayRun pr ON l.payrunId = pr.id
            WHERE l.tenantId = :tenantId
              AND epr.tenantId = :tenantId
              AND pr.tenantId = :tenantId
              AND epr.employeeId = :employeeId
              AND l.source = com.infinevo.payroll.payrun.LineSource.TAX
              AND pr.status = com.infinevo.payroll.payrun.PayRunStatus.PAID
              AND pr.period >= :periodFrom
              AND pr.period <= :periodTo
            GROUP BY pr.period
            """)
    List<PeriodTaxTotal> sumTaxLinesByPeriod(
            @Param("tenantId") UUID tenantId,
            @Param("employeeId") UUID employeeId,
            @Param("periodFrom") String periodFrom,
            @Param("periodTo") String periodTo);

    /**
     * Tax line totals grouped by period for regular runs APPROVED but not yet PAID (D-150). Form 16 shows
     * them on their own line; they are not tax deducted until the run is paid.
     */
    @Query(
            """
            SELECT pr.period AS period, COALESCE(SUM(l.amount), 0) AS amount
            FROM EmployeePayRunLine l
            JOIN EmployeePayRun epr ON l.employeePayrunId = epr.id
            JOIN PayRun pr ON l.payrunId = pr.id
            WHERE l.tenantId = :tenantId
              AND epr.tenantId = :tenantId
              AND pr.tenantId = :tenantId
              AND epr.employeeId = :employeeId
              AND l.source = com.infinevo.payroll.payrun.LineSource.TAX
              AND pr.status = com.infinevo.payroll.payrun.PayRunStatus.APPROVED
              AND pr.runType = com.infinevo.payroll.payrun.PayRunType.REGULAR
              AND pr.period >= :periodFrom
              AND pr.period <= :periodTo
            GROUP BY pr.period
            """)
    List<PeriodTaxTotal> sumApprovedUnpaidTaxLinesByPeriod(
            @Param("tenantId") UUID tenantId,
            @Param("employeeId") UUID employeeId,
            @Param("periodFrom") String periodFrom,
            @Param("periodTo") String periodTo);

    @Query(
            """
            SELECT l FROM EmployeePayRunLine l
            WHERE l.tenantId = :tenantId
              AND l.payrunId IN :payrunIds
              AND l.source = com.infinevo.payroll.payrun.LineSource.TAX
            """)
    List<EmployeePayRunLine> findTaxLinesByPayrunIds(
            @Param("tenantId") UUID tenantId, @Param("payrunIds") Collection<UUID> payrunIds);

    /**
     * W-124.2: one employee's earning lines for one component, per month and run status, in computed,
     * approved or paid runs between two periods. A line matches by component, or - for a line brought
     * over from the old system with no component - by its code.
     */
    @Query(
            """
            SELECT new com.infinevo.payroll.payrun.ComponentPaidRow(pr.period, pr.status, SUM(l.amount))
            FROM EmployeePayRunLine l
            JOIN EmployeePayRun epr ON l.employeePayrunId = epr.id
            JOIN PayRun pr ON l.payrunId = pr.id
            WHERE l.tenantId = :tenantId
              AND epr.tenantId = :tenantId
              AND pr.tenantId = :tenantId
              AND epr.employeeId = :employeeId
              AND l.lineKind = com.infinevo.payroll.payrun.LineKind.EARNING
              AND (l.componentId = :componentId
                   OR (l.componentId IS NULL AND UPPER(l.componentCode) = UPPER(:componentCode)))
              AND pr.status IN (
                  com.infinevo.payroll.payrun.PayRunStatus.COMPUTED,
                  com.infinevo.payroll.payrun.PayRunStatus.APPROVED,
                  com.infinevo.payroll.payrun.PayRunStatus.PAID
              )
              AND pr.period >= :periodFrom
              AND pr.period <= :periodTo
            GROUP BY pr.period, pr.status
            """)
    List<ComponentPaidRow> sumComponentByPeriod(
            @Param("tenantId") UUID tenantId,
            @Param("employeeId") UUID employeeId,
            @Param("componentId") UUID componentId,
            @Param("componentCode") String componentCode,
            @Param("periodFrom") String periodFrom,
            @Param("periodTo") String periodTo);

    /**
     * W-128.1: the taxable earnings one employee was paid, per month and run type, in computed, approved
     * or paid runs between two periods ("2026-04" to "2027-03"). A period with no such line has no row.
     */
    @Query(
            """
            SELECT new com.infinevo.payroll.payrun.TaxableEarningsRow(pr.period, pr.runType, SUM(l.amount))
            FROM EmployeePayRunLine l
            JOIN EmployeePayRun epr ON l.employeePayrunId = epr.id
            JOIN PayRun pr ON l.payrunId = pr.id
            WHERE l.tenantId = :tenantId
              AND epr.tenantId = :tenantId
              AND pr.tenantId = :tenantId
              AND epr.employeeId = :employeeId
              AND l.lineKind = com.infinevo.payroll.payrun.LineKind.EARNING
              AND l.taxable = true
              AND pr.status IN (
                  com.infinevo.payroll.payrun.PayRunStatus.COMPUTED,
                  com.infinevo.payroll.payrun.PayRunStatus.APPROVED,
                  com.infinevo.payroll.payrun.PayRunStatus.PAID
              )
              AND pr.period >= :periodFrom
              AND pr.period <= :periodTo
            GROUP BY pr.period, pr.runType
            """)
    List<TaxableEarningsRow> taxableEarningsByPeriod(
            @Param("tenantId") UUID tenantId,
            @Param("employeeId") UUID employeeId,
            @Param("periodFrom") String periodFrom,
            @Param("periodTo") String periodTo);
}
