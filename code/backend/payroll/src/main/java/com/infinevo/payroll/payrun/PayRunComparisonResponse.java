package com.infinevo.payroll.payrun;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.util.List;

/** Line-by-line comparison of a pay run against a previous compute or last paid month (W-114.36). */
public record PayRunComparisonResponse(
        @JsonProperty("with") String with,
        @JsonProperty("baseline_period") String baselinePeriod,
        @JsonProperty("net_before") BigDecimal netBefore,
        @JsonProperty("net_now") BigDecimal netNow,
        @JsonProperty("total_count") int totalCount,
        @JsonProperty("rows") List<Row> rows,
        @JsonProperty("added") List<EmployeeRef> added,
        @JsonProperty("removed") List<EmployeeRef> removed) {

    public record Row(
            @JsonProperty("employee_number") String employeeNumber,
            @JsonProperty("employee_name") String employeeName,
            @JsonProperty("line_kind") String lineKind,
            @JsonProperty("line_name") String lineName,
            @JsonProperty("before") BigDecimal before,
            @JsonProperty("now") BigDecimal now,
            @JsonProperty("group_count") int groupCount) {}

    public record EmployeeRef(
            @JsonProperty("employee_number") String employeeNumber,
            @JsonProperty("employee_name") String employeeName,
            @JsonProperty("net_pay") BigDecimal netPay) {}
}
