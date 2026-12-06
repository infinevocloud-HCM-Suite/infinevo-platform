package com.infinevo.payroll.payee;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * One payee as the screen shows it (W-125.6 §5). For a linked payee {@code name}, {@code employee_number},
 * {@code pan} and {@code bank} are read from the employee's records ({@link PayeeView}); {@code legal_name} is null.
 *
 * @param pan the PAN in force: the outside payee's own, or the linked employee's; null when none or malformed
 * @param companyRatePercent the company's rate for the default kind today (W-125.5); null when no rule is in force
 * @param suggestedRatePercent the suggested legal rate for the default kind today
 * @param warnings sentences the screen shows: a PAN letter that does not fit the constitution, an own rate below the
 *     suggestion; empty when none
 */
public record PayeeResponse(
        @JsonProperty("id") UUID id,
        @JsonProperty("payee_type") PayeeType payeeType,
        @JsonProperty("employee_id") UUID employeeId,
        @JsonProperty("employee_number") String employeeNumber,
        @JsonProperty("name") String name,
        @JsonProperty("legal_name") String legalName,
        @JsonProperty("constitution") PayeeConstitution constitution,
        @JsonProperty("pan") String pan,
        @JsonProperty("pan_status") PanStatus panStatus,
        @JsonProperty("pan_inoperative") boolean panInoperative,
        @JsonProperty("gstin") String gstin,
        @JsonProperty("email") String email,
        @JsonProperty("phone") String phone,
        @JsonProperty("address") String address,
        @JsonProperty("default_kind_code") String defaultKindCode,
        @JsonProperty("default_kind_name") String defaultKindName,
        @JsonProperty("own_rate_percent") BigDecimal ownRatePercent,
        @JsonProperty("own_rate_reason") String ownRateReason,
        @JsonProperty("company_rate_percent") BigDecimal companyRatePercent,
        @JsonProperty("suggested_rate_percent") BigDecimal suggestedRatePercent,
        @JsonProperty("fee_basis") PayeeFeeBasis feeBasis,
        @JsonProperty("fee_rate") BigDecimal feeRate,
        @JsonProperty("bank") PayeeBankResponse bank,
        @JsonProperty("status") PayeeStatus status,
        @JsonProperty("closed_on") LocalDate closedOn,
        @JsonProperty("warnings") List<String> warnings,
        @JsonProperty("created_at") Instant createdAt,
        @JsonProperty("updated_at") Instant updatedAt) {}
