package com.infinevo.payroll.tdsrate;

import com.fasterxml.jackson.annotation.JsonProperty;

/** The status / message / data envelope of the TDS rates endpoints, as {@code PtApiResponse} (W-125.5 §4). */
public record TdsRateApiResponse<T>(
        @JsonProperty("status") int status, @JsonProperty("message") String message, @JsonProperty("data") T data) {

    public static <T> TdsRateApiResponse<T> ok(String message, T data) {
        return new TdsRateApiResponse<>(200, message, data);
    }
}
