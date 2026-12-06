package com.infinevo.payroll.tdsrate;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.LocalDate;
import java.util.List;

/**
 * One row of the TDS rates screen (W-125.5 §3): the kind, the suggestion in force today, the company's values if it
 * saved any, the values in force and which fields differ from the suggestion in the direction that needs a reason.
 *
 * @param warnings the fields below ({@code rate_percent}, {@code no_pan_rate_percent}) or above
 *     ({@code single_bill_threshold}, {@code annual_threshold}) the suggestion; empty when none
 */
public record TdsPayeeRateResponse(
        @JsonProperty("kind_code") String kindCode,
        @JsonProperty("name") String name,
        @JsonProperty("act_section") String actSection,
        @JsonProperty("table_sl_no") String tableSlNo,
        @JsonProperty("sub_item") String subItem,
        @JsonProperty("threshold_rule") TdsThresholdRule thresholdRule,
        @JsonProperty("rule_effective_from") LocalDate ruleEffectiveFrom,
        @JsonProperty("suggested") TdsPayeeRateValues suggested,
        @JsonProperty("company") TdsPayeeRateValues company,
        @JsonProperty("effective") TdsPayeeRateValues effective,
        @JsonProperty("source") TdsRateSource source,
        @JsonProperty("warnings") List<String> warnings) {}
