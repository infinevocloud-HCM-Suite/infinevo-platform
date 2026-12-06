package com.infinevo.payroll.tdsrate;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.UUID;

/**
 * One row of a kind's history drawer (W-125.5 §3): when, who, before and after, and the reason.
 *
 * @param changedByName the changer's display name ({@code ActorNameService}, D-79), {@code null} when unknown
 */
public record TdsPayeeRateHistoryResponse(
        @JsonProperty("id") UUID id,
        @JsonProperty("kind_code") String kindCode,
        @JsonProperty("operation") TdsRateOperation operation,
        @JsonProperty("before") TdsPayeeRateValues before,
        @JsonProperty("after") TdsPayeeRateValues after,
        @JsonProperty("below_suggestion") boolean belowSuggestion,
        @JsonProperty("reason") String reason,
        @JsonProperty("changed_at") Instant changedAt,
        @JsonProperty("changed_by") UUID changedBy,
        @JsonProperty("changed_by_name") String changedByName) {}
