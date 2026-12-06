package com.infinevo.payroll.tdsrate;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;

/**
 * The four values a kind carries (W-125.5 §2 item 2): rate and no-PAN rate in percent, thresholds in rupees. A
 * threshold the kind's rule does not use is {@code null}. Also the shape of the history's {@code before} and
 * {@code after} JSONB.
 */
public record TdsPayeeRateValues(
        @JsonProperty("rate_percent") @JsonAlias("ratePercent") BigDecimal ratePercent,
        @JsonProperty("single_bill_threshold") @JsonAlias("singleBillThreshold") BigDecimal singleBillThreshold,
        @JsonProperty("annual_threshold") @JsonAlias("annualThreshold") BigDecimal annualThreshold,
        @JsonProperty("no_pan_rate_percent") @JsonAlias("noPanRatePercent") BigDecimal noPanRatePercent) {}
