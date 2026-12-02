package com.infinevo.payroll.settlement;

/**
 * What a settlement line is (W-90.3). The column has a {@code CHECK}.
 */
public enum SettlementLineCode {
    LEAVE_ENCASHMENT("LE", 10),
    GRATUITY("GR", 20),
    NOTICE_PAY("NP", 30),
    OTHER_EARNING("OE", 40),
    NOTICE_RECOVERY("NR", 60),
    DEDUCTION_RECOVERY("DR", 70),
    FINAL_TDS("TDS", 990);

    private final String shortCode;
    private final int sortOrder;

    SettlementLineCode(String shortCode, int sortOrder) {
        this.shortCode = shortCode;
        this.sortOrder = sortOrder;
    }

    /** The short name used in the pay input reference, which has only 64 characters. */
    public String shortCode() {
        return shortCode;
    }

    /** Where the line sits on the statement: earnings first, then deductions, tax last. */
    public int sortOrder() {
        return sortOrder;
    }

    /** HR may add lines of these two codes; every other code is drafted by the server. */
    public boolean isManual() {
        return this == OTHER_EARNING || this == DEDUCTION_RECOVERY;
    }
}
