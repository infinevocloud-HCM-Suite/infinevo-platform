package com.infinevo.core.payinput;

/**
 * What a {@code core.pay_input} row means (W-19 §4, {@code 12-core-contracts.md} §3). The kind
 * decides the sign: {@link #LOP_DAYS} and {@link #AD_HOC_DEDUCTION} reduce pay, the other three add
 * to it. {@code amount} and {@code quantity} on the row are always stored positive — the legacy
 * convention at {@code EmployeePayRunServiceImpl.java:337-363} — so the sign lives here, in code,
 * rather than in the sign of a stored number.
 *
 * <p>W-90.3: {@link #EXEMPT_PAYOUT} (an earning that is not taxable, such as tax-free gratuity) and
 * {@link #TAX_DEDUCTION} (income tax deducted) exist for a full and final settlement only. They are
 * {@link #settlementOnly()}: amount-only, always tagged to a run, never accepted from the HTTP API —
 * payroll writes them through the Java seam for a {@code FINAL_SETTLEMENT} run and nowhere else.
 */
public enum PayInputKind {
    LOP_DAYS(false, false),
    OVERTIME(true, false),
    REIMBURSEMENT(true, false),
    AD_HOC_DEDUCTION(false, false),
    ONE_TIME_PAYOUT(true, false),
    EXEMPT_PAYOUT(true, true),
    TAX_DEDUCTION(false, true);

    private final boolean addsToPay;
    private final boolean settlementOnly;

    PayInputKind(boolean addsToPay, boolean settlementOnly) {
        this.addsToPay = addsToPay;
        this.settlementOnly = settlementOnly;
    }

    /**
     * {@code true} for a kind only a full and final settlement run may carry (W-90.3): the ledger
     * requires a run tag and an amount for it, and the HTTP API refuses it.
     */
    public boolean settlementOnly() {
        return settlementOnly;
    }

    /** {@code true} for a kind that increases pay, {@code false} for one that reduces it. */
    public boolean addsToPay() {
        return addsToPay;
    }
}
