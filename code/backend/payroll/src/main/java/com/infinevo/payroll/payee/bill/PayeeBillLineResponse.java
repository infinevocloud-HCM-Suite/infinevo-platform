package com.infinevo.payroll.payee.bill;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;

/** One bill line as the screen shows it. */
public record PayeeBillLineResponse(
        @JsonProperty("line_no") int lineNo,
        @JsonProperty("description") String description,
        @JsonProperty("quantity") BigDecimal quantity,
        @JsonProperty("unit") PayeeBillUnit unit,
        @JsonProperty("rate") BigDecimal rate,
        @JsonProperty("amount") BigDecimal amount) {

    static PayeeBillLineResponse of(PayeeBillLine l) {
        return new PayeeBillLineResponse(
                l.getLineNo(), l.getDescription(), l.getQuantity(), l.getUnit(), l.getRate(), l.getAmount());
    }
}
