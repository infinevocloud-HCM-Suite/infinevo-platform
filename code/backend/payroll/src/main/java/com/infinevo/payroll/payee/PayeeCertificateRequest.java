package com.infinevo.payroll.payee;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Body of {@code POST /api/v1/payroll/payees/{id}/certificates} and {@code PUT .../certificates/{certificateId}}
 * (W-125.6 §2 row 7). A rate of 0 is a nil-deduction certificate.
 */
public record PayeeCertificateRequest(
        @JsonProperty("certificate_number") @JsonAlias("certificateNumber") String certificateNumber,
        @JsonProperty("kind_code") @JsonAlias("kindCode") String kindCode,
        @JsonProperty("rate_percent") @JsonAlias("ratePercent") BigDecimal ratePercent,
        @JsonProperty("valid_from") @JsonAlias("validFrom") LocalDate validFrom,
        @JsonProperty("valid_to") @JsonAlias("validTo") LocalDate validTo,
        @JsonProperty("amount_limit") @JsonAlias("amountLimit") BigDecimal amountLimit) {}
