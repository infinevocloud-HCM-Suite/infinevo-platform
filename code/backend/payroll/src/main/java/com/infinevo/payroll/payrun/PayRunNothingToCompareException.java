package com.infinevo.payroll.payrun;

/** 404 when a pay run has no previous compute, cancelled computed run, or last paid run to compare (W-114.36). */
public class PayRunNothingToCompareException extends RuntimeException {

    public PayRunNothingToCompareException(String message) {
        super(message);
    }
}
