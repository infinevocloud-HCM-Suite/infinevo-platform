package com.infinevo.payroll.payee.bill;

/** How a bill was paid (W-125.7 §2 row 4, {@code ck_payee_bill_payment_mode}). */
public enum PayeeBillPaymentMode {
    BANK_TRANSFER,
    CHEQUE,
    CASH,
    UPI
}
