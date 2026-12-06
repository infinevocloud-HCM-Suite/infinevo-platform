package com.infinevo.payroll.payee;

import com.fasterxml.jackson.annotation.JsonProperty;

/** The status / message / data envelope of the payee endpoints, as {@code TdsRateApiResponse} (W-125.5). */
public record PayeeApiResponse<T>(
        @JsonProperty("status") int status, @JsonProperty("message") String message, @JsonProperty("data") T data) {

    public static <T> PayeeApiResponse<T> ok(String message, T data) {
        return new PayeeApiResponse<>(200, message, data);
    }

    public static <T> PayeeApiResponse<T> created(String message, T data) {
        return new PayeeApiResponse<>(201, message, data);
    }
}
