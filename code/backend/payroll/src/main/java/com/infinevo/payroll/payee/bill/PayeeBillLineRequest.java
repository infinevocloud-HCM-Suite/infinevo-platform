package com.infinevo.payroll.payee.bill;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;

/**
 * One line of {@link PayeeBillRequest}. {@code amount} left out is {@code quantity x rate}, rounded half up to the
 * paisa; given, it is kept (W-125.9 rounds its own total once).
 *
 * @param unit {@code HOUR}, {@code DAY}, {@code MONTH} or {@code LUMP_SUM}
 */
public record PayeeBillLineRequest(
        @JsonProperty("description") String description,
        @JsonProperty("quantity") BigDecimal quantity,
        @JsonProperty("unit") String unit,
        @JsonProperty("rate") BigDecimal rate,
        @JsonProperty("amount") BigDecimal amount) {

    /** A fixed fee's one line: quantity 1, lump sum. */
    public static PayeeBillLineRequest lumpSum(String description, BigDecimal amount) {
        return new PayeeBillLineRequest(description, BigDecimal.ONE, PayeeBillUnit.LUMP_SUM.name(), amount, amount);
    }
}
