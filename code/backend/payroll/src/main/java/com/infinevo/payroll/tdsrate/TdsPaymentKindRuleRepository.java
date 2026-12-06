package com.infinevo.payroll.tdsrate;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Read-only access to the dated suggestions per kind (W-125.5). */
public interface TdsPaymentKindRuleRepository extends JpaRepository<TdsPaymentKindRule, UUID> {

    /** Every kind's rules in force on {@code day}, the latest {@code effective_from} first. */
    @Query("SELECT r FROM TdsPaymentKindRule r WHERE r.effectiveFrom <= :day"
            + " AND (r.effectiveTo IS NULL OR r.effectiveTo >= :day) ORDER BY r.kindCode, r.effectiveFrom DESC")
    List<TdsPaymentKindRule> inForce(@Param("day") LocalDate day);
}
