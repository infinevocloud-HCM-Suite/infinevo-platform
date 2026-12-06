package com.infinevo.payroll.payee;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.LocalDate;

/** Body of {@code POST /api/v1/payroll/payees/{id}/close} (W-125.6 §2 row 8). The date may be in the future. */
public record PayeeCloseRequest(@JsonProperty("closed_on") @JsonAlias("closedOn") LocalDate closedOn) {}
