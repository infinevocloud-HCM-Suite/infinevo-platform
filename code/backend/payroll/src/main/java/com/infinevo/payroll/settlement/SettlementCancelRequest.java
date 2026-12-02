package com.infinevo.payroll.settlement;

/**
 * Why a draft settlement is cancelled (W-90.3).
 */
public record SettlementCancelRequest(String reason) {}
