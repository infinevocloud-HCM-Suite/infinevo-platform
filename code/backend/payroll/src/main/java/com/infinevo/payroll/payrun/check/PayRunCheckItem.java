package com.infinevo.payroll.payrun.check;

import com.fasterxml.jackson.annotation.JsonProperty;

/** One employee row inside a {@link PayRunCheck} (capped at 5 per check). */
public record PayRunCheckItem(
        @JsonProperty("employee_number") String employeeNumber,
        @JsonProperty("employee_name") String employeeName,
        @JsonProperty("detail") String detail) {}
