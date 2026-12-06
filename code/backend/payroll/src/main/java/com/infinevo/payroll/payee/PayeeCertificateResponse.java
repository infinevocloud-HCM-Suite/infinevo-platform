package com.infinevo.payroll.payee;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** One lower-deduction certificate as the screen shows it (W-125.6 §5, "Certificates" tab). */
public record PayeeCertificateResponse(
        @JsonProperty("id") UUID id,
        @JsonProperty("payee_id") UUID payeeId,
        @JsonProperty("certificate_number") String certificateNumber,
        @JsonProperty("kind_code") String kindCode,
        @JsonProperty("kind_name") String kindName,
        @JsonProperty("rate_percent") BigDecimal ratePercent,
        @JsonProperty("valid_from") LocalDate validFrom,
        @JsonProperty("valid_to") LocalDate validTo,
        @JsonProperty("amount_limit") BigDecimal amountLimit,
        @JsonProperty("retired_at") Instant retiredAt,
        @JsonProperty("in_force_today") boolean inForceToday,
        @JsonProperty("editable") boolean editable) {}
