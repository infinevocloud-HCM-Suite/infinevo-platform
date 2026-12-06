package com.infinevo.payroll.payee.bill;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.LocalDate;

/**
 * Body of {@code POST /api/v1/payroll/payee-bills/{id}/paid} (W-125.7 §2 row 4).
 *
 * @param paymentMode {@code BANK_TRANSFER}, {@code CHEQUE}, {@code CASH} or {@code UPI}
 * @param paymentReference the UTR or cheque number; optional for cash
 */
public record PayeeBillPaidRequest(
        @JsonProperty("paid_on") @JsonAlias("paidOn") LocalDate paidOn,
        @JsonProperty("payment_mode") @JsonAlias("paymentMode") String paymentMode,
        @JsonProperty("payment_reference") @JsonAlias("paymentReference") String paymentReference) {}
