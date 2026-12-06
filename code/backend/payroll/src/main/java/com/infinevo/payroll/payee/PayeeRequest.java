package com.infinevo.payroll.payee;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.util.UUID;

/**
 * Body of {@code POST /api/v1/payroll/payees} and {@code PUT /api/v1/payroll/payees/{id}} (W-125.6 §4). Enum values
 * travel as text so a wrong one is named in {@code fieldErrors} rather than failing the whole body.
 *
 * <p>A {@code PUT} replaces every field but three: {@code payee_type} and {@code employee_id} cannot change, and an
 * outside payee's {@code bank_account_number} left out (or {@code null}) keeps the saved number, because the
 * response only ever shows it masked. Send {@code ""} to clear it.
 *
 * @param payeeType {@code LINKED} or {@code OUTSIDE}
 * @param employeeId LINKED only: the employee, whose type has nature non-employee or non-executive director
 * @param legalName OUTSIDE only, required there
 * @param constitution {@code INDIVIDUAL}, {@code HUF}, {@code FIRM}, {@code COMPANY} or {@code OTHER}; LINKED is
 *     always {@code INDIVIDUAL}
 * @param pan OUTSIDE only
 * @param panInoperative "PAN not linked with Aadhaar"
 * @param defaultKindCode a {@code reference.tds_payment_kind} code
 * @param ownRatePercent optional, 0 to 100
 * @param ownRateReason required when {@code ownRatePercent} is below the suggested rate of the kind
 * @param feeBasis {@code FIXED}, {@code HOURLY}, {@code DAILY} or {@code MONTHLY}, with {@code feeRate}
 * @param paymentMode OUTSIDE only: {@code BANK_TRANSFER}, {@code CASH} or {@code CHEQUE}
 */
public record PayeeRequest(
        @JsonProperty("payee_type") @JsonAlias("payeeType") String payeeType,
        @JsonProperty("employee_id") @JsonAlias("employeeId") UUID employeeId,
        @JsonProperty("legal_name") @JsonAlias("legalName") String legalName,
        @JsonProperty("constitution") String constitution,
        @JsonProperty("pan") String pan,
        @JsonProperty("pan_inoperative") @JsonAlias("panInoperative") Boolean panInoperative,
        @JsonProperty("gstin") String gstin,
        @JsonProperty("email") String email,
        @JsonProperty("phone") String phone,
        @JsonProperty("address") String address,
        @JsonProperty("default_kind_code") @JsonAlias("defaultKindCode") String defaultKindCode,
        @JsonProperty("own_rate_percent") @JsonAlias("ownRatePercent") BigDecimal ownRatePercent,
        @JsonProperty("own_rate_reason") @JsonAlias("ownRateReason") String ownRateReason,
        @JsonProperty("fee_basis") @JsonAlias("feeBasis") String feeBasis,
        @JsonProperty("fee_rate") @JsonAlias("feeRate") BigDecimal feeRate,
        @JsonProperty("payment_mode") @JsonAlias("paymentMode") String paymentMode,
        @JsonProperty("account_holder_name") @JsonAlias("accountHolderName") String accountHolderName,
        @JsonProperty("bank_name") @JsonAlias("bankName") String bankName,
        @JsonProperty("ifsc_code") @JsonAlias("ifscCode") String ifscCode,
        @JsonProperty("bank_account_number") @JsonAlias("bankAccountNumber") String bankAccountNumber,
        @JsonProperty("bank_account_type") @JsonAlias("bankAccountType") String bankAccountType,
        @JsonProperty("transfer_type") @JsonAlias("transferType") String transferType) {

    /** An outside payee with no bank, no fee and no own rate: what the AI helper may propose. */
    public static PayeeRequest outside(String legalName, String constitution, String kindCode, String pan) {
        return new PayeeRequest(
                PayeeType.OUTSIDE.name(),
                null,
                legalName,
                constitution,
                pan,
                false,
                null,
                null,
                null,
                null,
                kindCode,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
    }

    /** A linked payee with no fee and no own rate. */
    public static PayeeRequest linked(UUID employeeId, String kindCode) {
        return new PayeeRequest(
                PayeeType.LINKED.name(),
                employeeId,
                null,
                PayeeConstitution.INDIVIDUAL.name(),
                null,
                false,
                null,
                null,
                null,
                null,
                kindCode,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
    }
}
