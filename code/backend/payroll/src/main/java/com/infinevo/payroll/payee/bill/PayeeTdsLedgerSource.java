package com.infinevo.payroll.payee.bill;

/** Whether a ledger row came from a bill's approval or an opening entry ({@code ck_payee_tds_deduction_source}). */
public enum PayeeTdsLedgerSource {
    BILL,
    OPENING
}
