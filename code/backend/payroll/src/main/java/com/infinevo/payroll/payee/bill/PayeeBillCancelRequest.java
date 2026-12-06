package com.infinevo.payroll.payee.bill;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Body of {@code POST /api/v1/payroll/payee-bills/{id}/cancel}: an optional reason, kept on the bill. */
public record PayeeBillCancelRequest(@JsonProperty("reason") String reason) {}
