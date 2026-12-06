package com.infinevo.payroll.tdsrate;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;

/**
 * Body of {@code PUT /api/v1/payroll/settings/tds-rates/{kind}} (W-125.5 §4): the company's four values for a kind
 * and, when a rate is below the suggestion or a threshold above it, the reason (required then).
 */
public record TdsPayeeRateRequest(
        @JsonProperty("rate_percent") @JsonAlias("ratePercent") BigDecimal ratePercent,
        @JsonProperty("single_bill_threshold") @JsonAlias("singleBillThreshold") BigDecimal singleBillThreshold,
        @JsonProperty("annual_threshold") @JsonAlias("annualThreshold") BigDecimal annualThreshold,
        @JsonProperty("no_pan_rate_percent") @JsonAlias("noPanRatePercent") BigDecimal noPanRatePercent,
        @JsonProperty("reason") String reason) {

    TdsPayeeRateValues values() {
        return new TdsPayeeRateValues(ratePercent, singleBillThreshold, annualThreshold, noPanRatePercent);
    }
}
