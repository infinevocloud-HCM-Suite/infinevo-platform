package com.infinevo.payroll.payrun.check;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.UUID;

/** Response for {@code GET /api/v1/payroll/payruns/{id}/checks} (W-114.35). */
public record PayRunChecksResponse(
        @JsonProperty("pay_run_id") UUID payRunId,
        @JsonProperty("period") String period,
        @JsonProperty("checks") List<PayRunCheck> checks) {}
