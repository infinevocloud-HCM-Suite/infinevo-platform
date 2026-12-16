package com.infinevo.payroll.payrun.check;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.infinevo.shared.money.Money;
import java.util.List;

/** One non-empty finding from {@code GET /api/v1/payroll/payruns/{id}/checks} (W-114.35). */
public record PayRunCheck(
        @JsonProperty("code") String code,
        @JsonProperty("when") String when,
        @JsonProperty("count") int count,
        @JsonProperty("amount") Money amount,
        @JsonProperty("items") List<PayRunCheckItem> items,
        @JsonProperty("link") String link) {

    public static final String BEFORE_COMPUTE = "BEFORE_COMPUTE";
    public static final String AFTER_COMPUTE = "AFTER_COMPUTE";
    public static final int MAX_ITEMS = 5;

    public static List<PayRunCheckItem> cap(List<PayRunCheckItem> items) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        return List.copyOf(items.subList(0, Math.min(items.size(), MAX_ITEMS)));
    }
}
