package com.infinevo.payroll.settlement;

/**
 * The two steps that begin a settlement and nothing else (W-90 section 11): what the AI helper may do
 * behind Confirm. It cannot approve, pay, cancel or change a line through this type.
 */
public interface SettlementStarter {

    /** The lines a settlement would start with. Nothing is saved; the response has no id. */
    SettlementResponse preview(SettlementRequest request);

    /** Starts a {@code DRAFT} settlement with its drafted lines. One live settlement per employee. */
    SettlementResponse start(SettlementRequest request);
}
