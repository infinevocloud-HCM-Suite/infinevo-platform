package com.infinevo.payroll.payee.bill;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Body of {@code POST /api/v1/payroll/payee-bills/opening} (W-125.7 §2 row 5): what was paid to a payee and the TDS
 * deducted this tax year before the company used the app. Counts toward the thresholds (and, with
 * {@code certificate_id}, the certificate's limit); the TDS is entered, not calculated; not reported by W-125.10.
 *
 * @param creditDate a day of the tax year the entry belongs to (for example the last payment's), on or after
 *     2026-04-01
 * @param amount paid or credited, excluding GST
 * @param tdsAmount deducted on it; 0 when below the threshold
 * @param certificateId optional: the payee's certificate the amount was taxed under
 */
public record PayeeBillOpeningRequest(
        @JsonProperty("payee_id") @JsonAlias("payeeId") UUID payeeId,
        @JsonProperty("kind_code") @JsonAlias("kindCode") String kindCode,
        @JsonProperty("credit_date") @JsonAlias("creditDate") LocalDate creditDate,
        @JsonProperty("amount") BigDecimal amount,
        @JsonProperty("tds_amount") @JsonAlias("tdsAmount") BigDecimal tdsAmount,
        @JsonProperty("certificate_id") @JsonAlias("certificateId") UUID certificateId,
        @JsonProperty("description") String description) {}
