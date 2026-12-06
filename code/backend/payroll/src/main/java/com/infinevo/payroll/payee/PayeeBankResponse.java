package com.infinevo.payroll.payee;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Where a payee is paid (W-125.6 §5, "Bank" tab). The account number is never sent in full: only the last four
 * characters show ({@link #mask(String)}).
 *
 * @param source {@code PAYEE} for an outside payee's own details; {@code EMPLOYEE} for a linked payee, read from the
 *     employee's bank section
 */
public record PayeeBankResponse(
        @JsonProperty("source") String source,
        @JsonProperty("payment_mode") String paymentMode,
        @JsonProperty("account_holder_name") String accountHolderName,
        @JsonProperty("bank_name") String bankName,
        @JsonProperty("ifsc_code") String ifscCode,
        @JsonProperty("bank_account_number_masked") String bankAccountNumberMasked,
        @JsonProperty("bank_account_type") String bankAccountType,
        @JsonProperty("transfer_type") String transferType) {

    public static final String FROM_PAYEE = "PAYEE";
    public static final String FROM_EMPLOYEE = "EMPLOYEE";

    /** "XXXXXX1234": every character but the last four replaced; a number of four or fewer is wholly masked. */
    public static String mask(String accountNumber) {
        if (accountNumber == null || accountNumber.isBlank()) {
            return null;
        }
        String n = accountNumber.trim();
        if (n.length() <= 4) {
            return "X".repeat(n.length());
        }
        return "X".repeat(n.length() - 4) + n.substring(n.length() - 4);
    }
}
