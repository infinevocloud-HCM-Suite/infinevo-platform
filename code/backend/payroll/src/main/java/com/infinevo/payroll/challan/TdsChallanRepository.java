package com.infinevo.payroll.challan;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/**
 * Spring Data JPA repository for {@link TdsChallan} (W-89.1).
 */
@Repository
public interface TdsChallanRepository extends JpaRepository<TdsChallan, UUID> {

    Optional<TdsChallan> findByTenantIdAndId(UUID tenantId, UUID id);

    /** One form's challans of a quarter (W-125.10: Form 138 never sees a Form 140 challan, nor the reverse). */
    List<TdsChallan> findByTenantIdAndFormAndFinancialYearAndQuarterOrderByTenderDateAsc(
            UUID tenantId, TdsForm form, String financialYear, String quarter);

    List<TdsChallan> findByTenantIdAndFormAndFinancialYearOrderByTenderDateAsc(
            UUID tenantId, TdsForm form, String financialYear);

    boolean existsByTenantIdAndBsrCodeAndChallanSerialNoAndTenderDate(
            UUID tenantId, String bsrCode, String challanSerialNo, LocalDate tenderDate);

    boolean existsByTenantIdAndBsrCodeAndChallanSerialNoAndTenderDateAndIdNot(
            UUID tenantId, String bsrCode, String challanSerialNo, LocalDate tenderDate, UUID id);

    /** The challan, row-locked, so two allocations to it cannot both pass the cap check. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM TdsChallan c WHERE c.tenantId = :tenantId AND c.id = :id")
    Optional<TdsChallan> lockByTenantIdAndId(@Param("tenantId") UUID tenantId, @Param("id") UUID id);

    /** A challan's form and quarter, read without loading or locking the challan. */
    interface QuarterKey {
        TdsForm getForm();

        String getFinancialYear();

        String getQuarter();
    }

    @Query("SELECT c.form AS form, c.financialYear AS financialYear, c.quarter AS quarter FROM TdsChallan c"
            + " WHERE c.tenantId = :tenantId AND c.id = :id")
    Optional<QuarterKey> findQuarterKey(@Param("tenantId") UUID tenantId, @Param("id") UUID id);

    /**
     * One form's challans of the quarter, row-locked in id order, to serialise allocations within that form's quarter
     * and make marking it filed wait for a save in progress. Form 138 and Form 140 of one quarter lock separately.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM TdsChallan c WHERE c.tenantId = :tenantId AND c.form = :form AND c.financialYear = :fy"
            + " AND c.quarter = :q ORDER BY c.id")
    List<TdsChallan> lockQuarter(
            @Param("tenantId") UUID tenantId,
            @Param("form") TdsForm form,
            @Param("fy") String fy,
            @Param("q") String q);
}
